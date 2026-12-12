package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ai.AIProviderRepository
import com.bai.studio.ble.BruceTransportMultiplexer
import com.bai.studio.ble.WifiConnectionState
import com.bai.studio.data.CoachContextSnapshot
import com.bai.studio.data.CoachDomain
import com.bai.studio.data.CoachMemoryManager
import com.bai.studio.data.CoachMessage
import com.bai.studio.data.CoachMode
import com.bai.studio.data.CoachOfflineResponder
import com.bai.studio.data.CoachPersistedState
import com.bai.studio.data.TacticalTopic
import com.bai.studio.voice.BaiTtsService
import com.bai.studio.voice.TtsState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class IntelligentCoachViewModel @Inject constructor(
    private val aiRepository: AIProviderRepository,
    private val memoryManager: CoachMemoryManager,
    private val transportMultiplexer: BruceTransportMultiplexer,
    private val ttsService: BaiTtsService
) : ViewModel() {

    val persistedState: StateFlow<CoachPersistedState> = memoryManager.state

    private val _domain = MutableStateFlow(CoachDomain.RF_SIGNALS)
    val domain: StateFlow<CoachDomain> = _domain.asStateFlow()

    private val _mode = MutableStateFlow(CoachMode.TACTICAL)
    val mode: StateFlow<CoachMode> = _mode.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    val isSpeaking: StateFlow<Boolean> = ttsService.state
        .map { it is TtsState.Speaking }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val liveContext: StateFlow<CoachContextSnapshot> = combine(
        transportMultiplexer.activeTransport,
        transportMultiplexer.wifiTargetIp,
        transportMultiplexer.wifiConnectionState
    ) { transport, wifiIp, wifiState ->
        val wifiSummary = wifiIp ?: when (wifiState) {
            is WifiConnectionState.Connected -> wifiState.ip
            is WifiConnectionState.Connecting -> "Connecting(${wifiState.ip})"
            is WifiConnectionState.Error -> "Error"
            WifiConnectionState.Disconnected -> null
        }
        CoachContextSnapshot(
            activeTransport = transport.name,
            wifiTargetIp = wifiSummary,
            activeProvider = aiRepository.getActiveProvider().name
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, CoachContextSnapshot())

    fun setDomain(domain: CoachDomain) {
        _domain.value = domain
    }

    fun setMode(mode: CoachMode) {
        _mode.value = mode
    }

    fun focusTopic(
        topic: TacticalTopic,
        preferredMode: CoachMode? = null,
        autoPrompt: String? = null,
        activeRouteTitle: String = topic.title
    ) {
        _domain.value = topic.coachDomain
        if (preferredMode != null) {
            _mode.value = preferredMode
        }
        if (!autoPrompt.isNullOrBlank()) {
            sendMessage(autoPrompt, activeRouteTitle)
        }
    }

    fun sendMessage(userText: String, activeRouteTitle: String = "Chat") {
        val clean = userText.trim()
        if (clean.isEmpty() || _isBusy.value) return
        val activeDomain = _domain.value
        val activeMode = _mode.value
        val ctx = liveContext.value.copy(
            activeRouteTitle = activeRouteTitle,
            activeProvider = aiRepository.getActiveProvider().name
        )

        val userMsg = CoachMessage(
            isUser = true,
            text = clean,
            domain = activeDomain,
            mode = activeMode
        )
        memoryManager.appendMessages(userMsg)
        if (activeMode == CoachMode.DRILL) {
            memoryManager.incrementDrillMastery()
        }

        viewModelScope.launch {
            _isBusy.value = true
            try {
                val sysPrompt = memoryManager.buildSystemPrompt(activeDomain, activeMode, ctx)
                val result = aiRepository.generateText(
                    prompt = clean,
                    systemPrompt = sysPrompt
                )
                result.onSuccess { reply ->
                    val text = reply.trim()
                    if (text.isNotEmpty()) {
                        memoryManager.appendMessages(
                            CoachMessage(
                                isUser = false,
                                text = text,
                                domain = activeDomain,
                                mode = activeMode
                            )
                        )
                    } else {
                        val offline = CoachOfflineResponder.respond(clean, activeDomain, activeMode, ctx)
                        memoryManager.appendMessages(offline)
                    }
                }.onFailure {
                    val offline = CoachOfflineResponder.respond(clean, activeDomain, activeMode, ctx)
                    memoryManager.appendMessages(offline)
                }
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun togglePin(messageId: String) = memoryManager.togglePin(messageId)

    fun clearHistory() = memoryManager.clearHistory()

    fun speak(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch {
            ttsService.speak(text)
        }
    }

    fun stopSpeaking() {
        ttsService.stop()
    }

    override fun onCleared() {
        super.onCleared()
        ttsService.stop()
    }
}
