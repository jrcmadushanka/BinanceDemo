package com.civdevops.binancedemo.data.binance.okhttp

import com.civdevops.binancedemo.data.binance.BinanceAllowlist
import com.civdevops.binancedemo.data.binance.BinanceRequest
import com.civdevops.binancedemo.data.binance.transport.TransportFailure
import com.civdevops.binancedemo.domain.market.CandleInterval
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Retrofit REST transport against a local server: targets, statuses, headers and failures. */
class RetrofitHttpTransportTest {

    private val server = FakeBinanceServer()
    private val clients = mutableListOf<OkHttpClient>()

    private fun client(allowlist: BinanceAllowlist = BinanceAllowlist(listOf(server.host))): OkHttpClient =
        BinanceOkHttp.hardened(BinanceOkHttp.baseBuilder(), allowlist, debug = false).build().also { clients += it }

    private val transport by lazy { RetrofitHttpTransport(client()) }

    @After
    fun tearDown() {
        server.close()
        clients.forEach {
            it.dispatcher.executorService.shutdownNow()
            it.connectionPool.evictAll()
        }
    }

    private fun recordedTargets(): List<String> = server.requests.map { request ->
        request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
    }

    @Test
    fun everyAllowlistedRequest_reachesTheServerAsExactlyItsTarget() = runBlocking {
        val requests = listOf(
            BinanceRequest.ping(),
            BinanceRequest.time(),
            BinanceRequest.exchangeInfo(),
            BinanceRequest.klines(CandleInterval.ONE_MINUTE, limit = 200),
            BinanceRequest.klines(CandleInterval.FIFTEEN_MINUTES, limit = 96, startTime = 1_764_000_000_000),
            BinanceRequest.ticker24h(),
        )
        requests.map { it.endpoint.path }.distinct().forEach { server.respond(it) }

        requests.forEach { assertEquals(200, transport.execute(server.host.rest, it).code) }

        assertEquals(requests.map { it.target }, recordedTargets())
        assertTrue(server.requests.all { it.method == "GET" })
    }

    @Test
    fun aSuccessfulBody_isReturnedAsTheRawText_forTheParsers() = runBlocking {
        val klines = """[[1764000000000,"65210.45","65300.00","65100.10","65250.99","12.5",1764000059999]]"""
        server.respond("/api/v3/klines", body = klines)

        val response = transport.execute(server.host.rest, BinanceRequest.klines(CandleInterval.ONE_MINUTE, 1))

        assertEquals(klines, response.body)
    }

    @Test
    fun aRateLimitResponse_keepsItsStatus_headers_andBody() = runBlocking {
        server.respond(
            "/api/v3/time",
            code = 429,
            body = """{"code":-1003,"msg":"Too many requests"}""",
            headers = mapOf("Retry-After" to "120", "X-MBX-USED-WEIGHT-1M" to "6100"),
        )

        val response = transport.execute(server.host.rest, BinanceRequest.time())

        assertEquals(429, response.code)
        assertEquals("120", response.header("retry-after"))
        assertEquals("6100", response.header("X-MBX-USED-WEIGHT-1M"))
        assertEquals("""{"code":-1003,"msg":"Too many requests"}""", response.body)
    }

    @Test
    fun aBaseUrlWithATrailingSlash_sendsTheSamePath() = runBlocking {
        server.respond("/api/v3/time", body = """{"serverTime":1}""")

        transport.execute(server.host.rest + "/", BinanceRequest.time())

        assertEquals(listOf("/api/v3/time"), recordedTargets())
    }

    @Test
    fun aRefusedConnection_isUnreachable_theOnlyFailureThatMaySwitchHosts() = runBlocking {
        val closedHost = server.host
        server.close()

        val failure = runCatching { transport.execute(closedHost.rest, BinanceRequest.time()) }.exceptionOrNull()

        assertTrue("was $failure", failure is TransportFailure.Unreachable)
    }

    @Test
    fun aHostOutsideTheAllowlist_failsAsASecurityError_beforeAnyRequestIsSent() = runBlocking {
        server.respond("/api/v3/time")
        val blocked = RetrofitHttpTransport(client(BinanceAllowlist()))

        val failure = runCatching { blocked.execute(server.host.rest, BinanceRequest.time()) }.exceptionOrNull()

        assertTrue("was $failure", failure is TransportFailure.Tls)
        assertTrue(server.requests.isEmpty())
    }
}
