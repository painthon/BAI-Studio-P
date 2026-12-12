package com.bai.studio.ai

import kotlinx.serialization.Serializable

/**
 * Genuine API usage and endpoint reachability telemetry reported directly by the
 * configured Local Model or OpenAI-compatible API server.
 */
@Serializable
data class ApiBillingUsage(
    val totalPromptTokens: Long = 0L,
    val totalCompletionTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val totalRequests: Int = 0,
    val lastRequestTokens: Int = 0,
    val lastProvider: String = "",
    val isEndpointReachable: Boolean = false,
    val availableModelCount: Int = 0,
    val lastSyncedTimestamp: Long = 0L
)
