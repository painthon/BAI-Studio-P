package com.bai.studio.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class VoicePhase { IDLE, LISTENING, AWAITING_REPLY, SPEAKING }

data class VoiceConversationState(
    val active: Boolean = false,
    val phase: VoicePhase = VoicePhase.IDLE,
    /** Honest status line: "Listening…", "You: …", or the real error. Null when idle. */
    val note: String? = null
)

/**
 * Hands-free "/voice" loop: listen (SpeechRecognizer) -> ask(text) -> speak(reply) -> listen.
 * Self-contained and Compose-free. The host app supplies its own ask/speak plumbing.
 * Mic permission (RECORD_AUDIO) must be granted by the caller BEFORE start().
 * Must be created/used on the main thread.
 */
class VoiceConversationController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ask: (String) -> Unit,
    private val speak: (String) -> Unit,
    private val stopSpeaking: () -> Unit,
    private val isBusy: Flow<Boolean>,
    private val isSpeaking: Flow<Boolean>,
    private val lastReply: () -> String?,
    private val stopPhrases: Set<String> = setOf("stop", "hang up", "end voice", "stop voice"),
    private val maxMisses: Int = 3
) {
    private val _state = MutableStateFlow(VoiceConversationState())
    val state: StateFlow<VoiceConversationState> = _state.asStateFlow()

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var misses = 0
    private var turnJob: Job? = null

    fun handleCommand(input: String, requestMicIfNeeded: () -> Boolean): Boolean {
        return when (input.trim().lowercase()) {
            "/voice", "/voice start" -> { if (requestMicIfNeeded()) start(); true }
            "/voice stop", "/voice off" -> { stop("Voice conversation ended"); true }
            else -> false
        }
    }

    fun start() {
        if (_state.value.active) return
        misses = 0
        _state.value = VoiceConversationState(active = true, phase = VoicePhase.LISTENING, note = "Listening…")
        listenOnce()
    }

    fun stop(note: String? = null) {
        turnJob?.cancel()
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy(); recognizer = null
        stopSpeaking()
        _state.value = VoiceConversationState(active = false, phase = VoicePhase.IDLE, note = note)
    }

    fun release() = stop(null)

    private fun listenOnce() {
        if (!_state.value.active) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            stop("Speech recognition unavailable on this device"); return
        }
        recognizer?.destroy()
        val rec = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _state.value = _state.value.copy(phase = VoicePhase.LISTENING, note = "Listening…")
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { _state.value = _state.value.copy(note = "Processing…") }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                if (!_state.value.active) return
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    stop("Microphone permission required"); return
                }
                misses++
                if (misses >= maxMisses) {
                    stop(
                        if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                            "Voice ended: no speech heard"
                        else "Voice ended: recognizer error ($error)"
                    )
                } else {
                    handler.postDelayed({ listenOnce() }, 600)
                }
            }
            override fun onResults(results: Bundle?) {
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim()
                if (heard.isBlank()) { handler.postDelayed({ listenOnce() }, 400); return }
                misses = 0
                if (heard.lowercase() in stopPhrases) { stop("Voice conversation ended"); return }
                _state.value = _state.value.copy(phase = VoicePhase.AWAITING_REPLY, note = "You: $heard")
                runTurn(heard)
            }
        })
        rec.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            }
        )
    }

    private fun runTurn(heard: String) {
        turnJob?.cancel()
        turnJob = scope.launch {
            ask(heard)
            withTimeoutOrNull(5_000) { isBusy.first { it } }
            isBusy.first { !it }
            if (!_state.value.active) return@launch
            val reply = lastReply()
            if (reply.isNullOrBlank()) {
                _state.value = _state.value.copy(note = "No reply received")
                listenOnce(); return@launch
            }
            _state.value = _state.value.copy(phase = VoicePhase.SPEAKING, note = "Speaking…")
            speak(reply)
            withTimeoutOrNull(3_000) { isSpeaking.first { it } }
            isSpeaking.first { !it }
            delay(300)
            if (_state.value.active) listenOnce()
        }
    }
}
