package com.example.data.offline

interface ArgosNativeBackend {
  val isAvailable: Boolean
  val loadErrorMessage: String?

  fun encodeSentencePiece(spmModelPath: String, sentences: List<String>): List<List<String>>

  fun decodeSentencePiece(spmModelPath: String, tokenBatches: List<List<String>>): List<String>

  fun translateBatch(
    modelDirPath: String,
    tokenBatches: List<List<String>>,
    targetPrefix: String = "",
    beamSize: Int = 4,
    lengthPenalty: Float = 0.2f,
    releaseAfter: Boolean = false,
  ): List<List<String>>

  fun unloadAll()
}

/**
 * JNI bridge to the embedded CTranslate2 + SentencePiece C++ runtime (`libargos_ctranslate2_jni.so`).
 * Compiled directly into the APK via NDK/CMake so `.argosmodel` Neural Machine Translation packs
 * run 100% offline on-device without Termux or any external server.
 */
object ArgosNativeBridge : ArgosNativeBackend {

  private val loadResult: Result<Unit> by lazy {
    runCatching {
      System.loadLibrary("argos_ctranslate2_jni")
    }
  }

  override val isAvailable: Boolean
    get() = loadResult.isSuccess

  override val loadErrorMessage: String?
    get() = loadResult.exceptionOrNull()?.message

  private fun requireLoaded() {
    loadResult.getOrElse { err ->
      throw IllegalStateException(
        "Embedded CTranslate2 native library (libargos_ctranslate2_jni.so) could not be loaded: ${err.message}",
        err,
      )
    }
  }

  override fun encodeSentencePiece(spmModelPath: String, sentences: List<String>): List<List<String>> {
    requireLoaded()
    if (sentences.isEmpty()) return emptyList()
    return nativeEncodeSentencePiece(spmModelPath, sentences.toTypedArray()).map { it.toList() }
  }

  override fun decodeSentencePiece(spmModelPath: String, tokenBatches: List<List<String>>): List<String> {
    requireLoaded()
    if (tokenBatches.isEmpty()) return emptyList()
    val matrix = Array(tokenBatches.size) { i -> tokenBatches[i].toTypedArray() }
    return nativeDecodeSentencePiece(spmModelPath, matrix).toList()
  }

  override fun translateBatch(
    modelDirPath: String,
    tokenBatches: List<List<String>>,
    targetPrefix: String,
    beamSize: Int,
    lengthPenalty: Float,
    releaseAfter: Boolean,
  ): List<List<String>> {
    requireLoaded()
    if (tokenBatches.isEmpty()) return emptyList()
    val matrix = Array(tokenBatches.size) { i -> tokenBatches[i].toTypedArray() }
    return nativeTranslateBatch(
        modelDirPath = modelDirPath,
        tokenBatches = matrix,
        targetPrefix = targetPrefix,
        beamSize = beamSize,
        lengthPenalty = lengthPenalty,
        releaseAfter = releaseAfter,
      )
      .map { it.toList() }
  }

  override fun unloadAll() {
    if (isAvailable) {
      runCatching { nativeUnloadAll() }
    }
  }

  private external fun nativeEncodeSentencePiece(
    spmModelPath: String,
    sentences: Array<String>,
  ): Array<Array<String>>

  private external fun nativeDecodeSentencePiece(
    spmModelPath: String,
    tokenBatches: Array<Array<String>>,
  ): Array<String>

  private external fun nativeTranslateBatch(
    modelDirPath: String,
    tokenBatches: Array<Array<String>>,
    targetPrefix: String,
    beamSize: Int,
    lengthPenalty: Float,
    releaseAfter: Boolean,
  ): Array<Array<String>>

  private external fun nativeUnloadAll()
}
