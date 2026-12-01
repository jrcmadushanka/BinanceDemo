package com.civdevops.binancedemo.data.db

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet
import org.junit.Assert.assertEquals
import org.junit.Test

/** Money is stored as canonical fixed-scale text (spec §8.2) and parsed back strictly. */
class MappersTest {

    @Test
    fun wallet_isStoredAtFixedScale() {
        val row = Wallet("a", Usd.parse("9000"), Btc.parse("0.5"), 3).toEntity(seal = "s1", updatedAt = 7L)

        assertEquals(WalletEntity("a", "9000.00", "0.50000000", 3, seal = "s1", updatedAt = 7L), row)
        assertEquals(Wallet("a", Usd.parse("9000.00"), Btc.parse("0.5"), 3), row.toDomain())
    }

    @Test
    fun profile_roundTrips() {
        val profile = Profile("a", ProfileType.GOOGLE, "Ann", Usd.parse("1000.00"), createdAt = 5L)

        assertEquals(ProfileEntity("a", "GOOGLE", "Ann", "1000.00", 5L), profile.toEntity())
        assertEquals(profile, profile.toEntity().toDomain())
    }

    @Test
    fun trade_roundTrips_andLeavesTheSequenceToTheDatabase() {
        val trade = Trade(
            sequence = 9,
            id = "o-1",
            profileId = "a",
            side = Side.SELL,
            price = Price.parse("65210.45"),
            qty = Btc.parse("0.2"),
            notional = Usd.parse("13042.09"),
            usdBefore = Usd.parse("0"),
            usdAfter = Usd.parse("13042.09"),
            btcBefore = Btc.parse("0.5"),
            btcAfter = Btc.parse("0.3"),
            walletVersion = 8,
            aggTradeId = 42,
            quoteTime = 1L,
            executedAt = 2L,
            clockSynced = true,
        )

        val row = trade.toEntity()

        assertEquals(0L, row.sequence)
        assertEquals("0.20000000", row.qty)
        assertEquals("0.00", row.usdBefore)
        assertEquals("SELL", row.side)
        assertEquals(trade, row.copy(sequence = 9).toDomain())
    }

    @Test(expected = ArithmeticException::class)
    fun aStoredAmountWithTooManyDecimals_isRejected_notRounded() {
        WalletEntity("a", "1.005", "0", 0, null, 0).toDomain()
    }
}
