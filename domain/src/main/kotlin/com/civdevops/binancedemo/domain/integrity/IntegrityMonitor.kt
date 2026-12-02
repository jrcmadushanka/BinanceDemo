package com.civdevops.binancedemo.domain.integrity

import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Everything the full check needs for one profile. [trades] are oldest first. */
data class LedgerSnapshot(val initialUsd: Usd, val wallet: Wallet, val seal: String?, val trades: List<Trade>)

/** Loads a profile's ledger. Returns null if the profile or wallet is missing. */
fun interface LedgerReader {
    suspend fun load(profileId: String): LedgerSnapshot?
}

sealed interface IntegrityStatus {
    /** Not checked yet. Trading still works because the order path checks the seal anyway. */
    data object Unchecked : IntegrityStatus

    data object Ok : IntegrityStatus

    /** No trading until the user resets the portfolio. We never try to fix the data quietly. */
    data class Locked(val failure: IntegrityFailure) : IntegrityStatus
}

/**
 * Keeps track of whether each profile's ledger can be trusted. [verify] does the full chain +
 * replay check (in the background after sign in, and after a reset). The order path calls [lock] if
 * the wallet seal doesn't match. [isLocked] is what ends up in `TradingRules.integrityOk`.
 */
class IntegrityMonitor(private val reader: LedgerReader, private val sealer: IntegritySealer) {

    private val statuses = MutableStateFlow<Map<String, IntegrityStatus>>(emptyMap())

    fun status(profileId: String): Flow<IntegrityStatus> =
        statuses.map { it[profileId] ?: IntegrityStatus.Unchecked }.distinctUntilChanged()

    fun isLocked(profileId: String): Boolean = statuses.value[profileId] is IntegrityStatus.Locked

    fun lock(profileId: String, failure: IntegrityFailure) = set(profileId, IntegrityStatus.Locked(failure))

    /**
     * Checks the whole ledger and saves the result. If a row can't be read we treat it as tampered.
     */
    suspend fun verify(profileId: String): IntegrityStatus {
        val status = try {
            val snapshot = reader.load(profileId) ?: return IntegrityStatus.Unchecked
            val failure = sealer.checkLedger(snapshot.initialUsd, snapshot.wallet, snapshot.seal, snapshot.trades)
            if (failure == null) IntegrityStatus.Ok else IntegrityStatus.Locked(failure)
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // The mappers throw on values we would never write ourselves (wrong scale, negative).
            IntegrityStatus.Locked(IntegrityFailure.UNREADABLE)
        }
        set(profileId, status)
        return status
    }

    private fun set(profileId: String, status: IntegrityStatus) = statuses.update { it + (profileId to status) }
}
