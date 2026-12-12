package com.example.data.online

import com.example.domain.model.AppLanguage
import com.example.domain.model.OnlineProviderType
import com.example.domain.model.TranslationMode
import com.example.domain.model.TranslationResult
import com.example.domain.model.TranslationStyle
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class OnlineProviderConfig(
  val providerType: OnlineProviderType = OnlineProviderType.LIBRE_TRANSLATE,
  val endpointUrl: String,
  val apiKey: String = "",
  val timeoutSeconds: Int = 12,
  val modelName: String = "",
)

interface OnlineTranslationProvider {
  suspend fun translate(
    text: String,
    source: AppLanguage,
    target: AppLanguage,
    style: TranslationStyle,
    config: OnlineProviderConfig,
  ): TranslationResult
}

/**
 * Exclusive LibreTranslate client (powered by Argos Translate).
 * Supports public HTTPS LibreTranslate instances as well as private self-hosted servers
 * (`localhost`, `127.0.0.1`, LAN `192.168.x.x` / `10.x.x.x`), `/languages` health checks,
 * `/detect`, `/translate`, and automatic 2-step `ar -> en -> id` fallback if the server lacks direct `ar-id`.
 */
class LibreTranslateClient(
  private val baseClient: OkHttpClient = OkHttpClient(),
) : OnlineTranslationProvider {

  private val json = Json { ignoreUnknownKeys = true }
  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
  private val clientCache = ConcurrentHashMap<Int, OkHttpClient>()

  override suspend fun translate(
    text: String,
    source: AppLanguage,
    target: AppLanguage,
    style: TranslationStyle,
    config: OnlineProviderConfig,
  ): TranslationResult =
    withContext(Dispatchers.IO) {
      val startMs = System.currentTimeMillis()
      val endpoint = normalizeTranslateEndpoint(config.endpointUrl)
      require(endpoint.isNotBlank()) { "LibreTranslate server URL is empty." }
      require(isEndpointSecureOrPrivate(endpoint)) {
        "Public cleartext HTTP rejected. Use HTTPS for public servers, or http://localhost / private LAN IP for self-hosted LibreTranslate."
      }

      val client = buildClient(config.timeoutSeconds)
      try {
        val translated = executeTranslateCall(client, endpoint, text, source.code, target.code, config.apiKey)
        TranslationResult(
          sourceText = text,
          translatedText = translated,
          effectiveSourceLanguage = source,
          targetLanguage = target,
          modeUsed = TranslationMode.ONLINE,
          engineLabel = "LibreTranslate (Argos Engine)",
          isPivotTranslation = false,
          styleApplied = style,
          fromCache = false,
          latencyMs = System.currentTimeMillis() - startMs,
        )
      } catch (ex: IOException) {
        // Some LibreTranslate/Argos servers only expose English-anchored pairs (ar<->en, id<->en).
        // Only pivot via English when the server specifically rejects direct ar<->id pairing,
        // NOT when an API key is missing or server is unreachable.
        val needsPivot =
          (source == AppLanguage.ARABIC && target == AppLanguage.INDONESIAN) ||
            (source == AppLanguage.INDONESIAN && target == AppLanguage.ARABIC)
        val msgLower = ex.message?.lowercase().orEmpty()
        val isUnsupportedPairError =
          msgLower.contains("400") &&
            (msgLower.contains("not supported") ||
              msgLower.contains("cannot translate") ||
              msgLower.contains("unsupported") ||
              msgLower.contains("pair"))
        if (needsPivot && isUnsupportedPairError) {
          val intermediate =
            executeTranslateCall(client, endpoint, text, source.code, AppLanguage.ENGLISH.code, config.apiKey)
          val finalOut =
            executeTranslateCall(client, endpoint, intermediate, AppLanguage.ENGLISH.code, target.code, config.apiKey)
          TranslationResult(
            sourceText = text,
            translatedText = finalOut,
            effectiveSourceLanguage = source,
            targetLanguage = target,
            modeUsed = TranslationMode.ONLINE,
            engineLabel = "LibreTranslate (Argos 2-Step Pivot)",
            isPivotTranslation = true,
            intermediateEnglishText = intermediate,
            pivotRouteLabel = "${source.code} → en → ${target.code}",
            styleApplied = style,
            fromCache = false,
            latencyMs = System.currentTimeMillis() - startMs,
          )
        } else {
          throw ex
        }
      }
    }

  suspend fun checkHealth(config: OnlineProviderConfig): Result<List<String>> =
    withContext(Dispatchers.IO) {
      runCatching {
        val translateUrl = normalizeTranslateEndpoint(config.endpointUrl)
        require(translateUrl.isNotBlank()) { "Server URL is empty." }
        require(isEndpointSecureOrPrivate(translateUrl)) {
          "Public HTTP URLs are blocked; use HTTPS or a private/local LibreTranslate server."
        }
        val baseUrl = translateUrl.removeSuffix("/translate")
        val languagesUrl = "$baseUrl/languages"
        val client = buildClient(config.timeoutSeconds.coerceAtMost(8))
        val request = Request.Builder().url(languagesUrl).get().build()
        val body =
          client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
              error("HTTP ${response.code} from $languagesUrl")
            }
            response.body?.string().orEmpty()
          }
        parseLanguagesResponse(body)
      }
    }

  private fun executeTranslateCall(
    client: OkHttpClient,
    endpoint: String,
    text: String,
    sourceCode: String,
    targetCode: String,
    apiKey: String,
  ): String {
    val request = buildHttpRequest(text, sourceCode, targetCode, apiKey, endpoint)
    val bodyString =
      client.newCall(request).execute().use { response ->
        val raw = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
          val serverError =
            runCatching { json.parseToJsonElement(raw).jsonObject["error"]?.jsonPrimitive?.content }
              .getOrNull()
              ?.takeIf { it.isNotBlank() }
              ?: raw.take(180)
          throw IOException("HTTP ${response.code} from LibreTranslate: $serverError")
        }
        raw
      }
    val translated = parseTranslatedText(bodyString)
    if (translated.isBlank()) {
      throw IOException("Empty translation response from LibreTranslate")
    }
    return translated
  }

  internal fun buildHttpRequest(
    text: String,
    sourceCode: String,
    targetCode: String,
    apiKey: String,
    endpoint: String,
  ): Request {
    val payload =
      buildJsonObject {
        put("q", text)
        put("source", sourceCode)
        put("target", targetCode)
        put("format", "text")
        if (apiKey.isNotBlank()) put("api_key", apiKey)
      }.toString()
    return Request.Builder()
      .url(endpoint)
      .header("User-Agent", "AlawniTranslator/1.0 (Android)")
      .post(payload.toRequestBody(jsonMediaType))
      .build()
  }

  internal fun parseTranslatedText(rawBody: String): String {
    val root = json.parseToJsonElement(rawBody).jsonObject
    return root["translatedText"]?.jsonPrimitive?.content.orEmpty()
  }

  internal fun parseLanguagesResponse(rawBody: String): List<String> {
    if (rawBody.isBlank()) return emptyList()
    return json.parseToJsonElement(rawBody).jsonArray.mapNotNull {
      it.jsonObject["code"]?.jsonPrimitive?.content
    }
  }

  private fun buildClient(timeoutSeconds: Int): OkHttpClient =
    clientCache.computeIfAbsent(timeoutSeconds.coerceIn(2, 60)) { timeout ->
      baseClient
        .newBuilder()
        .connectTimeout(timeout.coerceAtMost(4).toLong(), TimeUnit.SECONDS)
        .readTimeout(timeout.toLong(), TimeUnit.SECONDS)
        .writeTimeout(timeout.toLong(), TimeUnit.SECONDS)
        .callTimeout(timeout.toLong(), TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    }

  companion object {
    fun normalizeTranslateEndpoint(raw: String): String {
      val trimmed = raw.trim().trimEnd('/')
      if (trimmed.isEmpty()) return OnlineProviderType.LIBRE_TRANSLATE.defaultEndpoint
      return if (trimmed.endsWith("/translate")) trimmed else "$trimmed/translate"
    }

    fun isEndpointSecureOrPrivate(endpoint: String): Boolean {
      val lower = endpoint.trim().lowercase()
      if (lower.startsWith("https://")) return true
      if (!lower.startsWith("http://")) return false
      val host = lower.removePrefix("http://").substringBefore("/").substringBefore(":")
      return host == "localhost" ||
        host == "127.0.0.1" ||
        host == "10.0.2.2" ||
        host.startsWith("192.168.") ||
        host.startsWith("10.") ||
        host.endsWith(".local")
    }
  }
}
