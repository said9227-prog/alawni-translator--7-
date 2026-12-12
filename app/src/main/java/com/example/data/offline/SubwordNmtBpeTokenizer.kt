package com.example.data.offline

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin implementation of SubwordNMT (`apply_bpe.py` #version: 0.2) paired with
 * Moses-compatible punctuation normalization, escaping, tokenization, and detokenization
 * used by Argos Translate v1.9 OPUS-MT (`id_en`, `en_id`) `.argosmodel` packages.
 */
class SubwordNmtBpeTokenizer(
  bpeModelFile: File,
  private val separator: String = "@@",
) {
  private val bpeRanks: Map<String, Map<String, Int>>
  private val wordCache = ConcurrentHashMap<String, List<String>>()

  init {
    require(bpeModelFile.exists() && bpeModelFile.isFile) {
      "Missing BPE model file: ${bpeModelFile.absolutePath}"
    }
    val ranks = HashMap<String, HashMap<String, Int>>(8_192)
    var index = 0
    bpeModelFile.bufferedReader(Charsets.UTF_8).useLines { lines ->
      for (rawLine in lines) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#version:")) continue
        val splitIdx = line.indexOf(' ')
        if (splitIdx <= 0 || splitIdx >= line.length - 1) continue
        val first = line.substring(0, splitIdx)
        val second = line.substring(splitIdx + 1).trim()
        if (second.isEmpty() || ' ' in second) continue
        val inner = ranks.getOrPut(first) { HashMap(4) }
        if (second !in inner) {
          inner[second] = index++
        }
      }
    }
    bpeRanks = ranks
  }

  fun encode(sentence: String): List<String> {
    val preTokens = mosesTokenize(sentence)
    if (preTokens.isEmpty()) return emptyList()
    val output = ArrayList<String>(preTokens.size * 2)
    for (token in preTokens) {
      output.addAll(segmentWord(token))
    }
    return output
  }

  fun decode(tokens: List<String>): String {
    if (tokens.isEmpty()) return ""
    val joined = tokens.joinToString(" ").replace("$separator ", "").let { raw ->
      if (raw.endsWith(separator)) raw.dropLast(separator.length) else raw
    }
    val words = joined.split(' ').filter { it.isNotEmpty() }
    return mosesDetokenize(words)
  }

  internal fun segmentWord(orig: String): List<String> {
    if (orig.isEmpty()) return emptyList()
    wordCache[orig]?.let { return it }

    // Protected Moses entities & single characters pass directly
    if (orig.length == 1 || orig in PROTECTED_MOSES_TOKENS) {
      return listOf(orig)
    }

    val word = ArrayList<String>(orig.length)
    var cpIdx = 0
    while (cpIdx < orig.length) {
      val cp = orig.codePointAt(cpIdx)
      val charLen = Character.charCount(cp)
      word.add(orig.substring(cpIdx, cpIdx + charLen))
      cpIdx += charLen
    }
    if (word.size <= 1) {
      return listOf(orig)
    }
    word[word.lastIndex] = word[word.lastIndex] + END_OF_WORD

    while (word.size > 1) {
      var bestFirst: String? = null
      var bestSecond: String? = null
      var bestRank = Int.MAX_VALUE
      val lastIdx = word.size - 1
      for (i in 0 until lastIdx) {
        val first = word[i]
        val second = word[i + 1]
        val rank = bpeRanks[first]?.get(second)
        if (rank != null && rank < bestRank) {
          bestRank = rank
          bestFirst = first
          bestSecond = second
        }
      }
      if (bestFirst == null || bestSecond == null) break

      val mergedTerm = bestFirst + bestSecond
      var readIdx = 0
      var writeIdx = 0
      while (readIdx < word.size) {
        if (readIdx < word.size - 1 && word[readIdx] == bestFirst && word[readIdx + 1] == bestSecond) {
          word[writeIdx++] = mergedTerm
          readIdx += 2
        } else {
          word[writeIdx++] = word[readIdx++]
        }
      }
      while (word.size > writeIdx) {
        word.removeAt(word.lastIndex)
      }
      if (word.size == 1) break
    }

    if (word.last() == END_OF_WORD) {
      word.removeAt(word.lastIndex)
    } else if (word.last().endsWith(END_OF_WORD)) {
      word[word.lastIndex] = word.last().removeSuffix(END_OF_WORD)
    }

    if (word.isEmpty()) return listOf(orig)
    val lastOut = word.lastIndex
    val result = ArrayList<String>(word.size)
    for (idx in 0..lastOut) {
      val noMarker = word[idx].replace(END_OF_WORD, "")
      result.add(if (idx < lastOut) "$noMarker$separator" else noMarker)
    }
    if (wordCache.size < 4096) {
      wordCache[orig] = result
    }
    return result
  }

  internal fun mosesTokenize(text: String): List<String> {
    var s = normalizePunctuation(text).trim()
    if (s.isEmpty()) return emptyList()

    // Pad general punctuation, preserve apostrophes inside words until contraction split
    s = PUNCT_SEPARATE_REGEX.replace(s, " $1 ")
    // Separate commas except between digits (e.g. 1,000)
    s = COMMA_NON_DIGIT_LEFT.replace(s, "$1 , ")
    s = COMMA_NON_DIGIT_RIGHT.replace(s, " , $1")
    // Separate periods except between digits (e.g. 3.14)
    s = DOT_TRAILING_OR_NON_DIGIT.replace(s, "$1 . ")
    // Split English contractions before escaping apostrophe -> &apos;
    s = CONTRACTION_NT_REGEX.replace(s, "$1 't")
    s = CONTRACTION_SUFFIX_REGEX.replace(s, "$1 '$2")
    s = STANDALONE_APOSTROPHE_REGEX.replace(s, " ' ")
    // Aggressive hyphen split inside alphanumeric words (Moses `@-@`)
    s = INLINE_HYPHEN_REGEX.replace(s, " @-@ ")

    return s
      .trim()
      .split(WHITESPACE_REGEX)
      .filter { it.isNotEmpty() }
      .map { escapeMosesEntity(it) }
  }

  internal fun mosesDetokenize(tokens: List<String>): String {
    if (tokens.isEmpty()) return ""
    var out =
      tokens
        .joinToString(" ")
        .replace(" @-@ ", "-")
        .replace("@-@", "-")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#91;", "[")
        .replace("&#93;", "]")

    out = DETOKENIZE_CONTRACTION_REGEX.replace(out, "$1")
    out = DETOKENIZE_NT_REGEX.replace(out, "$1")
    out = DETOKENIZE_CLOSING_PUNCT_REGEX.replace(out, "$1")
    out = DETOKENIZE_OPENING_BRACKET_REGEX.replace(out, "$1")
    out =
      DETOKENIZE_QUOTE_REGEX.replace(out) { m ->
        val prevIdx = m.range.first - 1
        if (prevIdx >= 0 && out[prevIdx] in listOf(' ', '(', '[')) " \"" else "\""
      }
    return out.replace(WHITESPACE_REGEX, " ").trim()
  }

  private fun normalizePunctuation(input: String): String =
    input
      .replace("\r\n", " ")
      .replace('\n', ' ')
      .replace('\r', ' ')
      .replace('\u00A0', ' ')
      .replace('“', '"')
      .replace('”', '"')
      .replace('„', '"')
      .replace('«', '"')
      .replace('»', '"')
      .replace('’', '\'')
      .replace('‘', '\'')
      .replace('‚', '\'')
      .replace('`', '\'')
      .replace('—', '-')
      .replace('–', '-')

  private fun escapeMosesEntity(token: String): String =
    when (token) {
      "&" -> "&amp;"
      "<" -> "&lt;"
      ">" -> "&gt;"
      "\"" -> "&quot;"
      "'" -> "&apos;"
      "[" -> "&#91;"
      "]" -> "&#93;"
      else ->
        if (token.startsWith("'") && token.length > 1) {
          "&apos;" + token.substring(1)
        } else {
          token
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("[", "&#91;")
            .replace("]", "&#93;")
        }
    }

  companion object {
    private const val END_OF_WORD = "</w>"
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val PUNCT_SEPARATE_REGEX = Regex("""([!?;:()\[\]{}"<>«»])""")
    private val COMMA_NON_DIGIT_LEFT = Regex("""([^\d]),""")
    private val COMMA_NON_DIGIT_RIGHT = Regex(""",([^\d])""")
    private val DOT_TRAILING_OR_NON_DIGIT = Regex("""([^\d])\.(\s|$|[)"'])""")
    private val CONTRACTION_NT_REGEX = Regex("""(\p{L}+n)'(t)\b""", RegexOption.IGNORE_CASE)
    private val CONTRACTION_SUFFIX_REGEX =
      Regex("""(\p{L}+)'(s|m|d|re|ve|ll)\b""", RegexOption.IGNORE_CASE)
    private val STANDALONE_APOSTROPHE_REGEX =
      Regex("""'(?!(?:s|m|d|re|ve|ll|t)\b)""", RegexOption.IGNORE_CASE)
    private val INLINE_HYPHEN_REGEX = Regex("""(?<=[\p{L}\p{N}])-(?=[\p{L}\p{N}])""")
    private val DETOKENIZE_CONTRACTION_REGEX =
      Regex("""\s+('(?:s|m|d|re|ve|ll|t|n't))\b""", RegexOption.IGNORE_CASE)
    private val DETOKENIZE_NT_REGEX = Regex("""\s+(n't)\b""", RegexOption.IGNORE_CASE)
    private val DETOKENIZE_CLOSING_PUNCT_REGEX = Regex("""\s+([.,!?;:)\]}%])""")
    private val DETOKENIZE_OPENING_BRACKET_REGEX = Regex("""([(\[{])\s+""")
    private val DETOKENIZE_QUOTE_REGEX = Regex("""\s+([""])""")
    private val PROTECTED_MOSES_TOKENS =
      setOf(
        "@-@",
        "&amp;",
        "&lt;",
        "&gt;",
        "&quot;",
        "&apos;",
        "&#91;",
        "&#93;",
        "&apos;s",
        "&apos;t",
        "&apos;re",
        "&apos;ve",
        "&apos;ll",
        "&apos;m",
        "&apos;d",
        "&apos;S",
        "&apos;T",
        "&apos;RE",
        "&apos;VE",
        "&apos;LL",
        "&apos;M",
        "&apos;D",
      )
  }
}
