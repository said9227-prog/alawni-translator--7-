package com.example.data.offline

import com.example.domain.model.AppLanguage
import java.util.Locale

/**
 * Linguistic pre- and post-processing pipeline engineered for high-accuracy Indonesian -> Arabic
 * translation across both neural offline Argos (`id -> en -> ar`) and online LibreTranslate:
 * 1. Normalizes informal WhatsApp/conversational Indonesian (`Bahasa Gaul` & shorthand) into
 *    standard Indonesian (`Bahasa Indonesia baku`) while preserving URLs, mentions, numbers, and line breaks.
 * 2. Cleans & capitalizes intermediate English output between `id -> en` and `en -> ar` pivot steps.
 * 3. Polishes final Arabic RTL typography (Arabic punctuation `،` `؟` `؛`, deduplicated NMT stutters, clean spacing).
 */
object IndonesianArabicLinguistics {

  private val URL_OR_MENTION_OR_TOKEN_REGEX =
    Regex("""https?://\S+|www\.\S+|@\w+|[\p{L}\p{N}]+(?:['-][\p{L}\p{N}]+)*""")

  private val REDUPLICATION_SUFFIX_2_REGEX = Regex("""^([A-Za-z]{3,})2$""")

  private val MULTI_WORD_ID_SLANG =
    listOf(
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+papa\b""", RegexOption.IGNORE_CASE) to "tidak apa-apa",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+bisa\b""", RegexOption.IGNORE_CASE) to "tidak bisa",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+mau\b""", RegexOption.IGNORE_CASE) to "tidak mau",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+tau\b""", RegexOption.IGNORE_CASE) to "tidak tahu",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+tahu\b""", RegexOption.IGNORE_CASE) to "tidak tahu",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+boleh\b""", RegexOption.IGNORE_CASE) to "tidak boleh",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+ada\b""", RegexOption.IGNORE_CASE) to "tidak ada",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+pernah\b""", RegexOption.IGNORE_CASE) to "tidak pernah",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+usah\b""", RegexOption.IGNORE_CASE) to "tidak usah",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+perlu\b""", RegexOption.IGNORE_CASE) to "tidak perlu",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+punya\b""", RegexOption.IGNORE_CASE) to "tidak punya",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+suka\b""", RegexOption.IGNORE_CASE) to "tidak suka",
      Regex("""\b(?:gak|gk|ga|nggak|ngga)\s+jelas\b""", RegexOption.IGNORE_CASE) to "tidak jelas",
      Regex("""\b(?:yg|yang)\s+bener\b""", RegexOption.IGNORE_CASE) to "yang benar",
      Regex("""\b(?:sm|sama)2\b""", RegexOption.IGNORE_CASE) to "sama-sama",
      Regex("""\bmakasih\s+bgt\b""", RegexOption.IGNORE_CASE) to "terima kasih banyak",
      Regex("""\b(?:mks|mksh|tks)\s+bgt\b""", RegexOption.IGNORE_CASE) to "terima kasih banyak",
      Regex("""\bapa\s+kbr\b""", RegexOption.IGNORE_CASE) to "apa kabar",
      Regex("""\bsampai\s+(?:ketemu|jumpa)\b""", RegexOption.IGNORE_CASE) to "sampai jumpa",
    )

  private val SINGLE_TOKEN_ID_MAP =
    mapOf(
      // Negation & particles
      "gk" to "tidak",
      "gak" to "tidak",
      "ga" to "tidak",
      "ngga" to "tidak",
      "nggak" to "tidak",
      "kagak" to "tidak",
      "tdk" to "tidak",
      "bkn" to "bukan",
      "blm" to "belum",
      "blum" to "belum",
      "udh" to "sudah",
      "udah" to "sudah",
      "sdh" to "sudah",
      "msh" to "masih",
      "jg" to "juga",
      "aja" to "saja",
      "doang" to "saja",
      "bgt" to "sangat",
      "banget" to "sangat",
      "gpp" to "tidak apa-apa",
      "gapapa" to "tidak apa-apa",
      "gabisa" to "tidak bisa",
      "gamau" to "tidak mau",
      "gatau" to "tidak tahu",
      "gapunya" to "tidak punya",
      "gapernah" to "tidak pernah",
      "gaperlu" to "tidak perlu",
      "gausah" to "tidak usah",
      "gaboleh" to "tidak boleh",
      // Pronouns & people
      "sy" to "saya",
      "gw" to "saya",
      "gue" to "saya",
      "ane" to "saya",
      "km" to "kamu",
      "kmu" to "kamu",
      "lu" to "kamu",
      "lo" to "kamu",
      "ente" to "kamu",
      "kt" to "kita",
      "mrk" to "mereka",
      "org" to "orang",
      "tmn" to "teman",
      "klg" to "keluarga",
      // Connectors & interrogatives
      "yg" to "yang",
      "dgn" to "dengan",
      "dg" to "dengan",
      "utk" to "untuk",
      "dr" to "dari",
      "klo" to "kalau",
      "kl" to "kalau",
      "kalo" to "kalau",
      "krn" to "karena",
      "karna" to "karena",
      "tp" to "tetapi",
      "tpi" to "tetapi",
      "jd" to "jadi",
      "jdi" to "jadi",
      "dlm" to "dalam",
      "sm" to "sama",
      "sma" to "sama",
      "spt" to "seperti",
      "kyk" to "seperti",
      "kayak" to "seperti",
      "gmn" to "bagaimana",
      "gimana" to "bagaimana",
      "knp" to "kenapa",
      "dmn" to "di mana",
      "dimana" to "di mana",
      "disini" to "di sini",
      "disana" to "di sana",
      "kemana" to "ke mana",
      "kpn" to "kapan",
      "sapa" to "siapa",
      "brp" to "berapa",
      // Everyday verbs, courtesy & time
      "skrg" to "sekarang",
      "skg" to "sekarang",
      "bsk" to "besok",
      "kmrn" to "kemarin",
      "ntar" to "sebentar",
      "ntr" to "sebentar",
      "bntr" to "sebentar",
      "bentar" to "sebentar",
      "bs" to "bisa",
      "blh" to "boleh",
      "hrs" to "harus",
      "jgn" to "jangan",
      "tlg" to "tolong",
      "mks" to "terima kasih",
      "mksh" to "terima kasih",
      "makasih" to "terima kasih",
      "makasi" to "terima kasih",
      "makasihh" to "terima kasih",
      "makasii" to "terima kasih",
      "trims" to "terima kasih",
      "trmksh" to "terima kasih",
      "tks" to "terima kasih",
      "tq" to "terima kasih",
      "maap" to "maaf",
      "slmt" to "selamat",
      "tau" to "tahu",
      "pake" to "pakai",
      "liat" to "lihat",
      "ngerti" to "mengerti",
      "pengen" to "ingin",
      "pingin" to "ingin",
      "cuman" to "hanya",
      "cuma" to "hanya",
      "bener" to "benar",
      "beneran" to "sungguh",
      "emg" to "memang",
      "emang" to "memang",
      "gitu" to "begitu",
      "gini" to "begini",
      "sampe" to "sampai",
      "otw" to "sedang dalam perjalanan",
      "btw" to "omong-omong",
      "asap" to "secepatnya",
      "dll" to "dan lain-lain",
      "dsb" to "dan sebagainya",
      "tsb" to "tersebut",
      "kbr" to "kabar",
      "bnyk" to "banyak",
      "sipp" to "baik",
      "sip" to "baik",
      "yoi" to "ya",
      "kuy" to "ayo",
      "yuk" to "ayo",
      "kangen" to "rindu",
      "capek" to "lelah",
      "cape" to "lelah",
      "laper" to "lapar",
      "smoga" to "semoga",
      "moga" to "semoga",
    )

  private val NON_DUPLICATING_EN_WORDS = setOf("had", "that", "bye", "ha", "no", "very")

  fun normalizeIndonesianForTranslation(raw: String): String {
    if (raw.isBlank()) return raw

    return raw.split('\n').joinToString("\n") { line ->
      if (line.isBlank()) return@joinToString ""
      var updated = line
      for ((pattern, replacement) in MULTI_WORD_ID_SLANG) {
        updated =
          pattern.replace(updated) { match ->
            preserveInitialCase(match.value, replacement)
          }
      }

      updated =
        URL_OR_MENTION_OR_TOKEN_REGEX.replace(updated) { match ->
          val token = match.value
          if (
            token.startsWith("http://", ignoreCase = true) ||
              token.startsWith("https://", ignoreCase = true) ||
              token.startsWith("www.", ignoreCase = true) ||
              token.startsWith("@")
          ) {
            return@replace token
          }

          val lower = token.lowercase(Locale.ROOT)
          val redupMatch = REDUPLICATION_SUFFIX_2_REGEX.matchEntire(token)
          if (redupMatch != null) {
            val stem = redupMatch.groupValues[1]
            val expanded =
              if (stem.equals("moga", ignoreCase = true)) "semoga"
              else "${stem.lowercase(Locale.ROOT)}-${stem.lowercase(Locale.ROOT)}"
            return@replace preserveInitialCase(token, expanded)
          }

          val mapped = SINGLE_TOKEN_ID_MAP[lower]
          if (mapped != null) preserveInitialCase(token, mapped) else token
        }

      updated.replace(Regex("""[ \t]{2,}"""), " ").trim()
    }
  }

  /**
   * Tidies intermediate English from Step 1 (`id -> en`) so Step 2 (`en -> ar`) receives
   * properly capitalized, cleanly punctuated English free of Moses/SentencePiece quirks.
   */
  fun prepareIntermediateEnglishForArabicPivot(englishText: String): String {
    if (englishText.isBlank()) return englishText

    return englishText.split('\n').joinToString("\n") { line ->
      if (line.isBlank()) return@joinToString ""
      var s =
        line
          .replace("<unk>", "")
          .replace("▁", " ")
          .replace("@@ ", "")
          .replace("@@", "")

      // Detokenize stray Moses punctuation/contraction spacing
      s = s.replace(Regex("""\s+([.,!?;:])"""), "$1")
      s = s.replace(Regex("""([(\["'])\s+"""), "$1")
      s = s.replace(Regex("""\s+(['’](?:s|m|d|re|ve|ll|t|n['’]t))\b""", RegexOption.IGNORE_CASE), "$1")
      s = s.replace(Regex("""\s+(n['’]t)\b""", RegexOption.IGNORE_CASE), "$1")

      // Normalize standalone lowercase 'i' pronoun so English -> Arabic translates first-person cleanly
      s = s.replace(Regex("""\bi\b"""), "I")
      s = s.replace(Regex("""\bi(['’](?:m|ve|ll|d))\b"""), "I$1")

      // Collapse accidental repeated words produced by neural beam search
      s =
        s.replace(Regex("""\b([A-Za-z]{2,})\s+\1\b""", RegexOption.IGNORE_CASE)) { match ->
          val w = match.groupValues[1]
          if (w.lowercase(Locale.ROOT) in NON_DUPLICATING_EN_WORDS) match.value else w
        }

      s = s.replace(Regex("""[ \t]{2,}"""), " ").trim()
      capitalizeSentenceStarts(s)
    }
  }

  /**
   * Polishes Arabic output from Argos (`en -> ar`) or online providers:
   * cleans NMT artifacts, converts adjacent Western `, ? ;` to Arabic `، ؟ ؛`,
   * tightens punctuation spacing, and collapses consecutive duplicate Arabic words.
   */
  fun postProcessArabicOutput(rawArabic: String): String {
    if (rawArabic.isBlank()) return rawArabic

    return rawArabic.split('\n').joinToString("\n") { line ->
      if (line.isBlank()) return@joinToString ""
      var s =
        line
          .replace("<unk>", "")
          .replace("▁", " ")
          .replace("@@ ", "")
          .replace("@@", "")

      // Convert Western comma/question/semicolon next to Arabic letters into Arabic punctuation
      s = s.replace(Regex("""([\u0600-\u06FF])\s*,"""), "$1،")
      s = s.replace(Regex("""([\u0600-\u06FF])\s*\?"""), "$1؟")
      s = s.replace(Regex("""([\u0600-\u06FF])\s*;"""), "$1؛")

      // Clean spacing before punctuation & ensure single space after comma/question/semicolon before letters
      s = s.replace(Regex("""\s+([،؛؟.!:])"""), "$1")
      s = s.replace(Regex("""([،؛؟])([^\s\d،؛؟.!:"')\]])"""), "$1 $2")

      // Collapse accidental NMT stuttered consecutive Arabic words (e.g. "في في", "أنا أنا")
      s =
        s.replace(
          Regex("""([\u0600-\u06FF]{2,})\s+\1(?=\s|$|[،؛؟.!:])""")
        ) { match ->
          match.groupValues[1]
        }

      s.replace(Regex("""[ \t]{2,}"""), " ").trim()
    }
  }

  private val IDIOMATIC_ID_TO_AR =
    mapOf(
      "apa kabar" to "كيف حالك؟",
      "terima kasih banyak" to "شكراً جزيلاً",
      "terima kasih" to "شكراً لك",
      "sama-sama" to "عفواً",
      "sama sama" to "عفواً",
      "samasama" to "عفواً",
      "selamat pagi" to "صباح الخير",
      "selamat siang" to "طاب يومك",
      "selamat sore" to "مساء الخير",
      "selamat malam" to "مساء الخير",
      "selamat tidur" to "تصبح على خير",
      "sampai jumpa" to "إلى اللقاء",
      "hati-hati di jalan" to "رافقتك السلامة",
      "hati hati di jalan" to "رافقتك السلامة",
      "hati-hati" to "في أمان الله",
      "hati hati" to "في أمان الله",
      "tidak apa-apa" to "لا بأس",
      "tidak apa apa" to "لا بأس",
      "tolong bantu saya" to "أرجو مساعدتي",
      "tunggu sebentar" to "انتظر لحظة",
      "sedang dalam perjalanan" to "أنا في الطريق",
      "berapa harganya" to "كم السعر؟",
      "di mana lokasinya" to "أين الموقع؟",
      "insya allah" to "إن شاء الله",
      "alhamdulillah" to "الحمد لله",
      "subhanallah" to "سبحان الله",
      "bismillah" to "بسم الله",
      "astaghfirullah" to "أستغفر الله",
      "semoga lekas sembuh" to "أتمنى لك الشفاء العاجل",
      "aku cinta kamu" to "أنا أحبك",
      "rindu kamu" to "اشتقت إليك",
      "semoga harimu menyenangkan" to "أتمنى لك يوماً جميلاً",
    )

  private val IDIOMATIC_AR_TO_ID =
    mapOf(
      "صباح الخير" to "Selamat pagi",
      "مساء الخير" to "Selamat malam",
      "كيف حالك" to "Apa kabar?",
      "شكرا جزيلا" to "Terima kasih banyak",
      "شكرا لك" to "Terima kasih",
      "عفوا" to "Sama-sama",
      "أنا بخير" to "Saya baik-baik saja",
      "انا بخير" to "Saya baik-baik saja",
      "إلى اللقاء" to "Sampai jumpa",
      "الى اللقاء" to "Sampai jumpa",
      "مع السلامة" to "Sampai jumpa",
      "في أمان الله" to "Hati-hati di jalan",
      "رافقتك السلامة" to "Hati-hati di jalan",
      "لا بأس" to "Tidak apa-apa",
      "انتظر لحظة" to "Tunggu sebentar",
      "أنا في الطريق" to "Saya sedang di jalan",
      "انا في الطريق" to "Saya sedang di jalan",
      "كم السعر" to "Berapa harganya?",
      "أين الموقع" to "Di mana lokasinya?",
      "اين الموقع" to "Di mana lokasinya?",
      "إن شاء الله" to "Insya Allah",
      "ان شاء الله" to "Insya Allah",
      "الحمد لله" to "Alhamdulillah",
      "أتمنى لك يوما جميلا" to "Semoga harimu menyenangkan",
    )

  fun lookupIdiomaticChatPhrase(
    sourceText: String,
    source: AppLanguage,
    target: AppLanguage,
  ): String? {
    val clean = sourceText.trim()
    if (clean.length > 45 || '\n' in clean) return null
    val stripped =
      clean
        .lowercase(Locale.ROOT)
        .replace(Regex("""[\u064B-\u065F\u0670]"""), "")
        .replace('-', ' ')
        .replace(Regex("""[؟?!.,;:،؛_()]+"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()
    if (stripped.isEmpty()) return null

    if (source == AppLanguage.INDONESIAN && target == AppLanguage.ARABIC) {
      val normalized = normalizeIndonesianForTranslation(stripped)
      return IDIOMATIC_ID_TO_AR[stripped] ?: IDIOMATIC_ID_TO_AR[normalized]
    }
    if (source == AppLanguage.ARABIC && target == AppLanguage.INDONESIAN) {
      val normAr =
        stripped
          .replace("أ", "ا")
          .replace("إ", "ا")
          .replace("آ", "ا")
          .replace("ة", "ه")
          .replace("ى", "ي")
      return IDIOMATIC_AR_TO_ID[stripped]
        ?: IDIOMATIC_AR_TO_ID.entries.firstOrNull {
          it.key
            .replace("أ", "ا")
            .replace("إ", "ا")
            .replace("آ", "ا")
            .replace("ة", "ه")
            .replace("ى", "ي") == normAr
        }?.value
    }
    return null
  }

  private fun preserveInitialCase(originalToken: String, replacement: String): String {
    val firstChar = originalToken.firstOrNull() ?: return replacement
    if (!firstChar.isUpperCase() || replacement.isEmpty()) return replacement
    return replacement.replaceFirstChar { ch ->
      if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
    }
  }

  private fun capitalizeSentenceStarts(text: String): String {
    if (text.isEmpty()) return text
    val chars = text.toCharArray()
    var capitalizeNext = true
    for (i in chars.indices) {
      val ch = chars[i]
      if (capitalizeNext && ch.isLetter()) {
        if (ch.isLowerCase()) {
          chars[i] = ch.uppercaseChar()
        }
        capitalizeNext = false
      } else if (ch == '.' || ch == '!' || ch == '?') {
        capitalizeNext = true
      } else if (!ch.isWhitespace() && ch != '"' && ch != '\'' && ch != '(') {
        capitalizeNext = false
      }
    }
    return String(chars)
  }
}
