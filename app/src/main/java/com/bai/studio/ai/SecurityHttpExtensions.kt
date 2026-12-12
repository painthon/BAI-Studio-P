package com.bai.studio.ai

import okhttp3.Interceptor

/**
 * SecurityHttpExtensions: Ensures sensitive API key headers are never leaked
 * into debug HTTP logs or diagnostic dumps.
 */
object SecurityHttpExtensions {

    private val SENSITIVE_HEADERS = setOf(
        "x-goog-api-key",
        "authorization",
        "x-api-key"
    )

    fun redactHeaders(headers: Map<String, String>): Map<String, String> {
        return headers.mapValues { (key, value) ->
            if (key.lowercase() in SENSITIVE_HEADERS) "<REDACTED>" else value
        }
    }

    fun redactUrl(url: String): String {
        return url.replace(Regex("([?&]key=)[^&]+"), "$1<REDACTED>")
    }

    val stripQueryKeyInterceptor = Interceptor { chain ->
        val original = chain.request()
        val url = original.url
        val sanitizedRequest = if (url.queryParameter("key") != null) {
            val cleanUrl = url.newBuilder().removeAllQueryParameters("key").build()
            original.newBuilder().url(cleanUrl).build()
        } else {
            original
        }
        chain.proceed(sanitizedRequest)
    }
}
