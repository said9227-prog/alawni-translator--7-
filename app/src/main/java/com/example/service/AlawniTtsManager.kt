package com.example.service

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.domain.model.AppLanguage
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TtsState(
  val isReady: Boolean = false,
  val isSpeaking: Boolean = false,
  val activeTag: String? = null,
  val offlineVoiceLanguages: Set<AppLanguage> = emptySet(),
  val errorMessage: String? = null,
)

/**
 * Android Text-to-Speech manager supporting Arabic, English, and Indonesian.
 * Prioritizes offline installed TTS voices so pronunciation works without internet.
 */
class AlawniTtsManager(context: Context) {
  private val appContext = context.applicationContext
  private var tts: TextToSpeech? = null

  private val _state = MutableStateFlow(TtsState())
  val state: StateFlow<TtsState> = _state.asStateFlow()

  init {
    runCatching {
      tts =
        TextToSpeech(appContext) { status ->
          if (status == TextToSpeech.SUCCESS) {
            configureListenersAndVoices()
          } else {
            _state.value =
              _state.value.copy(
                isReady = false,
                errorMessage = "Text-to-Speech engine unavailable on this device.",
              )
          }
        }
    }
  }

  private fun configureListenersAndVoices() {
    val engine = tts ?: return
    engine.setOnUtteranceProgressListener(
      object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
          _state.value = _state.value.copy(isSpeaking = true, activeTag = utteranceId)
        }

        override fun onDone(utteranceId: String?) {
          _state.value = _state.value.copy(isSpeaking = false, activeTag = null)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
          _state.value = _state.value.copy(isSpeaking = false, activeTag = null)
        }
      }
    )

    val offlineSupported = mutableSetOf<AppLanguage>()
    val allVoices = runCatching { engine.voices }.getOrNull().orEmpty()
    for (lang in AppLanguage.entries) {
      val locale = lang.toLocale()
      val hasOfflineVoice =
        allVoices.any { voice ->
          voice.locale.language.equals(locale.language, ignoreCase = true) &&
            !voice.isNetworkConnectionRequired
        }
      val availability = runCatching { engine.isLanguageAvailable(locale) }.getOrDefault(-1)
      if (hasOfflineVoice || availability >= TextToSpeech.LANG_AVAILABLE) {
        offlineSupported += lang
      }
    }
    _state.value =
      _state.value.copy(
        isReady = true,
        offlineVoiceLanguages = offlineSupported,
        errorMessage = null,
      )
  }

  fun speak(
    text: String,
    language: AppLanguage,
    speed: Float = 1.0f,
    tag: String = "default",
  ): Boolean {
    val clean = text.trim()
    val engine = tts ?: return false
    if (clean.isEmpty() || !_state.value.isReady) return false

    val locale = language.toLocale()
    val result = engine.setLanguage(locale)
    if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
      _state.value =
        _state.value.copy(
          errorMessage =
            "Offline ${language.englishName} voice pack is not installed in Android TTS settings."
        )
      return false
    }

    // Prefer an offline voice if one is available for this locale
    val offlineVoice =
      runCatching { engine.voices }
        .getOrNull()
        ?.firstOrNull {
          it.locale.language.equals(locale.language, ignoreCase = true) &&
            !it.isNetworkConnectionRequired
        }
    if (offlineVoice != null) {
      runCatching { engine.voice = offlineVoice }
    }

    engine.setSpeechRate(speed.coerceIn(0.5f, 1.75f))
    _state.value = _state.value.copy(errorMessage = null, isSpeaking = true, activeTag = tag)
    engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, tag)
    return true
  }

  fun stop() {
    runCatching { tts?.stop() }
    _state.value = _state.value.copy(isSpeaking = false, activeTag = null)
  }

  fun shutdown() {
    runCatching {
      tts?.stop()
      tts?.shutdown()
    }
    tts = null
  }

  private fun AppLanguage.toLocale(): Locale =
    when (this) {
      AppLanguage.ARABIC -> Locale.forLanguageTag("ar")
      AppLanguage.ENGLISH -> Locale.US
      AppLanguage.INDONESIAN -> Locale.forLanguageTag("id-ID")
    }
}
