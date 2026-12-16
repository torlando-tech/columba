package network.columba.app.util

/**
 * Represents a captured crash report.
 */
data class CrashReport(
    val timestamp: Long,
    val exceptionClass: String,
    val message: String?,
    val stackTrace: String,
    val logsAtCrash: String?,
)
