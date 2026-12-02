package com.civdevops.binancedemo.data.binance.okhttp

import com.civdevops.binancedemo.data.binance.BinanceAllowlist
import com.civdevops.binancedemo.data.binance.BinanceHosts
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Allowlist is checked before anything is sent, and redirects aren't followed. */
class NetworkHardeningTest {

    private val server = FakeBinanceServer()
    private val client: OkHttpClient =
        BinanceOkHttp.hardened(BinanceOkHttp.baseBuilder(), BinanceAllowlist(listOf(server.host)), debug = true).build()

    @After
    fun tearDown() {
        server.close()
        client.dispatcher.executorService.shutdownNow()
        client.connectionPool.evictAll()
    }

    private fun get(path: String): Response =
        client.newCall(Request.Builder().url(server.host.rest + path).build()).execute()

    @Test
    fun theProductionAllowlist_coversTheBinanceHostsAndPathsOnly() {
        val allowlist = BinanceAllowlist()

        assertTrue(allowlist.allows("https", "data-api.binance.vision", 443, "/api/v3/klines"))
        assertTrue(allowlist.allows("https", "api.binance.com", 443, "/api/v3/time"))
        assertTrue("wss handshake", allowlist.allows("https", "data-stream.binance.vision", 443, "/stream"))
        assertTrue("wss on 9443", allowlist.allows("https", "stream.binance.com", 9443, "/stream"))

        assertFalse("not an allowlisted path", allowlist.allows("https", "api.binance.com", 443, "/api/v3/order"))
        assertFalse("account data", allowlist.allows("https", "api.binance.com", 443, "/api/v3/account"))
        assertFalse("cleartext", allowlist.allows("http", "api.binance.com", 80, "/api/v3/time"))
        assertFalse("other host", allowlist.allows("https", "evil.example.com", 443, "/api/v3/time"))
        assertFalse("wrong port", allowlist.allows("https", "stream.binance.com", 443, "/stream"))
        assertEquals(2, BinanceHosts.DEFAULT.size)
    }

    @Test
    fun anAllowlistedRequest_goesThrough() {
        server.respond("/api/v3/time", body = """{"serverTime":1}""")

        get("/api/v3/time").use { assertEquals(200, it.code) }
        assertEquals(1, server.count("/api/v3/time"))
    }

    @Test
    fun aRequestOutsideTheAllowlist_isRejected_beforeReachingTheServer() {
        server.respond("/api/v3/order")

        val failure = runCatching { get("/api/v3/order").close() }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun aRedirect_isNotFollowed() {
        server.respond("/api/v3/time", code = 302, headers = mapOf("Location" to "/api/v3/ping"))
        server.respond("/api/v3/ping")

        get("/api/v3/time").use { assertEquals(302, it.code) }

        assertEquals(0, server.count("/api/v3/ping"))
    }

    @Test
    fun theStreamHandshake_isAllowed_andOtherSocketPathsAreNot() {
        val opened = java.util.concurrent.CountDownLatch(1)
        val failed = java.util.concurrent.CountDownLatch(1)
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = opened.countDown()

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = failed.countDown()
        }

        client.newWebSocket(Request.Builder().url(server.host.ws + "/stream").build(), listener)
        assertTrue(opened.await(5, java.util.concurrent.TimeUnit.SECONDS))
        server.nextSocket()

        client.newWebSocket(Request.Builder().url(server.host.ws + "/ws/other").build(), listener)
        assertTrue(failed.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, server.count("/ws/other"))
    }
}
