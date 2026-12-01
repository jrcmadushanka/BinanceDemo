package com.civdevops.binancedemo.domain.trading

import com.civdevops.binancedemo.domain.integrity.IntegrityFailure
import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.integrity.IntegritySealer
import com.civdevops.binancedemo.domain.portfolio.Valuation
import com.civdevops.binancedemo.domain.portfolio.ValuationRepository
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshot
import com.civdevops.binancedemo.domain.time.ElapsedClock
import com.civdevops.binancedemo.domain.time.ServerClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The order path (spec §8.3). Orders are serialised by a [Mutex]; each one runs in a single store
 * transaction in the spec §3 #5 order: `clientOrderId` lookup → wallet → engine (gates and balance) →
 * versioned wallet write → trade insert. A repeated `clientOrderId` returns the original fill before
 * any gate is checked, so a retry never trades twice and never fails because the quote has aged.
 *
 * Any storage failure rolls the transaction back and becomes [OrderError.Persistence]. The valuation
 * snapshot is written after the commit; if that write fails, the order still stands.
 *
 * Integrity (spec §9.4): a profile the [integrity] monitor has locked cannot trade; inside the
 * transaction the wallet seal is checked before the engine runs, and a failure locks the profile.
 * A fill chains the trade MAC onto the previous one and re-seals the wallet in the same transaction.
 */
@Suppress("LongParameterList")
class PlaceMarketOrderUseCase(
    private val store: TradeStore,
    private val valuations: ValuationRepository,
    private val rules: TradingRulesProvider,
    private val serverClock: ServerClock,
    private val elapsedClock: ElapsedClock,
    private val sealer: IntegritySealer,
    private val integrity: IntegrityMonitor,
) : PlaceMarketOrder {

    private val mutex = Mutex()

    override suspend fun invoke(command: PlaceOrderCommand): OrderResult = mutex.withLock {
        val currentRules = rules.current().let {
            if (integrity.isLocked(command.profileId)) it.copy(integrityOk = false) else it
        }
        val outcome = try {
            store.transaction { execute(command, currentRules) }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // Rolled back. The cause is a storage fault the user can only retry; it is reported as a type.
            Outcome.Done(OrderResult.Rejected(OrderError.Persistence))
        }
        if (outcome is Outcome.NewTrade) saveValuation(outcome.trade)
        if (outcome is Outcome.Locked) integrity.lock(command.profileId, outcome.failure)
        outcome.result
    }

    private sealed interface Outcome {
        val result: OrderResult

        data class Done(override val result: OrderResult) : Outcome

        data class NewTrade(override val result: OrderResult, val trade: Trade) : Outcome

        data class Locked(override val result: OrderResult, val failure: IntegrityFailure) : Outcome
    }

    private suspend fun TradeTransaction.execute(command: PlaceOrderCommand, rules: TradingRules): Outcome {
        val existing = findTrade(command.clientOrderId)
        val wallet = if (existing == null) wallet(command.profileId) else null
        return when {
            existing != null -> replay(existing, command)
            wallet == null -> Outcome.Done(OrderResult.Rejected(OrderError.NoProfile))
            else -> trade(command, wallet, rules)
        }
    }

    private suspend fun TradeTransaction.trade(
        command: PlaceOrderCommand,
        wallet: Wallet,
        rules: TradingRules,
    ): Outcome {
        val sealState = sealState(wallet.profileId)
        val failure = if (rules.integrityOk) {
            sealer.checkWallet(
                wallet,
                sealState.seal,
                sealState.lastTradeMac,
            )
        } else {
            null
        }
        val gated = if (failure != null) rules.copy(integrityOk = false) else rules
        val result = TradingEngine.execute(wallet, command.quote, command.request, elapsedClock.elapsedMillis(), gated)
        return when {
            failure != null && result == OrderResult.Rejected(OrderError.IntegrityLocked) ->
                Outcome.Locked(result, failure)

            result !is OrderResult.Filled -> Outcome.Done(result)

            else -> commit(command, wallet, result, sealState.lastTradeMac)
        }
    }

    private suspend fun TradeTransaction.commit(
        command: PlaceOrderCommand,
        wallet: Wallet,
        result: OrderResult.Filled,
        prevMac: String?,
    ): Outcome {
        val fill = result.fill
        val now = serverClock.now()
        val unsealed = Trade.of(command.clientOrderId, wallet, fill, now.millis, now.synced)
        val mac = sealer.tradeMac(unsealed, prevMac)
        val seal = mac?.let { sealer.walletSeal(fill.walletAfter, it) }
        if (seal == null) {
            // The key vanished between the check and the write: nothing is written.
            return Outcome.Locked(OrderResult.Rejected(OrderError.IntegrityLocked), IntegrityFailure.KEY_MISSING)
        }
        check(updateWallet(fill.walletAfter, expectedVersion = wallet.version, seal = seal)) {
            "wallet ${wallet.profileId} changed during the order"
        }
        val trade = unsealed.copy(prevMac = prevMac, mac = mac)
        val sequence = insertTrade(trade)
        return Outcome.NewTrade(result, trade.copy(sequence = sequence))
    }

    private fun replay(existing: Trade, command: PlaceOrderCommand): Outcome {
        if (existing.profileId != command.profileId) {
            return Outcome.Done(OrderResult.Rejected(OrderError.Persistence))
        }
        val receivedElapsed = command.quote?.receivedElapsed ?: 0L
        return Outcome.Done(OrderResult.Filled(existing.toFill(receivedElapsed)))
    }

    private suspend fun saveValuation(trade: Trade) {
        val wallet = Wallet(trade.profileId, trade.usdAfter, trade.btcAfter, trade.walletVersion)
        val snapshot = ValuationSnapshot(
            profileId = trade.profileId,
            price = trade.price,
            priceTime = trade.quoteTime,
            totalUsd = Valuation.totalUsd(wallet, trade.price),
            savedAt = trade.executedAt,
        )
        try {
            valuations.save(snapshot)
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
            // The trade is committed; a missing snapshot only means "last known value" is older.
        }
    }
}
