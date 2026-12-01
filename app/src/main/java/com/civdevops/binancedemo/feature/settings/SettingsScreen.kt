package com.civdevops.binancedemo.feature.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.BuildConfig
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.domain.market.ratelimit.RateLimitState
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.feature.security.DeviceRiskList
import com.civdevops.binancedemo.feature.security.DeviceRiskViewModel
import com.civdevops.binancedemo.ui.common.TimeText
import com.civdevops.binancedemo.ui.common.statusLabel

const val SIGN_OUT_TAG = "sign_out"

@Composable
fun SettingsScreen(profile: Profile, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section(stringResource(R.string.settings_profile))
        Text(
            if (profile.type ==
                ProfileType.DEMO
            ) {
                stringResource(R.string.settings_profile_demo)
            } else {
                profile.displayName
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        state.verification?.let { EmailVerificationRow(it, viewModel::resendVerification) }
        OutlinedButton(onClick = viewModel::signOut, modifier = Modifier.testTag(SIGN_OUT_TAG)) {
            Text(stringResource(R.string.sign_out))
        }
        HorizontalDivider()

        NotificationsSection()
        HorizontalDivider()

        SecuritySection()
        HorizontalDivider()

        Section(stringResource(R.string.settings_theme))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.theme == mode,
                    onClick = { viewModel.setTheme(mode) },
                    label = {
                        Text(
                            stringResource(
                                when (mode) {
                                    ThemeMode.SYSTEM -> R.string.theme_system
                                    ThemeMode.LIGHT -> R.string.theme_light
                                    ThemeMode.DARK -> R.string.theme_dark
                                },
                            ),
                        )
                    },
                )
            }
        }
        HorizontalDivider()

        Section(stringResource(R.string.settings_diagnostics))
        val diagnostics = state.diagnostics
        Line(stringResource(R.string.diag_host), diagnostics.restHost)
        Line(stringResource(R.string.diag_status), statusLabel(diagnostics.status))
        Line(
            stringResource(R.string.diag_cooldown),
            when (val rateLimit = diagnostics.rateLimit) {
                RateLimitState.Open -> stringResource(R.string.diag_cooldown_none)

                is RateLimitState.CoolingDown -> stringResource(
                    R.string.diag_cooldown_until,
                    TimeText.time(rateLimit.untilWall),
                )

                is RateLimitState.Banned -> stringResource(
                    R.string.diag_cooldown_until,
                    TimeText.time(rateLimit.untilWall),
                )

                is RateLimitState.ProbeRequired -> stringResource(R.string.diag_cooldown_probe)
            },
        )
        Line(
            stringResource(R.string.diag_clock),
            diagnostics.clockOffsetMs?.let { stringResource(R.string.diag_clock_ms, it.toInt()) }
                ?: stringResource(R.string.diag_clock_none),
        )
        Line(stringResource(R.string.diag_dropped), diagnostics.droppedFrames.toString())
        HorizontalDivider()

        Section(stringResource(R.string.settings_about))
        Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME))
        Text(stringResource(R.string.disclaimer), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
}

/** Email verification is optional (spec §6.2): it never gates trading. */
@Composable
private fun EmailVerificationRow(verification: EmailVerification, onResend: () -> Unit) {
    val status = if (verification.verified) R.string.settings_email_verified else R.string.settings_email_unverified
    Text(stringResource(status), style = MaterialTheme.typography.bodyMedium)
    when {
        verification.verified -> Unit

        verification.sent -> Text(
            stringResource(R.string.settings_verification_sent),
            style = MaterialTheme.typography.bodySmall,
        )

        else -> OutlinedButton(onClick = onResend, enabled = !verification.sending) {
            Text(stringResource(R.string.settings_resend_verification))
        }
    }
}

/** Settings → Security (spec §6.14): device risk signals, shown whatever the banner flag says. */
@Composable
private fun SecuritySection(viewModel: DeviceRiskViewModel = hiltViewModel()) {
    val risk by viewModel.state.collectAsStateWithLifecycle()
    Section(stringResource(R.string.settings_security))
    DeviceRiskList(risk.signals)
}

/**
 * Notification preferences per channel (spec §6.9) live in the system settings, which already offer
 * a switch for each of the four channels.
 */
@Composable
private fun NotificationsSection() {
    val context = LocalContext.current
    Section(stringResource(R.string.settings_notifications))
    Text(stringResource(R.string.settings_notifications_detail), style = MaterialTheme.typography.bodyMedium)
    OutlinedButton(onClick = {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        context.startActivity(intent)
    }) {
        Text(stringResource(R.string.settings_notifications_open))
    }
}
