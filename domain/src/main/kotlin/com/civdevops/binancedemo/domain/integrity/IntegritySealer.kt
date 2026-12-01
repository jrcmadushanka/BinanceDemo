package com.civdevops.binancedemo.domain.integrity

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet

/**
 * A per-profile HMAC-SHA256 key (spec §9.4): Keystore alias `ledger_mac_<profileId>` on Android. The
 * key never leaves the provider.
 */
interface MacProvider {
    /**
     * Creates the profile's key if it does not exist. Called only when the ledger is empty (seed, reset),
     * so a lost key is replaced only by an explicit reset.
     */
    fun ensureKey(profileId: String)

    /** The MAC of [data] under the profile's key, or null if the key is missing or unusable. */
    fun mac(profileId: String, data: ByteArray): ByteArray?
}

/** Why a ledger failed its check (spec §9.4). Typed, never a string. */
enum class IntegrityFailure {
    /** The key is gone (app data cleared, Keystore wiped). Not treated as a fresh account. */
    KEY_MISSING,

    /** The wallet row does not match its seal, or the seal is absent. */
    WALLET_SEAL,

    /** A trade's MAC is wrong, or the `prevMac` links are broken (edited, deleted or reordered rows). */
    TRADE_CHAIN,

    /** Replaying the ledger from the initial credit does not give the stored balances. */
    REPLAY_MISMATCH,

    /** A stored row could not be read back (an amount this app could not have written). */
    UNREADABLE,
}

/**
 * Seals the ledger (spec §9.4). Pure: all key use goes through [MacProvider].
 *
 * - `trade.mac = HMAC(canonical(trade) ‖ prevMac)`
 * - `wallet.seal = HMAC(profileId ‖ usd ‖ btc ‖ version ‖ lastTradeMac)`
 *
 * Fields are length-prefixed, so no value can shift into the next one. Money is the fixed-scale plain
 * string the database stores.
 */
class IntegritySealer(private val macs: MacProvider) {

    fun ensureKey(profileId: String) = macs.ensureKey(profileId)

    /** The MAC for [trade] chained after [prevMac], or null if the key is missing. */
    fun tradeMac(trade: Trade, prevMac: String?): String? =
        macs.mac(trade.profileId, tradeBytes(trade, prevMac))?.toHex()

    /** The wallet seal over [wallet] and the newest trade's MAC, or null if the key is missing. */
    fun walletSeal(wallet: Wallet, lastTradeMac: String?): String? =
        macs.mac(wallet.profileId, walletBytes(wallet, lastTradeMac))?.toHex()

    /** Checks the wallet seal only: the cheap check before each trade. Null means it holds. */
    fun checkWallet(wallet: Wallet, seal: String?, lastTradeMac: String?): IntegrityFailure? {
        val expected = walletSeal(wallet, lastTradeMac) ?: return IntegrityFailure.KEY_MISSING
        return if (seal != null && constantTimeEquals(expected, seal)) null else IntegrityFailure.WALLET_SEAL
    }

    /**
     * The full check (spec §9.4 step 2): the MAC chain over [trades] (oldest first), then a replay from
     * [initialUsd] and 0 BTC that must end at [wallet], then the wallet seal. Null means it holds.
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

    /** Where a ledger walk is: the replayed balances and the chain head, or the first failure. */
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

    /** The balances after [trade], or null if its stored before/after values do not follow from [usd], [btc]. */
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

        /** Compares without an early exit, so timing does not reveal how much of a MAC matched. */
        fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var diff = 0
            for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
            return diff == 0
        }
    }
}
