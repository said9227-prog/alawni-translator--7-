package com.example.service.lens

import android.content.Context
import android.graphics.Bitmap
import com.example.domain.model.OcrScanResult
import com.example.domain.model.OcrScriptMode
import com.example.domain.model.OcrTextBlock
import com.example.domain.model.OcrTextLine
import com.example.domain.model.PixelRect
import com.example.domain.model.toPixelRect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Dual local OCR engine for the Floating Translation Lens:
 * 1. Google ML Kit Text Recognition (on-device bundled): ultra-fast Latin OCR for English & Indonesian
 *    with exact multi-line block/line coordinates.
 * 2. Local Tesseract (`ara.traineddata` bundled in assets): offline Arabic OCR with paragraph bounding boxes.
 *
 * Reuses initialized recognizers across captures and upscales low-resolution crops automatically.
 */
class OCRProcessor(private val context: Context) {

  private var latinRecognizer: TextRecognizer? = null
  private var tessApi: TessBaseAPI? = null
  private var tessInitialized: Boolean = false
  private val tessMutex = Mutex()

  private fun getOrCreateLatinRecognizer(): TextRecognizer {
    latinRecognizer?.let { return it }
    return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {
      latinRecognizer = it
    }
  }

  suspend fun recognize(
    croppedBitmap: Bitmap,
    cropScreenOrigin: PixelRect,
    scriptMode: OcrScriptMode,
  ): OcrScanResult =
    withContext(Dispatchers.Default) {
      val startMs = System.currentTimeMillis()
      val (preparedBitmap, scale) = prepareBitmapForOcr(croppedBitmap)
      val ownsPrepared = preparedBitmap !== croppedBitmap

      try {
        when (scriptMode) {
          OcrScriptMode.LATIN_FAST -> {
            val blocks = runMlKitLatin(preparedBitmap, cropScreenOrigin, scale)
            OcrScanResult(
              blocks = blocks,
              engineUsed = "ML Kit On-Device (Latin)",
              elapsedMs = System.currentTimeMillis() - startMs,
            )
          }

          OcrScriptMode.ARABIC_TESSERACT -> {
            val blocks = runTesseractArabic(preparedBitmap, cropScreenOrigin, scale)
            OcrScanResult(
              blocks = blocks,
              engineUsed = "Tesseract Local (Arabic)",
              elapsedMs = System.currentTimeMillis() - startMs,
            )
          }

          OcrScriptMode.AUTO_LATIN_FIRST -> {
            val latinBlocks = runMlKitLatin(preparedBitmap, cropScreenOrigin, scale)
            val usableLatin = latinBlocks.filter { isMeaningfulOcrBlock(it.text) }
            if (usableLatin.isNotEmpty()) {
              OcrScanResult(
                blocks = usableLatin,
                engineUsed = "ML Kit On-Device (Auto)",
                elapsedMs = System.currentTimeMillis() - startMs,
              )
            } else {
              val arabicBlocks = runTesseractArabic(preparedBitmap, cropScreenOrigin, scale)
              OcrScanResult(
                blocks = arabicBlocks,
                engineUsed =
                  if (arabicBlocks.isNotEmpty()) "Tesseract Arabic Fallback"
                  else "ML Kit On-Device (Auto)",
                elapsedMs = System.currentTimeMillis() - startMs,
              )
            }
          }
        }
      } finally {
        if (ownsPrepared && !preparedBitmap.isRecycled) {
          preparedBitmap.recycle()
        }
      }
    }

  private fun prepareBitmapForOcr(source: Bitmap): Pair<Bitmap, Float> {
    val w = source.width
    val h = source.height
    if (w <= 0 || h <= 0) return source to 1f

    // Upscale low-resolution small chat/button crops cleanly so OCR preserves glyphs & spacing
    if (w < 190 || h < 96) {
      val scale = 2.0f
      val upscaled =
        Bitmap.createScaledBitmap(
          source,
          (w * scale).toInt().coerceAtLeast(w),
          (h * scale).toInt().coerceAtLeast(h),
          true,
        )
      return upscaled to scale
    }

    // Cap overly large full-screen scans for MT6765 CPU/RAM budget
    val maxDim = 1080
    if (w > maxDim || h > maxDim * 2) {
      val downScale = minOf(maxDim.toFloat() / w, (maxDim * 2).toFloat() / h).coerceAtMost(1f)
      val scaled =
        Bitmap.createScaledBitmap(
          source,
          (w * downScale).toInt().coerceAtLeast(32),
          (h * downScale).toInt().coerceAtLeast(32),
          true,
        )
      return scaled to downScale
    }

    return source to 1f
  }

  private suspend fun runMlKitLatin(
    bitmap: Bitmap,
    cropOrigin: PixelRect,
    scale: Float,
  ): List<OcrTextBlock> {
    val recognizer = getOrCreateLatinRecognizer()
    val inputImage = InputImage.fromBitmap(bitmap, 0)
    val result: Text =
      suspendCancellableCoroutine { cont ->
        recognizer
          .process(inputImage)
          .addOnSuccessListener { visionText ->
            if (cont.isActive) cont.resume(visionText)
          }
          .addOnFailureListener { error ->
            if (cont.isActive) cont.resumeWithException(error)
          }
      }

    return result.textBlocks
      .mapNotNull { block ->
        val box = block.boundingBox ?: return@mapNotNull null
        val sortedLines =
          block.lines
            .mapNotNull { line ->
              val lBox = line.boundingBox ?: return@mapNotNull null
              val lText = line.text.trim()
              if (lText.isEmpty()) return@mapNotNull null
              OcrTextLine(
                text = lText,
                bounds = mapBoxToScreen(lBox.toPixelRect(), cropOrigin, scale),
              )
            }
            .sortedWith(compareBy<OcrTextLine> { it.bounds.top }.thenBy { it.bounds.left })

        val mergedText =
          if (sortedLines.isNotEmpty()) sortedLines.joinToString("\n") { it.text }
          else block.text.trim()

        if (!isMeaningfulOcrBlock(mergedText)) return@mapNotNull null
        OcrTextBlock(
          text = mergedText,
          bounds = mapBoxToScreen(box.toPixelRect(), cropOrigin, scale),
          lines = sortedLines,
          confidence = 0.92f,
          scriptHint = "latin",
        )
      }
      .sortedWith(compareBy<OcrTextBlock> { it.bounds.top }.thenBy { it.bounds.left })
  }

  private suspend fun runTesseractArabic(
    bitmap: Bitmap,
    cropOrigin: PixelRect,
    scale: Float,
  ): List<OcrTextBlock> =
    tessMutex.withLock {
      val api = getOrInitTesseractLocked() ?: return@withLock emptyList()
      return@withLock runCatching {
        api.setImage(bitmap)
        // Trigger recognition before reading ResultIterator
        val fullText = api.utF8Text?.trim().orEmpty()
        val blocks = ArrayList<OcrTextBlock>()
        val iterator = api.resultIterator
        if (iterator != null) {
          try {
            iterator.begin()
            do {
              val paraText =
                iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_PARA)?.trim().orEmpty()
              val rect = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_PARA)
              val conf = iterator.confidence(TessBaseAPI.PageIteratorLevel.RIL_PARA) / 100f
              if (rect != null && conf >= 0.35f && isMeaningfulOcrBlock(paraText)) {
                blocks.add(
                  OcrTextBlock(
                    text = paraText,
                    bounds = mapBoxToScreen(rect.toPixelRect(), cropOrigin, scale),
                    lines = emptyList(),
                    confidence = conf.coerceIn(0f, 1f),
                    scriptHint = "arabic",
                  )
                )
              }
            } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_PARA))
          } finally {
            runCatching { iterator.delete() }
          }
        }
        if (blocks.isEmpty() && isMeaningfulOcrBlock(fullText)) {
          blocks.add(
            OcrTextBlock(
              text = fullText,
              bounds =
                PixelRect(
                  left = cropOrigin.left,
                  top = cropOrigin.top,
                  right = cropOrigin.right,
                  bottom = cropOrigin.bottom,
                ),
              confidence = 0.7f,
              scriptHint = "arabic",
            )
          )
        }
        blocks.sortedWith(compareBy<OcrTextBlock> { it.bounds.top }.thenBy { it.bounds.left })
      }.getOrElse { emptyList() }
    }

  private fun getOrInitTesseractLocked(): TessBaseAPI? {
    if (tessInitialized && tessApi != null) return tessApi

    return runCatching {
      val baseDir = File(context.filesDir, "tesseract")
      val tessDataDir = File(baseDir, "tessdata")
      if (!tessDataDir.exists()) tessDataDir.mkdirs()

      val araModel = File(tessDataDir, "ara.traineddata")
      if (!araModel.exists() || araModel.length() < 100_000L) {
        context.assets.open("tessdata/ara.traineddata").use { input ->
          araModel.outputStream().use { output -> input.copyTo(output) }
        }
      }

      val api = TessBaseAPI()
      val ok = api.init(baseDir.absolutePath, "ara")
      if (!ok) {
        api.recycle()
        return@runCatching null
      }
      api.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
      tessApi = api
      tessInitialized = true
      api
    }.getOrNull()
  }

  fun release() {
    runCatching { latinRecognizer?.close() }
    latinRecognizer = null
    runCatching {
      tessApi?.recycle()
      tessApi = null
      tessInitialized = false
    }
  }

  companion object {
    internal fun mapBoxToScreen(
      localBox: PixelRect,
      cropOrigin: PixelRect,
      scale: Float,
    ): PixelRect {
      val safeScale = if (scale <= 0f) 1f else scale
      val l = cropOrigin.left + (localBox.left / safeScale).toInt()
      val t = cropOrigin.top + (localBox.top / safeScale).toInt()
      val r = cropOrigin.left + (localBox.right / safeScale).toInt()
      val b = cropOrigin.top + (localBox.bottom / safeScale).toInt()
      return PixelRect(l, t, r.coerceAtLeast(l + 4), b.coerceAtLeast(t + 4))
    }

    internal fun isMeaningfulOcrBlock(text: String): Boolean {
      val trimmed = text.trim()
      if (trimmed.length < 2) return false
      val letterCount = trimmed.count { it.isLetter() }
      if (letterCount < 2) return false
      // Filter pure clock/timestamp badges in WhatsApp like "10:42 PM" or "4:15"
      if (TIMESTAMP_NOISE_REGEX.matches(trimmed)) return false
      return true
    }

    private val TIMESTAMP_NOISE_REGEX =
      Regex("""^\d{1,2}[:.]\d{2}\s*(?:AM|PM|am|pm|ص|م)?$""")
  }
}
