package com.civdevops.binancedemo.domain.diagnostics

/**
 * Crash and error reporting. Uses Crashlytics when Firebase is in the build, otherwise Logcat.
 * Every message goes through [Redactor] first.
 */
interface CrashReporter {
    fun log(message: String)

    fun recordNonFatal(error: Throwable)
}

/**
 * Strips personal and money data out of log text: emails, things that look like tokens, and amounts
 * (numbers with a decimal point or grouping, or 4+ digits). Short numbers like HTTP codes are left
 * alone so logs are still useful.
 */
object Redactor {
    const val EMAIL = "[email]"
    const val TOKEN = "[token]"
    const val NUMBER = "[n]"

    private val EMAILS = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    /**
     * 20+ token characters with at least one letter and one digit. Class names don't have digits so
     * they survive.
     */
    private val TOKENS = Regex("(?=[A-Za-z0-9_.-]*\\d)(?=[A-Za-z0-9_.-]*[A-Za-z])[A-Za-z0-9_-][A-Za-z0-9_.-]{19,}")

    /** Things like 65,210.45 or 65.210,45 or 0.5, and any plain number with 4+ digits. */
    private val AMOUNTS = Regex("\\d+(?:[.,]\\d+)+|\\d{4,}")

    fun redact(text: String): String = text
        .replace(EMAILS, EMAIL)
        .replace(TOKENS, TOKEN)
        .replace(AMOUNTS, NUMBER)
}
