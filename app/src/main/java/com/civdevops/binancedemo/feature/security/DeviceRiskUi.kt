package com.civdevops.binancedemo.feature.security

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.domain.security.RiskSignal

const val RISK_BANNER_TAG = "device_risk_banner"

/** Home banner that can be dismissed. */
@Composable
fun DeviceRiskBanner(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth().testTag(RISK_BANNER_TAG),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.risk_banner_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.risk_banner_dismiss)) }
        }
    }
}

/** Settings > Security, lists every signal we found in plain words. */
@Composable
fun DeviceRiskList(signals: Set<RiskSignal>?) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            signals == null -> Text(stringResource(R.string.risk_checking))
            signals.isEmpty() -> Text(stringResource(R.string.risk_none))
            else -> signals.sortedBy { it.ordinal }.forEach { Text("• " + stringResource(it.label())) }
        }
        Text(
            stringResource(R.string.risk_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Readable text for each signal. */
internal fun RiskSignal.label(): Int = when (this) {
    RiskSignal.SU_BINARY -> R.string.risk_su_binary
    RiskSignal.TEST_KEYS -> R.string.risk_test_keys
    RiskSignal.DEBUGGABLE_SYSTEM -> R.string.risk_debuggable_system
    RiskSignal.EMULATOR -> R.string.risk_emulator
    RiskSignal.APP_DEBUGGABLE -> R.string.risk_app_debuggable
    RiskSignal.DEBUGGER_ATTACHED -> R.string.risk_debugger_attached
    RiskSignal.KEYS_NOT_HARDWARE_BACKED -> R.string.risk_keys_software
}
