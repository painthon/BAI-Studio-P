package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ai.BaiAgent
import com.bai.studio.data.PromptCategory
import com.bai.studio.data.PromptGenerationConfig
import com.bai.studio.data.PromptHistoryManager
import com.bai.studio.data.PromptVariableEngine
import com.bai.studio.data.SavedPromptTemplate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class QuickActionsViewModel @Inject constructor(
    private val promptHistoryManager: PromptHistoryManager,
    private val baiAgent: BaiAgent
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedTag = MutableStateFlow<String?>(null)
    val selectedTag: StateFlow<String?> = _selectedTag.asStateFlow()

    val allTemplates: StateFlow<List<SavedPromptTemplate>> = promptHistoryManager.templates

    val filteredTemplates: StateFlow<List<SavedPromptTemplate>> = combine(
        promptHistoryManager.templates,
        _searchQuery,
        _selectedTag
    ) { list, query, tag ->
        val q = query.trim()
        list.filter { item ->
            val matchesTag = tag == null || item.tags.any { it.equals(tag, ignoreCase = true) }
            val matchesQuery = q.isEmpty() ||
                item.title.contains(q, ignoreCase = true) ||
                item.userPrompt.contains(q, ignoreCase = true) ||
                item.tags.any { it.contains(q, ignoreCase = true) }
            matchesTag && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), promptHistoryManager.templates.value)

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectTag(tag: String?) {
        _selectedTag.value = if (_selectedTag.value == tag) null else tag
    }

    fun saveButton(
        title: String,
        promptText: String,
        systemPrompt: String = "",
        tagsRaw: String = "",
        existingId: String? = null
    ) {
        val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        promptHistoryManager.saveTemplate(
            title = title,
            systemPrompt = systemPrompt,
            userPrompt = promptText,
            tags = tags,
            config = PromptGenerationConfig(),
            existingId = existingId
        )
    }

    fun togglePin(id: String) = promptHistoryManager.togglePinTemplate(id)

    fun deleteButton(id: String) = promptHistoryManager.deleteTemplate(id)

    fun executeButton(
        template: SavedPromptTemplate,
        variableValues: Map<String, String> = emptyMap(),
        onDispatched: () -> Unit
    ) {
        val resolvedUser = PromptVariableEngine.interpolate(template.userPrompt, variableValues).trim()
        val resolvedSys = PromptVariableEngine.interpolate(template.systemPrompt, variableValues).trim()
        if (resolvedUser.isEmpty()) return

        promptHistoryManager.recordEntry(PromptCategory.USER_PROMPT, resolvedUser)
        if (resolvedSys.isNotEmpty()) {
            baiAgent.setSessionSystemPromptOverride(resolvedSys)
        }
        baiAgent.setSessionGenerationConfig(
            PromptGenerationConfig(
                temperature = template.temperature,
                maxTokens = template.maxTokens,
                jsonOutputMode = template.jsonOutputMode
            )
        )
        viewModelScope.launch {
            baiAgent.sendMessage(resolvedUser)
        }
        onDispatched()
    }
}
