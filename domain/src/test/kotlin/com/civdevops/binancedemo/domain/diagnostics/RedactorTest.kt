package com.civdevops.binancedemo.domain.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Test

class RedactorTest {

    @Test
    fun emails_areRemoved() {
        assertEquals("sign-in failed for [email]", Redactor.redact("sign-in failed for alice.b+x@example.co.uk"))
    }

    @Test
    fun amounts_areRemoved() {
        assertEquals("bought [n] BTC for $[n]", Redactor.redact("bought 0.01533500 BTC for $1000.00"))
        assertEquals("usd=[n] btc=[n]", Redactor.redact("usd=10,000.00 btc=0.5"))
        assertEquals("balance [n]", Redactor.redact("balance 10000"))
        assertEquals("price [n]", Redactor.redact("price 65.210,45"))
    }

    @Test
    fun shortNumbers_stayReadable() {
        assertEquals("HTTP 429 after 3 tries", Redactor.redact("HTTP 429 after 3 tries"))
    }

    @Test
    fun tokenLikeStrings_areRemoved() {
        assertEquals(
            "token [token] end",
            Redactor.redact("token eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxMjMifQ.c2lnbmF0dXJl end"),
        )
        assertEquals("uid [token]", Redactor.redact("uid Xy3kP9qLm2Rt7Vw1Zb4Nc8Dd"))
    }

    @Test
    fun ordinaryText_isUnchanged() {
        val text = "MarketStreamManager: socket closed, reconnecting"
        assertEquals(text, Redactor.redact(text))
    }
}
