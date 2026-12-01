package com.civdevops.binancedemo.domain.diagnostics

/**
 * Crash and diagnostic reporting (spec §1.2 P14): Crashlytics when the build has Firebase, Logcat
 * otherwise. Implementations redact every message with [Redactor] before it leaves the process.
 */
interface CrashReporter {
    fun log(message: String)

    fun recordNonFatal(error: Throwable)
}

/**
 * Removes personal and financial data from diagnostic text (spec §9.1): email addresses, token-like
 * strings, and amounts (any number with a decimal point or grouping, or with 4+ digits). Short
 * numbers such as HTTP status codes stay readable.
 */
object Redactor {
    const val EMAIL = "[email]"
    const val TOKEN = "[token]"
    const val NUMBER = "[n]"

    private val EMAILS = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    /** 20+ characters of a token alphabet, with at least one letter and one digit (class names have no digits). */
    private val TOKENS = Regex("(?=[A-Za-z0-9_.-]*\\d)(?=[A-Za-z0-9_.-]*[A-Za-z])[A-Za-z0-9_-][A-Za-z0-9_.-]{19,}")

    /** Grouped or decimal numbers (65,210.45 / 65.210,45 / 0.5), or plain numbers of 4+ digits. */
    private val AMOUNTS = Regex("\\d+(?:[.,]\\d+)+|\\d{4,}")

    fun redact(text: String): String = text
        .replace(EMAILS, EMAIL)
        .replace(TOKENS, TOKEN)
        .replace(AMOUNTS, NUMBER)
}
