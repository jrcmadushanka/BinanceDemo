package com.civdevops.binancedemo.data.crash

import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RedactedExceptionTest {

    @Test
    fun theMessageIsRedacted_theTypeAndStackAreKept() {
        val original = IllegalStateException("wallet usd=9000.00 for alice@example.com")

        val redacted = RedactedException(original)

        assertEquals("java.lang.IllegalStateException: wallet usd=[n] for [email]", redacted.message)
        assertArrayEquals(original.stackTrace, redacted.stackTrace)
        assertNull(redacted.cause)
    }

    @Test
    fun theCauseChain_isRedactedToo() {
        val original = RuntimeException("order failed", IOException("price 65210.45"))

        val cause = RedactedException(original).cause

        assertEquals("java.io.IOException: price [n]", cause?.message)
        assertFalse(cause?.message.orEmpty().contains("65210"))
    }

    @Test
    fun aMissingMessage_isEmpty() {
        assertEquals("java.lang.NullPointerException: ", RedactedException(NullPointerException()).message)
    }
}
