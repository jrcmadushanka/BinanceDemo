package com.civdevops.binancedemo.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.component.StatusChip
import com.civdevops.binancedemo.core.designsystem.component.StatusTone
import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.domain.market.ConnectionStatus
import com.civdevops.binancedemo.domain.trading.OrderError
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Money formatter for the whole screen tree, provided at the root. */
val LocalMoneyFormatter = staticCompositionLocalOf { MoneyFormatter(Locale.getDefault()) }

/** Time formatting in the device time zone and locale. */
object TimeText {
    private val shortTime = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val dateTime = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    private val hourMinute = DateTimeFormatter.ofPattern("HH:mm")

    fun time(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        shortTime.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    fun dateTime(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        dateTime.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    /** Short 24h time for chart axis labels. */
    fun axis(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        hourMinute.format(Instant.ofEpochMilli(epochMillis).atZone(zone))
}

@Composable
fun statusLabel(status: ConnectionStatus): String = when (status) {
    ConnectionStatus.Live -> stringResource(R.string.status_live)

    ConnectionStatus.Connecting -> stringResource(R.string.status_connecting)

    is ConnectionStatus.Reconnecting -> stringResource(R.string.status_reconnecting, status.inSeconds.toInt())

    ConnectionStatus.Offline -> stringResource(R.string.status_offline)

    is ConnectionStatus.Paused -> status.untilWall?.let {
        stringResource(R.string.status_paused_until, TimeText.time(it))
    }
        ?: stringResource(R.string.status_paused)

    ConnectionStatus.Stale -> stringResource(R.string.status_stale)

    ConnectionStatus.Unavailable -> stringResource(R.string.status_unavailable)
}

fun statusTone(status: ConnectionStatus): StatusTone = when (status) {
    ConnectionStatus.Live -> StatusTone.POSITIVE
    ConnectionStatus.Connecting, is ConnectionStatus.Reconnecting -> StatusTone.NEUTRAL
    ConnectionStatus.Stale, is ConnectionStatus.Paused -> StatusTone.WARNING
    ConnectionStatus.Offline, ConnectionStatus.Unavailable -> StatusTone.NEGATIVE
}

const val STATUS_CHIP_TAG = "status_chip"

@Composable
fun ConnectionChip(status: ConnectionStatus, modifier: Modifier = Modifier) {
    StatusChip(statusLabel(status), statusTone(status), modifier.testTag(STATUS_CHIP_TAG))
}

const val MARKET_BANNER_TAG = "market_banner"

/** Offline / rate limited banner used on every screen. Hidden when everything is fine. */
@Composable
fun MarketBanner(status: ConnectionStatus, modifier: Modifier = Modifier) {
    val text = when (status) {
        ConnectionStatus.Offline -> stringResource(R.string.banner_offline)
        is ConnectionStatus.Paused -> stringResource(R.string.banner_paused)
        ConnectionStatus.Unavailable -> stringResource(R.string.banner_unavailable)
        else -> return
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .testTag(MARKET_BANNER_TAG)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

const val INTEGRITY_BANNER_TAG = "integrity_banner"

/**
 * Shown while the ledger failed its integrity check. Trading is off, history is still readable, and
 * a reset (with the typed confirmation on the Portfolio tab) is the only way out.
 */
@Composable
fun IntegrityBanner(onReset: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(INTEGRITY_BANNER_TAG)
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = stringResource(R.string.integrity_banner_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        Text(
            text = stringResource(R.string.integrity_banner_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        TextButton(onClick = onReset) { Text(stringResource(R.string.integrity_banner_action)) }
    }
}

/** Order error as a message for the user. */
@Composable
fun orderErrorMessage(error: OrderError): String = stringResource(
    when (error) {
        OrderError.StaleQuote -> R.string.error_stale
        OrderError.NoQuote -> R.string.error_no_quote
        OrderError.InsufficientUsd -> R.string.error_insufficient_usd
        OrderError.InsufficientBtc -> R.string.error_insufficient_btc
        OrderError.BelowMinimum -> R.string.error_below_minimum
        OrderError.InvalidAmount -> R.string.error_invalid_amount
        OrderError.TradingDisabled -> R.string.error_trading_disabled
        OrderError.MarketHalted -> R.string.error_market_halted
        OrderError.IntegrityLocked -> R.string.error_integrity
        OrderError.NoProfile -> R.string.error_no_profile
        OrderError.Persistence -> R.string.error_persistence
    },
)
