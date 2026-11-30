package com.civdevops.binancedemo.data.binance

import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.market.ratelimit.RequestKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BinanceEndpointsTest {

    @Test
    fun requests_matchTheAllowlist_withTheSymbolAlwaysSet() {
        assertEquals("/api/v3/ping", BinanceRequest.ping().target)
        assertEquals("/api/v3/time", BinanceRequest.time().target)
        assertEquals("/api/v3/exchangeInfo?symbol=BTCUSDT", BinanceRequest.exchangeInfo().target)
        assertEquals("/api/v3/ticker/24hr?symbol=BTCUSDT", BinanceRequest.ticker24h().target)
        assertEquals(
            "/api/v3/klines?symbol=BTCUSDT&interval=1m&limit=200",
            BinanceRequest.klines(CandleInterval.ONE_MINUTE, 200).target,
        )
        assertEquals(
            "/api/v3/klines?symbol=BTCUSDT&interval=1m&startTime=60000&limit=1000",
            BinanceRequest.klines(CandleInterval.ONE_MINUTE, 1000, startTime = 60_000).target,
        )
    }

    @Test
    fun kinds_followTheWeightPolicy() {
        assertEquals(RequestKind.ESSENTIAL, BinanceRequest.klines(CandleInterval.ONE_MINUTE, 2, 1).kind)
        assertEquals(RequestKind.NON_ESSENTIAL, BinanceRequest.ticker24h().kind)
        assertEquals(RequestKind.NON_ESSENTIAL, BinanceRequest.exchangeInfo().kind)
        assertEquals(RequestKind.PROBE, BinanceRequest.time(RequestKind.PROBE).kind)
        assertEquals(20, BinanceRequest.exchangeInfo().endpoint.weight)
    }

    @Test
    fun equality_isByTargetAndKind() {
        assertEquals(BinanceRequest.time(), BinanceRequest.time())
        assertEquals(BinanceRequest.time().hashCode(), BinanceRequest.time().hashCode())
        assertNotEquals(BinanceRequest.time(), BinanceRequest.time(RequestKind.PROBE))
        assertNotEquals(BinanceRequest.time(), BinanceRequest.ping())
        assertEquals("GET /api/v3/ping (ESSENTIAL)", BinanceRequest.ping().toString())
    }

    @Test(expected = IllegalArgumentException::class)
    fun klinesLimit_aboveTheBinanceMaximum_isRejected() {
        BinanceRequest.klines(CandleInterval.ONE_MINUTE, 1001)
    }

    @Test
    fun hosts_startOnMarketData_andFailOverOnce_thenStay() {
        val hosts = BinanceHosts()
        assertEquals(BinanceHosts.PRIMARY, hosts.current.value)

        assertTrue(hosts.failover(BinanceHosts.PRIMARY))
        assertEquals(BinanceHosts.SECONDARY, hosts.current.value)

        assertTrue("a stale report about the old host just retries", hosts.failover(BinanceHosts.PRIMARY))
        assertEquals(BinanceHosts.SECONDARY, hosts.current.value)

        assertFalse("no host left", hosts.failover(BinanceHosts.SECONDARY))
        assertEquals(BinanceHosts.SECONDARY, hosts.current.value)
    }
}
