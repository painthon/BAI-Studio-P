package com.bai.studio.domain.model

import kotlinx.serialization.json.Json

/**
 * Shared kotlinx.serialization Json instances to avoid per-call instance allocation
 * and ensure consistent parsing/encoding behavior across the app.
 */
object BaiJson {
    val default: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    val pretty: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
        prettyPrint = true
    }
}
