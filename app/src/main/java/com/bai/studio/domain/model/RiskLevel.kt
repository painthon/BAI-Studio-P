package com.bai.studio.domain.model

/**
 * Risk classification for Flipper operations.
 * Android computes the real risk level, ignoring the AI's assessment.
 */
enum class RiskLevel {
    /**
     * Safe operations that execute automatically.
     * Examples: list, read
     */
    LOW,

    /**
     * Modifications within project scope.
     * Shows diff before applying.
     * Examples: write inside project scope
     */
    MEDIUM,

    /**
     * Dangerous operations requiring explicit confirmation.
     * Examples: delete, move, overwrite, mass operations
     */
    HIGH,

    /**
     * Protected paths that require settings unlock.
     * Examples: system files, firmware areas
     */
    BLOCKED
}

/**
 * Risk assessment result with detailed information
 */
data class RiskAssessment(
    val level: RiskLevel,
    val reason: String,
    val affectedPaths: List<String>,
    val requiresDiff: Boolean,
    val requiresConfirmation: Boolean,
    val blockedReason: String? = null
)

/**
 * Protected path patterns that require elevated permissions
 */
object ProtectedPaths {
    val SYSTEM_PATHS = listOf(
        "/int",
        "/int/",
        "/int/.region",
        "/int/manifest.txt",
        "/ext/.region",
        "/sdcard/.region"
    )

    val FIRMWARE_PATHS = listOf(
        "/int/update",
        "/int/update/",
        "/ext/update",
        "/ext/update/",
        "/sdcard/update",
        "/sdcard/update/"
    )

    val SENSITIVE_EXTENSIONS = listOf(
        ".key",
        ".priv",
        ".secret"
    )

    /**
     * Canonicalize a path for security checks: resolves backslashes, duplicate slashes,
     * and `.` / `..` segments, and lowercases for case-insensitive matching.
     */
    fun canonicalize(path: String): String {
        val cleaned = path.trim()
            .replace('\\', '/')
            .replace(Regex("/+"), "/")
        val parts = ArrayDeque<String>()
        for (segment in cleaned.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> continue
                segment == ".." -> if (parts.isNotEmpty()) parts.removeLast() else return "/.."
                else -> parts.addLast(segment)
            }
        }
        return "/" + parts.joinToString("/").lowercase()
    }

    fun isProtected(path: String): Boolean {
        val norm = canonicalize(path)
        if (norm == "/..") return true
        return isSystemPath(norm) ||
               isFirmwarePath(norm) ||
               SENSITIVE_EXTENSIONS.any { norm.endsWith(it) }
    }

    fun isSystemPath(path: String): Boolean {
        val norm = canonicalize(path)
        return SYSTEM_PATHS.any { prefix ->
            val p = prefix.trimEnd('/')
            norm == p || norm.startsWith("$p/")
        }
    }

    fun isFirmwarePath(path: String): Boolean {
        val norm = canonicalize(path)
        return FIRMWARE_PATHS.any { prefix ->
            val p = prefix.trimEnd('/')
            norm == p || norm.startsWith("$p/")
        }
    }
}
