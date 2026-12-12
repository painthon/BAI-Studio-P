package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ai.ChallengeExtractor
import com.bai.studio.data.repository.ChallengeRepository
import com.bai.studio.domain.model.ChallengeBrief
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ChallengeInputMode {
    WEBPAGE_URL,
    PASTE_TEXT
}

data class ChallengeIntelUiState(
    val inputMode: ChallengeInputMode = ChallengeInputMode.WEBPAGE_URL,
    val urlInput: String = "",
    val pastedTitleInput: String = "",
    val pastedTextInput: String = "",
    val searchQuery: String = "",
    val isExtracting: Boolean = false,
    val selectedChallenge: ChallengeBrief? = null,
    val error: String? = null,
    val statusMessage: String? = null
)

@HiltViewModel
class ChallengeIntelViewModel @Inject constructor(
    private val extractor: ChallengeExtractor,
    private val repository: ChallengeRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChallengeIntelUiState())
    val uiState: StateFlow<ChallengeIntelUiState> = _uiState.asStateFlow()

    val savedChallenges: StateFlow<List<ChallengeBrief>> = combine(
        repository.challenges,
        _uiState
    ) { items, state ->
        val q = state.searchQuery.trim()
        if (q.isEmpty()) items
        else items.filter {
            it.title.contains(q, ignoreCase = true) ||
                it.summary.contains(q, ignoreCase = true) ||
                it.sourceUrl.orEmpty().contains(q, ignoreCase = true) ||
                it.rules.any { r -> r.contains(q, ignoreCase = true) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), repository.challenges.value)

    fun setInputMode(mode: ChallengeInputMode) {
        _uiState.update { it.copy(inputMode = mode, error = null) }
    }

    fun updateUrlInput(url: String) {
        _uiState.update { it.copy(urlInput = url) }
    }

    fun updatePastedTitleInput(title: String) {
        _uiState.update { it.copy(pastedTitleInput = title) }
    }

    fun updatePastedTextInput(text: String) {
        _uiState.update { it.copy(pastedTextInput = text) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun fetchAndSaveFromUrl(urlOverride: String? = null) {
        val targetUrl = (urlOverride ?: _uiState.value.urlInput).trim()
        if (targetUrl.isEmpty()) {
            _uiState.update { it.copy(error = "Enter a webpage URL") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExtracting = true, error = null, statusMessage = null) }
            extractor.fetchAndExtractFromUrl(targetUrl)
                .onSuccess { brief ->
                    val saved = repository.save(brief)
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            selectedChallenge = saved,
                            statusMessage = "Extracted and saved \"${saved.title}\" (${saved.rules.size} rules)"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            error = err.message ?: "Failed to read webpage"
                        )
                    }
                }
        }
    }

    fun extractAndSaveFromText(textOverride: String? = null, titleOverride: String? = null) {
        val rawText = (textOverride ?: _uiState.value.pastedTextInput).trim()
        val titleHint = (titleOverride ?: _uiState.value.pastedTitleInput).trim().takeIf { it.isNotEmpty() }
        if (rawText.isEmpty()) {
            _uiState.update { it.copy(error = "Paste or enter challenge text first") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExtracting = true, error = null, statusMessage = null) }
            extractor.extractFromText(rawText, titleHint)
                .onSuccess { brief ->
                    val saved = repository.save(brief)
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            selectedChallenge = saved,
                            pastedTitleInput = "",
                            pastedTextInput = "",
                            statusMessage = "Saved \"${saved.title}\" (${saved.rules.size} rules)"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isExtracting = false,
                            error = err.message ?: "Failed to extract challenge info"
                        )
                    }
                }
        }
    }

    fun selectChallenge(brief: ChallengeBrief) {
        _uiState.update { it.copy(selectedChallenge = brief) }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedChallenge = null) }
    }

    fun updateChallenge(updated: ChallengeBrief) {
        viewModelScope.launch {
            val saved = repository.save(updated)
            _uiState.update {
                it.copy(
                    selectedChallenge = saved,
                    statusMessage = "Updated \"${saved.title}\""
                )
            }
        }
    }

    fun deleteChallenge(id: String) {
        viewModelScope.launch {
            repository.delete(id)
            _uiState.update { state ->
                state.copy(
                    selectedChallenge = if (state.selectedChallenge?.id == id) null else state.selectedChallenge,
                    statusMessage = "Deleted saved challenge"
                )
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(error = null, statusMessage = null) }
    }
}
