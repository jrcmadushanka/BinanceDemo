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

/** Everything the full check reads for one profile. [trades] are oldest first. */
data class LedgerSnapshot(val initialUsd: Usd, val wallet: Wallet, val seal: String?, val trades: List<Trade>)

/** Reads a profile's ledger for [IntegrityMonitor]. Null if the profile or its wallet does not exist. */
fun interface LedgerReader {
    suspend fun load(profileId: String): LedgerSnapshot?
}

sealed interface IntegrityStatus {
    /** Not checked yet in this process. Trading is allowed; the order path still checks the seal. */
    data object Unchecked : IntegrityStatus

    data object Ok : IntegrityStatus

    /** Trading is refused until the user resets the portfolio (spec §9.4). Never repaired silently. */
    data class Locked(val failure: IntegrityFailure) : IntegrityStatus
}

/**
 * The per-profile integrity state (spec §9.4). [verify] runs the full chain and replay check (in the
 * background at sign-in, and after a reset); the order path calls [lock] when the wallet seal fails.
 * [isLocked] feeds `TradingRules.integrityOk`.
 */
class IntegrityMonitor(private val reader: LedgerReader, private val sealer: IntegritySealer) {

    private val statuses = MutableStateFlow<Map<String, IntegrityStatus>>(emptyMap())

    fun status(profileId: String): Flow<IntegrityStatus> =
        statuses.map { it[profileId] ?: IntegrityStatus.Unchecked }.distinctUntilChanged()

    fun isLocked(profileId: String): Boolean = statuses.value[profileId] is IntegrityStatus.Locked

    fun lock(profileId: String, failure: IntegrityFailure) = set(profileId, IntegrityStatus.Locked(failure))

    /** Checks the whole ledger and records the result. A row that cannot be read counts as tampered. */
    suspend fun verify(profileId: String): IntegrityStatus {
        val status = try {
            val snapshot = reader.load(profileId) ?: return IntegrityStatus.Unchecked
            val failure = sealer.checkLedger(snapshot.initialUsd, snapshot.wallet, snapshot.seal, snapshot.trades)
            if (failure == null) IntegrityStatus.Ok else IntegrityStatus.Locked(failure)
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // The mappers reject amounts this app could not have written (wrong scale, negative).
            IntegrityStatus.Locked(IntegrityFailure.UNREADABLE)
        }
        set(profileId, status)
        return status
    }

    private fun set(profileId: String, status: IntegrityStatus) = statuses.update { it + (profileId to status) }
}
