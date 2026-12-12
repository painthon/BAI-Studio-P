package com.bai.studio.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.bai.studio.data.SettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On-device Text-to-Speech service backed by Android's native [TextToSpeech] engine.
 * Operates completely offline with zero external API calls or API keys required.
 */
@Singleton
class BaiTtsService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsStore: SettingsStore
) {
    private val _state = MutableStateFlow<TtsState>(TtsState.Idle)
    val state: StateFlow<TtsState> = _state.asStateFlow()

    private val engineMutex = Mutex()

    @Volatile
    private var ttsEngine: TextToSpeech? = null

    @Volatile
    private var engineReady = false

    @Volatile
    private var activeUtteranceId: String? = null

    /**
     * Speak the given text aloud using the selected on-device voice profile.
     */
    suspend fun speak(text: String) {
        if (text.isBlank()) return

        stop()

        val cleanedText = cleanTextForSpeech(text)
        if (cleanedText.isBlank()) {
            _state.value = TtsState.Idle
            return
        }

        val voiceId = settingsStore.ttsVoiceId.first()
        val voiceProfile = resolveVoiceProfile(voiceId)
        _state.value = TtsState.Loading

        val initialized = ensureEngineInitialized()
        if (!initialized) {
            _state.value = TtsState.Error("On-device TTS engine unavailable")
            return
        }

        val utteranceId = UUID.randomUUID().toString()
        activeUtteranceId = utteranceId

        withContext(Dispatchers.Main) {
            val engine = ttsEngine
            if (engine == null || !engineReady) {
                activeUtteranceId = null
                _state.value = TtsState.Error("TTS engine not ready")
                return@withContext
            }

            engine.setSpeechRate(voiceProfile.speechRate)
            engine.setPitch(voiceProfile.pitch)

            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }
            val enqueueStatus = engine.speak(cleanedText, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            if (enqueueStatus != TextToSpeech.SUCCESS) {
                activeUtteranceId = null
                _state.value = TtsState.Error("Failed to queue speech output")
            }
        }
    }

    /**
     * Stop current playback immediately.
     */
    fun stop() {
        activeUtteranceId = null
        try {
            ttsEngine?.stop()
        } catch (_: Exception) {
        }
        _state.value = TtsState.Idle
    }

    /**
     * Release native TTS resources when tearing down.
     */
    fun shutdown() {
        stop()
        engineReady = false
        try {
            ttsEngine?.shutdown()
        } catch (_: Exception) {
        }
        ttsEngine = null
    }

    /**
     * Check if TTS is enabled in user settings (no external API key required).
     */
    suspend fun isAvailable(): Boolean {
        return settingsStore.ttsEnabled.first()
    }

    private suspend fun ensureEngineInitialized(): Boolean = engineMutex.withLock {
        if (engineReady && ttsEngine != null) return@withLock true

        val initDeferred = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            var created: TextToSpeech? = null
            created = TextToSpeech(context.applicationContext) { status ->
                val ok = status == TextToSpeech.SUCCESS
                if (ok) {
                    runCatching {
                        val langResult = created?.setLanguage(Locale.getDefault())
                        if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                            langResult == TextToSpeech.LANG_NOT_SUPPORTED
                        ) {
                            created?.setLanguage(Locale.US)
                        }
                    }
                    created?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            if (utteranceId == activeUtteranceId) {
                                _state.value = TtsState.Speaking
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            if (utteranceId == activeUtteranceId) {
                                activeUtteranceId = null
                                _state.value = TtsState.Idle
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            if (utteranceId == activeUtteranceId) {
                                activeUtteranceId = null
                                _state.value = TtsState.Error("Speech synthesis error")
                            }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            if (utteranceId == activeUtteranceId) {
                                activeUtteranceId = null
                                _state.value = TtsState.Error("Speech synthesis error ($errorCode)")
                            }
                        }
                    })
                } else {
                    Log.w(TAG, "Android TextToSpeech initialization failed with status=$status")
                }
                engineReady = ok
                if (!initDeferred.isCompleted) {
                    initDeferred.complete(ok)
                }
            }
            ttsEngine = created
        }

        val ready = withTimeoutOrNull(4_000L) { initDeferred.await() } ?: false
        if (!ready) {
            runCatching { ttsEngine?.shutdown() }
            ttsEngine = null
            engineReady = false
        }
        ready
    }

    private fun resolveVoiceProfile(voiceId: String): VoiceOption {
        return AVAILABLE_VOICES.find { it.id.equals(voiceId, ignoreCase = true) }
            ?: AVAILABLE_VOICES.first()
    }

    /**
     * Clean text for speech: remove markdown, code blocks, image descriptions, etc.
     */
    private fun cleanTextForSpeech(text: String): String {
        return text
            .replace(CODE_BLOCK_REGEX, "")
            .replace(INLINE_CODE_REGEX, "")
            .replace(ATTACHED_IMAGE_REGEX, "")
            .replace(IMAGE_COUNT_REGEX, "")
            .replace(MARKDOWN_EMPHASIS_REGEX, "$1")
            .replace(MARKDOWN_HEADING_REGEX, "")
            .replace(MARKDOWN_LINK_REGEX, "$1")
            .replace(MARKDOWN_BULLET_REGEX, "")
            .replace(MULTI_NEWLINE_REGEX, "\n\n")
            .trim()
    }

    companion object {
        private const val TAG = "BaiTtsService"
        private val CODE_BLOCK_REGEX = Regex("```[\\s\\S]*?```")
        private val INLINE_CODE_REGEX = Regex("`[^`]+`")
        private val ATTACHED_IMAGE_REGEX = Regex("\\[Attached image:.*?]")
        private val IMAGE_COUNT_REGEX = Regex("\\[\\d+ image\\(s\\).*?]")
        private val MARKDOWN_EMPHASIS_REGEX = Regex("\\*{1,3}([^*]+)\\*{1,3}")
        private val MARKDOWN_HEADING_REGEX = Regex("^#{1,6}\\s+", RegexOption.MULTILINE)
        private val MARKDOWN_LINK_REGEX = Regex("\\[([^]]+)]\\([^)]+\\)")
        private val MARKDOWN_BULLET_REGEX = Regex("^\\s*[-*+]\\s+", RegexOption.MULTILINE)
        private val MULTI_NEWLINE_REGEX = Regex("\\n{3,}")

        // On-device Android TextToSpeech profiles (pitch & speech rate)
        val AVAILABLE_VOICES = listOf(
            VoiceOption("natural", "Natural", "Balanced, clear standard voice", pitch = 1.0f, speechRate = 1.0f),
            VoiceOption("briefing", "Briefing", "Measured operator cadence", pitch = 0.96f, speechRate = 0.94f),
            VoiceOption("fast", "Rapid Ops", "Fast tactical readout", pitch = 1.0f, speechRate = 1.20f),
            VoiceOption("deep", "Deep", "Lower pitch, authoritative", pitch = 0.84f, speechRate = 0.96f),
            VoiceOption("bright", "Bright", "Crisp higher register", pitch = 1.12f, speechRate = 1.04f),
            VoiceOption("calm", "Calm", "Relaxed, steady narration", pitch = 0.95f, speechRate = 0.88f)
        )
    }
}

data class VoiceOption(
    val id: String,
    val name: String,
    val description: String,
    val pitch: Float = 1.0f,
    val speechRate: Float = 1.0f
)

sealed class TtsState {
    data object Idle : TtsState()
    data object Loading : TtsState()
    data object Speaking : TtsState()
    data class Error(val message: String) : TtsState()
}
