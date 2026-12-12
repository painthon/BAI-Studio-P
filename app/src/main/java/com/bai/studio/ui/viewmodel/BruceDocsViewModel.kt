package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.data.BruceDocMeta
import com.bai.studio.data.BruceDocSearchHit
import com.bai.studio.data.BruceDocsRepository
import com.bai.studio.data.BruceDocsSyncMetadata
import com.bai.studio.data.BruceDocsSyncStatus
import com.bai.studio.data.TacticalTopic
import com.bai.studio.voice.BaiTtsService
import com.bai.studio.voice.TtsState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class BruceDocsViewModel @Inject constructor(
    private val repository: BruceDocsRepository,
    private val ttsService: BaiTtsService
) : ViewModel() {

    val docs: List<BruceDocMeta> = repository.catalog
    val syncMeta: StateFlow<BruceDocsSyncMetadata> = repository.syncMeta
    val syncStatus: StateFlow<BruceDocsSyncStatus> = repository.syncStatus

    private val _selectedDoc = MutableStateFlow(docs.first())
    val selectedDoc: StateFlow<BruceDocMeta> = _selectedDoc.asStateFlow()

    private val _docContent = MutableStateFlow("")
    val docContent: StateFlow<String> = _docContent.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchHits = MutableStateFlow<List<BruceDocSearchHit>>(emptyList())
    val searchHits: StateFlow<List<BruceDocSearchHit>> = _searchHits.asStateFlow()

    val isSpeaking: StateFlow<Boolean> = ttsService.state
        .map { it is TtsState.Speaking }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        selectDoc(docs.first())
    }

    fun selectDoc(doc: BruceDocMeta) {
        _selectedDoc.value = doc
        viewModelScope.launch {
            _docContent.value = repository.readDoc(doc.fileName)
        }
    }

    fun openByTopic(topic: TacticalTopic) {
        val match = docs.firstOrNull { it.topic == topic } ?: docs.first()
        selectDoc(match)
    }

    fun updateSearch(query: String) {
        _searchQuery.value = query
        viewModelScope.launch {
            _searchHits.value = repository.searchDocs(query)
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            repository.syncAllFromGitHub()
            _docContent.value = repository.readDoc(_selectedDoc.value.fileName)
        }
    }

    fun toggleSpeakCurrentDoc() {
        if (isSpeaking.value) {
            ttsService.stop()
        } else {
            val clean = _docContent.value
                .replace(Regex("```[\\s\\S]*?```"), "Code block omitted.")
                .replace(Regex("[#*`|>]"), " ")
                .take(3500)
            if (clean.isNotBlank()) {
                viewModelScope.launch { ttsService.speak(clean) }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        ttsService.stop()
    }
}
