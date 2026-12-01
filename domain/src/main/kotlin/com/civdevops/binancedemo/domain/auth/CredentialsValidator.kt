package com.civdevops.binancedemo.domain.auth

/** Client-side checks before any call to the provider (spec §6.2): email format, password ≥ 8. */
object CredentialsValidator {
    const val MIN_PASSWORD_LENGTH = 8
    private const val MAX_EMAIL_LENGTH = 254

    /** Local part, then a domain of dot-separated labels (letters, digits, inner hyphens), ≥ 2 labels. */
    private val EMAIL = Regex(
        "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@" +
            "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?" +
            "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$",
    )

    /** [email] is checked trimmed, as it will be sent. */
    fun emailError(email: String): AuthError? {
        val trimmed = email.trim()
        val valid = trimmed.length <= MAX_EMAIL_LENGTH && EMAIL.matches(trimmed)
        return if (valid) null else AuthError.INVALID_EMAIL
    }

    /** The password is never trimmed: every character is part of it. */
    fun passwordError(password: String): AuthError? =
        if (password.length >= MIN_PASSWORD_LENGTH) null else AuthError.WEAK_PASSWORD
}
