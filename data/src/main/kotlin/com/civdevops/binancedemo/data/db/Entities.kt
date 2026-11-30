package com.civdevops.binancedemo.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// Room schema v1 (spec §8.2). Money columns hold the canonical plain string at the type's fixed scale
// (USD 2 dp, BTC 8 dp, price 2 dp), so MAC input is deterministic (spec §9.4).

@Entity(tableName = "profile")
data class ProfileEntity(
    @PrimaryKey val id: String,
    val type: String,
    val displayName: String,
    val initialUsd: String,
    val createdAt: Long,
)

@Entity(
    tableName = "wallet",
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class WalletEntity(
    @PrimaryKey val profileId: String,
    val usd: String,
    val btc: String,
    val version: Long,
    /** Integrity seal (spec §9.4), filled from Phase 6. */
    val seal: String?,
    val updatedAt: Long,
)

@Entity(
    tableName = "trade",
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["id"], unique = true),
        Index(value = ["profileId", "sequence"], orders = [Index.Order.ASC, Index.Order.DESC]),
    ],
)
data class TradeEntity(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    /** The `clientOrderId`. UNIQUE is the database backstop for idempotency (spec §4.3). */
    val id: String,
    val profileId: String,
    val side: String,
    val price: String,
    val qty: String,
    val notional: String,
    val usdBefore: String,
    val usdAfter: String,
    val btcBefore: String,
    val btcAfter: String,
    val walletVersion: Long,
    val aggTradeId: Long,
    val quoteTime: Long,
    val executedAt: Long,
    val clockSynced: Boolean,
    /** MAC chain (spec §9.4), filled from Phase 6. */
    val prevMac: String?,
    val mac: String?,
)

@Entity(
    tableName = "valuation_snapshot",
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ValuationSnapshotEntity(
    @PrimaryKey val profileId: String,
    val price: String,
    val priceTime: Long,
    val totalUsd: String,
    val savedAt: Long,
)

@Entity(tableName = "candle_cache", primaryKeys = ["interval", "openTime"])
data class CandleEntity(
    val interval: String,
    val openTime: Long,
    val o: String,
    val h: String,
    val l: String,
    val c: String,
    val v: String,
    val closeTime: Long,
    val closed: Boolean,
)
