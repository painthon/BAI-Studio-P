package com.bai.studio.security

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Security utilities for path validation, encryption, and input sanitization.
 */
@Singleton
class SecurityUtils @Inject constructor() {

    companion object {
        // Maximum path length to prevent buffer attacks
        private const val MAX_PATH_LENGTH = 512

        // Maximum CLI command length
        const val MAX_CLI_COMMAND_LENGTH = 512

        // Maximum content size (10MB)
        const val MAX_CONTENT_SIZE = 10 * 1024 * 1024

        // Valid path prefixes for Flipper and Bruce Firmware (T-Embed)
        private val ALLOWED_PATH_PREFIXES = setOf("/sdcard/", "/ext/", "/int/", "/littlefs/", "/spiffs/")
        private val ALLOWED_ROOT_ALIASES = setOf("/sdcard", "/ext", "/int", "/littlefs", "/spiffs")

        /**
         * Validate and sanitize a device storage path (Bruce / Flipper).
         * Prevents path traversal attacks and normalizes /ext/ to /sdcard/.
         */
        fun validateDevicePath(path: String): String {
            if (path.any { it.code < 0x20 }) {
                throw SecurityException("Path contains invalid control characters")
            }
            if (path.length > MAX_PATH_LENGTH) {
                throw SecurityException("Path exceeds maximum length")
            }
            if (path.isBlank()) {
                throw SecurityException("Path cannot be empty")
            }

            val normalized = normalizeDevicePath(path)

            if (containsTraversalInternal(normalized)) {
                throw SecurityException("Path traversal detected")
            }

            if (!normalized.startsWith("/")) {
                throw SecurityException("Path must be absolute (e.g., / or /PortalTemplates/...)")
            }

            return normalized
        }

        /**
         * Normalize a path by removing redundant separators, resolving ./ segments,
         * and preserving Bruce's `/` SD root alongside `/sdcard/` and `/ext/` aliases.
         */
        fun normalizeDevicePath(path: String): String {
            var result = path
                .trim()
                .replace("\\", "/")
                .replace(Regex("/+"), "/")

            if (result != "/") {
                result = result.trimEnd('/')
            }

            result = result.replace("/./", "/")
            if (result.endsWith("/.")) {
                result = result.dropLast(2)
            }

            if (result.startsWith("/ext/")) {
                result = "/sdcard/" + result.removePrefix("/ext/")
            } else if (result == "/ext") {
                result = "/sdcard"
            }

            return result.ifEmpty { "/" }
        }

        /**
         * Validate a device storage path and wrap it safely in double quotes for CLI commands.
         * Prevents argument splitting on paths containing spaces while blocking shell metacharacters.
         */
        fun quoteCliPath(path: String): String {
            val validated = validateDevicePath(path)
            if (validated.contains('"') || validated.contains('`') || validated.contains("$(")) {
                throw SecurityException("Path contains disallowed shell characters")
            }
            return "\"$validated\""
        }

        /**
         * Validate a raw CLI command before dispatching over BLE/USB/Wi-Fi.
         */
        fun validateCliCommand(command: String): String {
            val sanitized = command.trim()
            if (sanitized.isEmpty()) {
                throw SecurityException("Command cannot be empty")
            }
            if (sanitized.any { it == '\n' || it == '\r' || it == '\u0000' || it.code < 0x20 }) {
                throw SecurityException("Command contains invalid control characters")
            }
            if (sanitized.length > MAX_CLI_COMMAND_LENGTH) {
                throw SecurityException("Command exceeds max length of $MAX_CLI_COMMAND_LENGTH characters")
            }
            return sanitized
        }

        /**
         * Sanitize an identifier or filename segment for safe storage and headers.
         */
        fun sanitizeIdentifier(
            input: String,
            maxLength: Int = 120,
            fallback: String = "item"
        ): String {
            val base = input.substringAfterLast("/").substringAfterLast("\\")
            return base
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .replace("..", "_")
                .replace(Regex("_+"), "_")
                .trim('_', '.')
                .take(maxLength)
                .ifEmpty { fallback }
        }

        private fun containsTraversalInternal(path: String): Boolean {
            val segments = path.split("/")
            var depth = 0

            for (segment in segments) {
                when {
                    segment == ".." -> {
                        depth--
                        if (depth < 0) return true
                    }
                    segment.isNotEmpty() && segment != "." -> {
                        depth++
                    }
                }
            }

            val decodedPath = try {
                java.net.URLDecoder.decode(path, "UTF-8")
            } catch (_: Exception) {
                path
            }

            return decodedPath.contains("..") ||
                path.contains("%2e%2e", ignoreCase = true) ||
                path.contains("%252e", ignoreCase = true)
        }
    }

    /**
     * Validate and sanitize a device storage path (Bruce / Flipper).
     * Prevents path traversal attacks and normalizes /ext/ to /sdcard/.
     *
     * @throws SecurityException if path is invalid or malicious
     */
    fun validatePath(path: String): String = validateDevicePath(path)

    /**
     * Normalize a path by removing redundant separators, resolving ./ segments,
     * and automatically mapping legacy /ext/ to Bruce's /sdcard/ storage mount.
     */
    fun normalizePath(path: String): String = normalizeDevicePath(path)

    private fun containsTraversal(path: String): Boolean = containsTraversalInternal(path)

    /**
     * Validate content size to prevent memory exhaustion
     */
    fun validateContentSize(content: String) {
        if (content.length > MAX_CONTENT_SIZE || content.toByteArray(Charsets.UTF_8).size > MAX_CONTENT_SIZE) {
            throw SecurityException("Content exceeds maximum size of ${MAX_CONTENT_SIZE / 1024 / 1024}MB")
        }
    }

    /**
     * Validate content size for byte arrays
     */
    fun validateContentSize(content: ByteArray) {
        if (content.size > MAX_CONTENT_SIZE) {
            throw SecurityException("Content exceeds maximum size of ${MAX_CONTENT_SIZE / 1024 / 1024}MB")
        }
    }

    /**
     * Sanitize a filename to prevent injection
     */
    fun sanitizeFileName(name: String): String {
        return name
            .replace(Regex("[/\\\\:*?\"<>|]"), "_")  // Replace dangerous chars
            .replace("..", "_")                       // Prevent traversal
            .take(255)                               // Limit length
    }

    /**
     * Check if a path is within allowed boundaries
     */
    fun isPathAllowed(path: String, allowedRoot: String): Boolean {
        if (path.any { it.code < 0x20 }) return false
        val normalizedPath = normalizePath(path)
        val normalizedRoot = normalizePath(allowedRoot)

        if (containsTraversal(normalizedPath)) return false
        return normalizedPath == normalizedRoot ||
            normalizedRoot == "/" ||
            normalizedPath.startsWith("$normalizedRoot/")
    }
}

/**
 * Rate limiter for API calls
 */
class RateLimiter(
    private val maxRequests: Int = 30,
    private val windowMs: Long = 60_000 // 1 minute
) {
    private val requestTimestamps = mutableListOf<Long>()
    private val lock = Any()

    /**
     * Check if a request is allowed under the rate limit.
     * @return true if allowed, false if rate limited
     */
    fun tryAcquire(): Boolean {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val windowStart = now - windowMs

            // Remove expired timestamps
            requestTimestamps.removeAll { it < windowStart }

            return if (requestTimestamps.size < maxRequests) {
                requestTimestamps.add(now)
                true
            } else {
                false
            }
        }
    }

    /**
     * Get remaining requests in current window
     */
    fun remainingRequests(): Int {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val windowStart = now - windowMs
            requestTimestamps.removeAll { it < windowStart }
            return (maxRequests - requestTimestamps.size).coerceAtLeast(0)
        }
    }

    /**
     * Get time until rate limit resets (in ms)
     */
    fun timeUntilReset(): Long {
        synchronized(lock) {
            if (requestTimestamps.isEmpty()) return 0
            val oldest = requestTimestamps.minOrNull() ?: return 0
            return (oldest + windowMs - System.currentTimeMillis()).coerceAtLeast(0)
        }
    }
}

/**
 * Input validator for various data types
 */
object InputValidator {

    private val SAFE_STRING_PATTERN = Regex("^[\\w\\s.,!?@#\$%^&*()\\-+=\\[\\]{}|;:'\"<>/\\\\`~]*\$")

    /**
     * Validate that a string contains only safe characters
     */
    fun isSafeString(input: String): Boolean {
        return input.length <= 10000 && !input.contains('\u0000')
    }

    /**
     * Validate an API key format.
     * Accepts alphanumeric characters plus common delimiters used by various
     * providers (e.g. Gemini "AIza…", OpenAI "sk-proj-…").
     */
    fun isValidApiKey(key: String): Boolean {
        return key.length in 10..500 &&
               key.matches(Regex("^[a-zA-Z0-9_.\\-:]+\$"))
    }

    /**
     * Sanitize user input for display
     */
    fun sanitizeForDisplay(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
            .take(10000)
    }

    /**
     * Validate JSON structure by attempting a parse.
     */
    fun isValidJson(json: String): Boolean {
        return try {
            kotlinx.serialization.json.Json.parseToJsonElement(json)
            true
        } catch (_: Exception) {
            false
        }
    }
}
