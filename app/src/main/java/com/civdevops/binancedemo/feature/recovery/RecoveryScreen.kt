package com.civdevops.binancedemo.feature.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.domain.startup.RecoveryReason

const val RECOVERY_INPUT_TAG = "recovery_input"
const val RECOVERY_CONFIRM_TAG = "recovery_confirm"

/** The word the user types to confirm "Start fresh". */
const val START_FRESH_WORD = "START FRESH"

/** True only for the exact confirmation word (surrounding spaces are ignored). */
fun isStartFreshConfirmed(typed: String): Boolean = typed.trim() == START_FRESH_WORD

/**
 * The local portfolio cannot be opened (spec §6.12). Nothing is deleted until the user types the
 * confirmation word and taps Start fresh: the app never resets a balance silently.
 */
@Composable
fun RecoveryScreen(reason: RecoveryReason, working: Boolean, onStartFresh: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(R.string.recovery_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        val cause = when (reason) {
            RecoveryReason.KEY_UNAVAILABLE -> R.string.recovery_key_unavailable
            RecoveryReason.UNREADABLE -> R.string.recovery_unreadable
        }
        Text(stringResource(cause))
        Text(stringResource(R.string.recovery_body, START_FRESH_WORD))
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            label = { Text(stringResource(R.string.recovery_field, START_FRESH_WORD)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .testTag(RECOVERY_INPUT_TAG),
        )
        Button(
            onClick = onStartFresh,
            enabled = isStartFreshConfirmed(typed) && !working,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .testTag(RECOVERY_CONFIRM_TAG),
        ) {
            Text(stringResource(R.string.recovery_start_fresh))
        }
    }
}
