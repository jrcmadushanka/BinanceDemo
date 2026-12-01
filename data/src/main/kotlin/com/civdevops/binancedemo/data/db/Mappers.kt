package com.civdevops.binancedemo.data.db

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.market.CandleInterval
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import com.civdevops.binancedemo.domain.money.toPlain
import com.civdevops.binancedemo.domain.portfolio.ValuationSnapshot
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet

// Row <-> domain mapping. Parsing is strict: a stored amount with the wrong scale throws instead of
// being rounded, because it means the row was not written by this app.

internal fun ProfileEntity.toDomain() = Profile(
    id = id,
    type = ProfileType.valueOf(type),
    displayName = displayName,
    initialUsd = Usd.parse(initialUsd),
    createdAt = createdAt,
)

internal fun Profile.toEntity() = ProfileEntity(id, type.name, displayName, initialUsd.toPlain(), createdAt)

internal fun WalletEntity.toDomain() = Wallet(profileId, Usd.parse(usd), Btc.parse(btc), version)

internal fun Wallet.toEntity(seal: String?, updatedAt: Long) =
    WalletEntity(profileId, usd.toPlain(), btc.toPlain(), version, seal = seal, updatedAt = updatedAt)

internal fun TradeEntity.toDomain() = Trade(
    sequence = sequence,
    id = id,
    profileId = profileId,
    side = Side.valueOf(side),
    price = Price.parse(price),
    qty = Btc.parse(qty),
    notional = Usd.parse(notional),
    usdBefore = Usd.parse(usdBefore),
    usdAfter = Usd.parse(usdAfter),
    btcBefore = Btc.parse(btcBefore),
    btcAfter = Btc.parse(btcAfter),
    walletVersion = walletVersion,
    aggTradeId = aggTradeId,
    quoteTime = quoteTime,
    executedAt = executedAt,
    clockSynced = clockSynced,
    prevMac = prevMac,
    mac = mac,
)

/** The row for [Trade]; a non-zero sequence is ignored so the database assigns it. */
internal fun Trade.toEntity() = TradeEntity(
    id = id,
    profileId = profileId,
    side = side.name,
    price = price.toPlain(),
    qty = qty.toPlain(),
    notional = notional.toPlain(),
    usdBefore = usdBefore.toPlain(),
    usdAfter = usdAfter.toPlain(),
    btcBefore = btcBefore.toPlain(),
    btcAfter = btcAfter.toPlain(),
    walletVersion = walletVersion,
    aggTradeId = aggTradeId,
    quoteTime = quoteTime,
    executedAt = executedAt,
    clockSynced = clockSynced,
    prevMac = prevMac,
    mac = mac,
)

internal fun ValuationSnapshotEntity.toDomain() =
    ValuationSnapshot(profileId, Price.parse(price), priceTime, Usd.parse(totalUsd), savedAt)

internal fun ValuationSnapshot.toEntity() =
    ValuationSnapshotEntity(profileId, price.toPlain(), priceTime, totalUsd.toPlain(), savedAt)

internal fun CandleEntity.toDomain() = Candle(
    openTime = openTime,
    open = Price.parse(o),
    high = Price.parse(h),
    low = Price.parse(l),
    close = Price.parse(c),
    volume = decimal(v),
    closeTime = closeTime,
    closed = closed,
)

internal fun Candle.toEntity(interval: CandleInterval) = CandleEntity(
    interval = interval.code,
    openTime = openTime,
    o = open.toPlain(),
    h = high.toPlain(),
    l = low.toPlain(),
    c = close.toPlain(),
    v = volume.toPlain(),
    closeTime = closeTime,
    closed = closed,
)
