package com.example.data.offline

import com.example.domain.model.AppLanguage
import com.example.domain.model.LanguageDetectionResult
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.languageid.LanguageIdentifier
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

interface LanguageDetector {
  suspend fun detect(text: String): LanguageDetectionResult

  fun release()
}

/**
 * Hybrid on-device language detector:
 * 1. Deterministic Arabic Unicode block inspection (`ar`).
 * 2. Expanded Indonesian/English lexical, chat-slang & morphological scoring (`id` / `en`).
 * 3. On-device ML Kit Language ID (`en` / `id` / `ms`->`id` / `in`->`id` / `ar`) when available.
 */
class HybridLanguageDetector(
  private val enableMlKit: Boolean = true,
) : LanguageDetector {

  private var mlKitClient: LanguageIdentifier? = null

  private fun getOrCreateMlKitClient(): LanguageIdentifier? {
    if (!enableMlKit) return null
    mlKitClient?.let { return it }
    return runCatching {
      LanguageIdentification.getClient(
        LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.32f).build()
      ).also { mlKitClient = it }
    }.getOrNull()
  }

  override suspend fun detect(text: String): LanguageDetectionResult {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) {
      return LanguageDetectionResult(
        language = null,
        rawTag = "und",
        confidence = 0f,
        method = "empty",
      )
    }

    if (containsSignificantArabicScript(trimmed)) {
      return LanguageDetectionResult(
        language = AppLanguage.ARABIC,
        rawTag = "ar",
        confidence = 0.99f,
        method = "unicode-arabic-script",
      )
    }

    val heuristic = detectIndonesianOrEnglishHeuristic(trimmed)

    // Fast path when lexical & morphological confidence is strong
    if (heuristic.confidence >= 0.78f) {
      return heuristic
    }

    val mlKitTag = identifyViaMlKit(trimmed)
    val mlLang = mapMlKitTagToAppLanguage(mlKitTag)
    if (mlLang != null) {
      // Preserve unambiguous Indonesian chat detections if ML Kit leans English on short slang
      if (
        mlLang == AppLanguage.ENGLISH &&
          heuristic.language == AppLanguage.INDONESIAN &&
          heuristic.confidence >= 0.62f
      ) {
        return heuristic
      }
      return LanguageDetectionResult(
        language = mlLang,
        rawTag = mlKitTag ?: mlLang.code,
        confidence = 0.88f,
        method = "mlkit-language-id",
      )
    }

    return heuristic
  }

  private suspend fun identifyViaMlKit(text: String): String? {
    val client = getOrCreateMlKitClient() ?: return null
    return runCatching {
      suspendCancellableCoroutine { cont ->
        client
          .identifyLanguage(text.take(400))
          .addOnSuccessListener { tag ->
            if (cont.isActive) {
              cont.resume(if (tag == "und") null else tag)
            }
          }
          .addOnFailureListener {
            if (cont.isActive) {
              cont.resume(null)
            }
          }
      }
    }.getOrNull()
  }

  override fun release() {
    runCatching { mlKitClient?.close() }
    mlKitClient = null
  }

  companion object {
    internal fun mapMlKitTagToAppLanguage(rawTag: String?): AppLanguage? {
      val normalized = rawTag?.trim()?.lowercase()?.substringBefore('-') ?: return null
      return when (normalized) {
        "ar" -> AppLanguage.ARABIC
        "en" -> AppLanguage.ENGLISH
        // Map Indonesian legacy ISO `in` and Malay (`ms`, `msa`, `zsm`) -> INDONESIAN
        "id", "in", "ind", "ms", "msa", "zsm" -> AppLanguage.INDONESIAN
        else -> null
      }
    }

    private val INDONESIAN_COMMON_WORDS =
      setOf(
        // Pronouns & people
        "saya", "aku", "kamu", "anda", "engkau", "kami", "kita", "mereka", "beliau",
        "dia", "orang", "teman", "keluarga", "anak", "ibu", "bapak", "ayah", "kakak", "adik",
        // Core grammar & connectors
        "tidak", "bukan", "jangan", "belum", "sudah", "telah", "masih", "sedang", "akan",
        "mau", "ingin", "bisa", "dapat", "boleh", "harus", "perlu", "wajib",
        "yang", "dan", "atau", "tetapi", "tapi", "karena", "sebab", "kalau", "jika", "bila",
        "dengan", "untuk", "buat", "dari", "pada", "kepada", "oleh", "tentang", "seperti",
        "adalah", "merupakan", "yaitu", "yakni", "agar", "supaya", "sehingga", "sampai", "hingga",
        "ini", "itu", "sini", "situ", "sana", "semua", "setiap", "beberapa", "banyak", "sedikit",
        "juga", "sangat", "sekali", "lebih", "paling", "hanya", "saja", "pun", "lagi", "terus",
        "sebelum", "sesudah", "setelah", "selama", "ketika", "saat", "waktu",
        // Interrogatives
        "apa", "siapa", "mana", "dimana", "kemana", "kapan", "kenapa", "mengapa", "bagaimana", "berapa",
        // Everyday verbs, places & nouns
        "ada", "tiada", "jadi", "menjadi", "buat", "membuat", "kerja", "bekerja", "belajar",
        "makan", "minum", "tidur", "bangun", "pergi", "datang", "pulang", "berangkat", "jalan",
        "lihat", "melihat", "dengar", "bicara", "berbicara", "tanya", "jawab", "bilang", "kata",
        "kasih", "beri", "memberi", "kirim", "mengirim", "tunggu", "menunggu", "bantu", "membantu",
        "tahu", "mengerti", "paham", "lupa", "ingat", "suka", "cinta", "mau", "butuh",
        "rumah", "kantor", "sekolah", "kampus", "pasar", "toko", "mobil", "motor", "uang", "harga",
        "hari", "pagi", "siang", "sore", "malam", "kemarin", "besok", "sekarang", "nanti", "tadi",
        "sebentar", "cepat", "pelan", "lama", "baru", "dekat", "jauh", "baik", "bagus", "buruk",
        "besar", "kecil", "susah", "sulit", "mudah", "gampang", "benar", "salah", "siap",
        // Greetings & polite phrases
        "terima", "kasih", "selamat", "tolong", "maaf", "permisi", "silakan", "semoga",
        "kabar", "halo", "iya", "ya", "oke", "sama", "hati",
        // Unambiguous Indonesian WhatsApp shorthand & colloquial words
        "gak", "gk", "nggak", "ngga", "kagak", "udah", "udh", "sdh", "blm", "yg", "dgn",
        "utk", "klo", "kalo", "gmn", "gimana", "knp", "dmn", "skrg", "bgt", "banget",
        "makasih", "mks", "mksh", "kmrn", "bsk", "jgn", "tlg", "bntr", "bentar", "sampe",
        "pengen", "pingin", "bener", "emang", "emg", "gitu", "gini", "kayak", "kyk", "gapapa", "gpp",
        "pake", "liat", "ngerti", "cuman", "cuma", "aja", "doang", "tuh", "nih", "deh", "sih", "kok",
      )

    private val INDONESIAN_TWO_LETTER_TOKENS = setOf("di", "ke", "ya", "yg", "gk", "ga", "dr", "sy", "km", "jg", "jd", "tp", "sm")

    private val ENGLISH_COMMON_WORDS =
      setOf(
        "the", "is", "are", "am", "was", "were", "be", "been", "being",
        "and", "or", "but", "because", "if", "when", "where", "why", "who",
        "with", "for", "from", "about", "this", "that", "these", "those",
        "what", "how", "which", "there", "here", "thank", "thanks", "please",
        "sorry", "good", "morning", "afternoon", "evening", "night", "hello",
        "hi", "hey", "bye", "welcome", "fine", "nice", "great", "love",
        "you", "your", "yours", "we", "our", "they", "their", "them", "she", "he", "his", "her",
        "have", "has", "had", "will", "would", "could", "should", "can", "not", "don't", "didn't",
        "in", "on", "at", "to", "of", "by", "as", "it", "its", "my", "me", "yes", "no", "ok",
        "call", "wait", "meet", "send", "home", "work", "time", "today", "tomorrow", "later",
        "now", "soon", "need", "want", "know", "think", "make", "take", "help", "see", "look",
        "come", "go", "done", "right", "left", "message", "photo", "location", "price", "order",
        "deliver",
      )

    private val TOKEN_SPLIT_REGEX = Regex("[^a-zA-Z0-9'-]+")
    private val REDUPLICATION_DASH_REGEX = Regex("""([a-z]{3,})-\1""")
    private val REDUPLICATION_TWO_REGEX = Regex("""[a-z]{3,}2""")

    fun containsSignificantArabicScript(text: String): Boolean {
      var arabicCount = 0
      var letterCount = 0
      for (ch in text) {
        if (ch.isLetter()) {
          letterCount++
          val code = ch.code
          if (
            code in 0x0600..0x06FF ||
              code in 0x0750..0x077F ||
              code in 0x08A0..0x08FF ||
              code in 0xFB50..0xFDFF ||
              code in 0xFE70..0xFEFF
          ) {
            arabicCount++
          }
        }
      }
      return arabicCount > 0 && (arabicCount * 100f / maxOf(1, letterCount)) >= 25f
    }

    fun detectIndonesianOrEnglishHeuristic(text: String): LanguageDetectionResult {
      val rawTokens = text.lowercase().split(TOKEN_SPLIT_REGEX).filter { it.isNotBlank() }

      if (rawTokens.isEmpty()) {
        return LanguageDetectionResult(
          language = AppLanguage.ENGLISH,
          rawTag = "en",
          confidence = 0.25f,
          method = "default-latin",
        )
      }

      var idScore = 0
      var enScore = 0
      for (token in rawTokens) {
        val clean = token.trim('\'', '-')
        if (clean.isEmpty()) continue

        if (clean in INDONESIAN_COMMON_WORDS || clean in INDONESIAN_TWO_LETTER_TOKENS) {
          idScore += 2
        }
        if (clean in ENGLISH_COMMON_WORDS) {
          enScore += 2
        }
        // Indonesian reduplication (e.g., "hati-hati", "sama2", "teman2")
        if (REDUPLICATION_DASH_REGEX.matches(clean) || REDUPLICATION_TWO_REGEX.matches(clean)) {
          idScore += 3
        }
        // Distinct Indonesian affixes
        if (
          clean.length >= 5 &&
            (clean.startsWith("meng") ||
              clean.startsWith("meny") ||
              clean.startsWith("ber") ||
              clean.startsWith("ter") ||
              clean.endsWith("nya") ||
              clean.endsWith("kan"))
        ) {
          idScore += 1
        }
        // Distinct English contractions & suffixes
        if (clean.contains('\'') || clean.endsWith("tion") || (clean.endsWith("ing") && clean.length >= 6)) {
          enScore += 1
        }
      }

      return if (idScore > enScore) {
        val baseConfidence = (0.58f + (idScore - enScore) * 0.08f).coerceAtMost(0.96f)
        val confidence =
          if (enScore == 0 && idScore >= 4) maxOf(0.80f, baseConfidence) else baseConfidence
        LanguageDetectionResult(
          language = AppLanguage.INDONESIAN,
          rawTag = "id",
          confidence = confidence,
          method = "lexical-heuristic",
        )
      } else {
        val baseConfidence = (0.55f + (enScore - idScore) * 0.08f).coerceAtMost(0.95f)
        val confidence =
          if (idScore == 0 && enScore >= 4) maxOf(0.80f, baseConfidence) else baseConfidence
        LanguageDetectionResult(
          language = AppLanguage.ENGLISH,
          rawTag = "en",
          confidence = confidence,
          method = "lexical-heuristic",
        )
      }
    }
  }
}
