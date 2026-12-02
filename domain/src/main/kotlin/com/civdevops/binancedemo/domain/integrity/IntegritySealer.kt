package com.civdevops.binancedemo.domain.integrity

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet

/**
 * Gives us an HMAC-SHA256 key per profile. On Android it's a Keystore key called
 * `ledger_mac_<profileId>` and the key itself never leaves the Keystore.
 */
interface MacProvider {
    /**
     * Makes the key if it doesn't exist yet. We only call this when the ledger is empty (new
     * profile or reset), so a lost key can only come back through a reset.
     */
    fun ensureKey(profileId: String)

    /** MAC of [data], or null if the key is missing or broken. */
    fun mac(profileId: String, data: ByteArray): ByteArray?
}

/** Reasons the ledger check can fail. */
enum class IntegrityFailure {
    /** Key is gone (app data cleared or Keystore wiped). We don't treat this as a new account. */
    KEY_MISSING,

    /** Wallet row doesn't match its seal, or there's no seal at all. */
    WALLET_SEAL,

    /**
     * A trade MAC is wrong or the `prevMac` chain is broken (rows edited, deleted or moved around).
     */
    TRADE_CHAIN,

    /** Replaying all trades from the starting credit doesn't give the stored balances. */
    REPLAY_MISMATCH,

    /** A row couldn't be read back, e.g. an amount this app would never write. */
    UNREADABLE,
}

/**
 * Signs the ledger so we can tell if someone edited the database. All key work goes through
 * [MacProvider].
 *
 * - `trade.mac = HMAC(canonical(trade) ‖ prevMac)`
 * - `wallet.seal = HMAC(profileId ‖ usd ‖ btc ‖ version ‖ lastTradeMac)`
 *
 * Every field is length-prefixed so one value can't leak into the next. Money uses the same plain
 * string that's stored in the database.
 */
class IntegritySealer(private val macs: MacProvider) {

    fun ensureKey(profileId: String) = macs.ensureKey(profileId)

    /** MAC for [trade] chained after [prevMac]. Null if the key is missing. */
    fun tradeMac(trade: Trade, prevMac: String?): String? =
        macs.mac(trade.profileId, tradeBytes(trade, prevMac))?.toHex()

    /** Seal for [wallet] plus the latest trade MAC. Null if the key is missing. */
    fun walletSeal(wallet: Wallet, lastTradeMac: String?): String? =
        macs.mac(wallet.profileId, walletBytes(wallet, lastTradeMac))?.toHex()

    /**
     * Quick check that only looks at the wallet seal, we run it before every trade. Null means all
     * good.
     */
    fun checkWallet(wallet: Wallet, seal: String?, lastTradeMac: String?): IntegrityFailure? {
        val expected = walletSeal(wallet, lastTradeMac) ?: return IntegrityFailure.KEY_MISSING
        return if (seal != null && constantTimeEquals(expected, seal)) null else IntegrityFailure.WALLET_SEAL
    }

    /**
     * Full check: walk the MAC chain over [trades] (oldest first), replay them from [initialUsd]
     * and 0 BTC and make sure we end up at [wallet], then check the wallet seal. Null means all
     * good.
     */
    fun checkLedger(initialUsd: Usd, wallet: Wallet, seal: String?, trades: List<Trade>): IntegrityFailure? {
        val start: ChainWalk = ChainWalk.At(initialUsd, Btc.ZERO, lastMac = null)
        return when (
            val end = trades.fold(start) { walk, trade ->
                if (walk is ChainWalk.At) step(trade, walk) else walk
            }
        ) {
            is ChainWalk.Failed -> end.failure

            is ChainWalk.At ->
                if (wallet.usd != end.usd || wallet.btc != end.btc) {
                    IntegrityFailure.REPLAY_MISMATCH
                } else {
                    checkWallet(wallet, seal, end.lastMac)
                }
        }
    }

    /**
     * State while walking the ledger: balances so far and the chain head, or the first failure we
     * hit.
     */
    private sealed interface ChainWalk {
        data class At(val usd: Usd, val btc: Btc, val lastMac: String?) : ChainWalk

        data class Failed(val failure: IntegrityFailure) : ChainWalk
    }

    private fun step(trade: Trade, at: ChainWalk.At): ChainWalk {
        val expected = tradeMac(trade, at.lastMac)
        val mac = trade.mac
        val after = replay(trade, at.usd, at.btc)
        return when {
            expected == null -> ChainWalk.Failed(IntegrityFailure.KEY_MISSING)

            trade.prevMac != at.lastMac || mac == null || !constantTimeEquals(expected, mac) ->
                ChainWalk.Failed(IntegrityFailure.TRADE_CHAIN)

            after == null -> ChainWalk.Failed(IntegrityFailure.REPLAY_MISMATCH)

            else -> ChainWalk.At(after.first, after.second, mac)
        }
    }

    /**
     * Balances after [trade], or null if its stored before/after values don't follow from [usd] and
     * [btc].
     */
    private fun replay(trade: Trade, usd: Usd, btc: Btc): Pair<Usd, Btc>? {
        if (trade.usdBefore != usd || trade.btcBefore != btc) return null
        val (usdAfter, btcAfter) = when (trade.side) {
            Side.BUY -> (usd - trade.notional) to (btc + trade.qty)
            Side.SELL -> (usd + trade.notional) to (btc - trade.qty)
        }
        val consistent = usdAfter == trade.usdAfter && btcAfter == trade.btcAfter
        return if (consistent && !usdAfter.isNegative && !btcAfter.isNegative) usdAfter to btcAfter else null
    }

    private fun tradeBytes(trade: Trade, prevMac: String?): ByteArray = canonical(
        "trade/v1",
        trade.id,
        trade.profileId,
        trade.side.name,
        trade.price.toPlain(),
        trade.qty.toPlain(),
        trade.notional.toPlain(),
        trade.usdBefore.toPlain(),
        trade.usdAfter.toPlain(),
        trade.btcBefore.toPlain(),
        trade.btcAfter.toPlain(),
        trade.walletVersion.toString(),
        trade.aggTradeId.toString(),
        trade.quoteTime.toString(),
        trade.executedAt.toString(),
        trade.clockSynced.toString(),
        prevMac.orEmpty(),
    )

    private fun walletBytes(wallet: Wallet, lastTradeMac: String?): ByteArray = canonical(
        "wallet/v1",
        wallet.profileId,
        wallet.usd.toPlain(),
        wallet.btc.toPlain(),
        wallet.version.toString(),
        lastTradeMac.orEmpty(),
    )

    private fun canonical(vararg fields: String): ByteArray =
        fields.joinToString(separator = "") { "${it.length}:$it;" }.encodeToByteArray()

    private companion object {
        private const val HEX = "0123456789abcdef"
        private const val NIBBLE = 4
        private const val LOW_NIBBLE = 0x0F

        fun ByteArray.toHex(): String = buildString(size * 2) {
            for (b in this@toHex) {
                val v = b.toInt()
                append(HEX[(v shr NIBBLE) and LOW_NIBBLE])
                append(HEX[v and LOW_NIBBLE])
            }
        }

        /** No early return, so the timing doesn't leak how much of the MAC matched. */
        fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var diff = 0
            for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
            return diff == 0
        }
    }
}
