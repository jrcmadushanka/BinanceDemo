package com.civdevops.binancedemo.domain.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CredentialsValidatorTest {

    @Test
    fun validEmails_pass() {
        listOf(
            "a@b.co",
            "first.last+tag@example.com",
            "  padded@example.org  ",
            "x_y-z@sub.domain.io",
        ).forEach { assertNull(it, CredentialsValidator.emailError(it)) }
    }

    @Test
    fun malformedEmails_areInvalid() {
        listOf(
            "",
            "   ",
            "plain",
            "a@b",
            "@example.com",
            "a@.com",
            "a@example.",
            "a@@example.com",
            "a b@example.com",
            "a@exa mple.com",
            "a@-example.com",
            "a".repeat(250) + "@b.co",
        ).forEach { assertEquals(it, AuthError.INVALID_EMAIL, CredentialsValidator.emailError(it)) }
    }

    @Test
    fun passwords_needAtLeastEightCharacters() {
        assertEquals(AuthError.WEAK_PASSWORD, CredentialsValidator.passwordError(""))
        assertEquals(AuthError.WEAK_PASSWORD, CredentialsValidator.passwordError("1234567"))
        assertNull(CredentialsValidator.passwordError("12345678"))
        assertNull("spaces count: they are part of the password", CredentialsValidator.passwordError("        "))
    }
}
