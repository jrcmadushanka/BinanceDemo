package com.civdevops.binancedemo.feature.splash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.domain.startup.ProbeResult
import com.civdevops.binancedemo.ui.common.TimeText

const val WARNING_SHEET_TAG = "startup_warning"

@Composable
fun probeMessage(result: ProbeResult): String = when (result) {
    ProbeResult.Ok -> ""

    ProbeResult.NoInternet -> stringResource(R.string.warning_no_internet)

    ProbeResult.CaptivePortal -> stringResource(R.string.warning_captive_portal)

    ProbeResult.Unreachable -> stringResource(R.string.warning_unreachable)

    ProbeResult.TlsFailure -> stringResource(R.string.warning_tls)

    ProbeResult.Restricted -> stringResource(R.string.warning_restricted)

    is ProbeResult.RateLimited -> result.untilWall?.let {
        stringResource(R.string.warning_rate_limited_until, TimeText.time(it))
    } ?: stringResource(R.string.warning_rate_limited)
}

/** The non-blocking startup warning (spec §6.1): Retry (respects the cooldown) or Continue. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartupWarningSheet(warning: ProbeResult, retrying: Boolean, onRetry: () -> Unit, onContinue: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onContinue, modifier = Modifier.testTag(WARNING_SHEET_TAG)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(probeMessage(warning), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.warning_body), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 24.dp)) {
                OutlinedButton(onClick = onRetry, enabled = !retrying) { Text(stringResource(R.string.action_retry)) }
                Button(onClick = onContinue) { Text(stringResource(R.string.action_continue)) }
            }
        }
    }
}
