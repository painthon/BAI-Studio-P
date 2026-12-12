package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.bai.studio.data.BruceDojoCatalog
import com.bai.studio.data.BruceDojoProgressManager
import com.bai.studio.data.DojoEvalResult
import com.bai.studio.data.DojoProgressState
import com.bai.studio.data.DojoTier
import com.bai.studio.data.TacticalTopic
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class DojoViewModel @Inject constructor(
    private val progressManager: BruceDojoProgressManager
) : ViewModel() {

    val allTiers: List<DojoTier> = BruceDojoCatalog.tiers
    val progress: StateFlow<DojoProgressState> = progressManager.progress

    private val _topicFilter = MutableStateFlow<TacticalTopic?>(null)
    val topicFilter: StateFlow<TacticalTopic?> = _topicFilter.asStateFlow()

    private val _selectedTier = MutableStateFlow(allTiers.first())
    val selectedTier: StateFlow<DojoTier> = _selectedTier.asStateFlow()

    private val _lastEval = MutableStateFlow<DojoEvalResult?>(null)
    val lastEval: StateFlow<DojoEvalResult?> = _lastEval.asStateFlow()

    fun setTopicFilter(topic: TacticalTopic?) {
        _topicFilter.value = topic
        if (topic != null) {
            val firstMatch = allTiers.firstOrNull { it.topic == topic }
            if (firstMatch != null) selectTier(firstMatch)
        }
    }

    fun selectTier(tier: DojoTier) {
        _selectedTier.value = tier
        _lastEval.value = null
    }

    fun submitAnswer(answer: String) {
        val tier = _selectedTier.value
        val result = BruceDojoCatalog.evaluate(tier, answer)
        _lastEval.value = result
        if (result.passed) {
            progressManager.markCompleted(tier.id)
        }
    }
}
