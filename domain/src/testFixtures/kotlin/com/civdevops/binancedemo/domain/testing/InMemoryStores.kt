package com.civdevops.binancedemo.domain.testing

import com.civdevops.binancedemo.domain.integrity.IntegritySealer
import com.civdevops.binancedemo.domain.integrity.LedgerSnapshot
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshot
import com.civdevops.binancedemo.domain.trading.SealState
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.TradeStore
import com.civdevops.binancedemo.domain.trading.TradeTransaction
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A [TradeStore] with SQLite-like semantics: one writer at a time, and a block that throws leaves no
 * trace. [failInsertTrade] makes the next trade insert throw after the wallet write, to prove rollback.
 * [putWallet] and [reset] seal the wallet with [sealer], like the Room seed and reset; the 	amper
 * functions change rows without re-sealing, like a raw SQL edit.
 */
class InMemoryTradeStore(val sealer: IntegritySealer = testSealer()) : TradeStore {

    private data class State(
        val wallets: Map<String, Wallet> = emptyMap(),
        val seals: Map<String, String?> = emptyMap(),
        val trades: List<Trade> = emptyList(),
    )

    private val writer = Mutex()
    private val state = MutableStateFlow(State())

    var failInsertTrade: Boolean = false

    /** Number of transactions that committed. */
    var commits: Int = 0
        private set

    val wallets: Map<String, Wallet> get() = state.value.wallets
    val trades: List<Trade> get() = state.value.trades

    fun putWallet(wallet: Wallet) {
        val s = state.value
        val seal = sealer.walletSeal(wallet, lastMac(s, wallet.profileId))
        state.value =
            s.copy(wallets = s.wallets + (wallet.profileId to wallet), seals = s.seals + (wallet.profileId to seal))
    }

    /** Replaces the wallet row and keeps the old seal. */
    fun tamperWallet(wallet: Wallet) {
        state.value = state.value.copy(wallets = state.value.wallets + (wallet.profileId to wallet))
    }

    /** Rewrites the stored ledger (all profiles, by sequence) without touching MACs or seals. */
    fun tamperTrades(transform: (List<Trade>) -> List<Trade>) {
        state.value = state.value.copy(trades = transform(state.value.trades))
    }

    fun seal(profileId: String): String? = state.value.seals[profileId]

    /** The ledger as [com.civdevops.binancedemo.domain.integrity.LedgerReader] reads it. */
    fun ledger(profileId: String, initialUsd: Usd): LedgerSnapshot? {
        val s = state.value
        val wallet = s.wallets[profileId] ?: return null
        val trades = s.trades.filter { it.profileId == profileId }.sortedBy { it.sequence }
        return LedgerSnapshot(initialUsd, wallet, s.seals[profileId], trades)
    }

    private fun lastMac(s: State, profileId: String): String? =
        s.trades.filter { it.profileId == profileId }.maxByOrNull { it.sequence }?.mac

    fun observeWallet(profileId: String): Flow<Wallet?> = state.map { it.wallets[profileId] }

    /** The profile's trades, newest first, like the Room store. */
    fun observeTrades(profileId: String): Flow<List<Trade>> =
        state.map { s -> s.trades.filter { it.profileId == profileId }.sortedByDescending { it.sequence } }

    /** Clears the profile's trades and restores [usd], bumping the wallet version (a reset). */
    fun reset(profileId: String, usd: Usd): Boolean {
        val s = state.value
        val wallet = s.wallets[profileId] ?: return false
        val fresh = wallet.copy(usd = usd, btc = Btc.ZERO, version = wallet.version + 1)
        sealer.ensureKey(profileId)
        state.value = s.copy(
            wallets = s.wallets + (profileId to fresh),
            seals = s.seals + (profileId to sealer.walletSeal(fresh, null)),
            trades = s.trades.filterNot { it.profileId == profileId },
        )
        return true
    }

    override suspend fun <R> transaction(block: suspend TradeTransaction.() -> R): R = writer.withLock {
        val tx = Tx(state.value)
        val result = tx.block()
        state.value = tx.working
        commits++
        result
    }

    private inner class Tx(var working: State) : TradeTransaction {
        override suspend fun findTrade(clientOrderId: String): Trade? = working.trades.firstOrNull {
            it.id ==
                clientOrderId
        }

        override suspend fun wallet(profileId: String): Wallet? = working.wallets[profileId]

        override suspend fun sealState(profileId: String): SealState =
            SealState(working.seals[profileId], lastMac(working, profileId))

        override suspend fun updateWallet(wallet: Wallet, expectedVersion: Long, seal: String?): Boolean {
            val current = working.wallets[wallet.profileId]
            if (current == null || current.version != expectedVersion) return false
            working = working.copy(
                wallets = working.wallets + (wallet.profileId to wallet),
                seals = working.seals + (wallet.profileId to seal),
            )
            return true
        }

        override suspend fun insertTrade(trade: Trade): Long {
            check(!failInsertTrade) { "injected trade insert failure" }
            check(working.trades.none { it.id == trade.id }) { "duplicate trade id ${trade.id}" }
            val sequence = working.trades.size + 1L
            working = working.copy(trades = working.trades + trade.copy(sequence = sequence))
            return sequence
        }
    }
}

class InMemoryValuationRepository : ValuationRepository {
    private val snapshots = MutableStateFlow<Map<String, ValuationSnapshot>>(emptyMap())

    var failSave: Boolean = false

    val saved: Map<String, ValuationSnapshot> get() = snapshots.value

    override fun observe(profileId: String): Flow<ValuationSnapshot?> = snapshots.map { it[profileId] }

    override suspend fun save(snapshot: ValuationSnapshot) {
        check(!failSave) { "injected valuation save failure" }
        snapshots.value = snapshots.value + (snapshot.profileId to snapshot)
    }
}
