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
 * Places a market order. Orders run one at a time behind a [Mutex], and each one is a single store
 * transaction: look up `clientOrderId`, load wallet, run the engine (checks and balance), write the
 * wallet with a version check, insert the trade. If the `clientOrderId` was already used we return
 * the original fill before checking anything else, so a retry can't trade twice or fail because the
 * quote got old in the meantime.
 *
 * If storage fails the transaction rolls back and we return [OrderError.Persistence]. The valuation
 * snapshot is saved after the commit, if that fails the order still counts.
 *
 * Integrity: a profile that [integrity] has locked can't trade. Inside the transaction we check the
 * wallet seal before running the engine and lock the profile if it fails. A fill chains its MAC
 * onto the previous trade and re-seals the wallet in the same transaction.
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
            // Rolled back. It's a storage problem so all the user can do is retry.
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
            // Key disappeared between the check and the write, so don't write anything.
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
            // The trade is already saved, a missing snapshot just means "last known value" is a bit
            // older.
        }
    }
}
