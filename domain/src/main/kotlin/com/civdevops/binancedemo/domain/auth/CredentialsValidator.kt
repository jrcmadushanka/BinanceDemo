package com.civdevops.binancedemo.domain.auth

/**
 * Basic checks before we call the provider: email format and a password of at least 8 characters.
 */
object CredentialsValidator {
    const val MIN_PASSWORD_LENGTH = 8
    private const val MAX_EMAIL_LENGTH = 254

    /** Simple email check: something@domain.tld with at least two labels after the @. */
    private val EMAIL = Regex(
        "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@" +
            "[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?" +
            "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$",
    )

    /** Trimmed first, because that's what we actually send. */
    fun emailError(email: String): AuthError? {
        val trimmed = email.trim()
        val valid = trimmed.length <= MAX_EMAIL_LENGTH && EMAIL.matches(trimmed)
        return if (valid) null else AuthError.INVALID_EMAIL
    }

    /** Don't trim the password, spaces are valid characters. */
    fun passwordError(password: String): AuthError? =
        if (password.length >= MIN_PASSWORD_LENGTH) null else AuthError.WEAK_PASSWORD
}
