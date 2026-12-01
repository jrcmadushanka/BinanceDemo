package com.civdevops.binancedemo.push

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.civdevops.binancedemo.R

const val NOTIFICATION_PROMPT_TAG = "notification_prompt"

/**
 * After the first sign-in on Android 13+ (spec §6.10): a short explanation first, then the system
 * request only if the user agrees. Shown once; a denial is respected and the app keeps working.
 * Already granted, or an older Android: nothing is shown and the prompt is marked as done.
 */
@Composable
fun NotificationPrompt(onDone: () -> Unit) {
    val context = LocalContext.current
    val needed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onDone() }
    if (!needed) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    AlertDialog(
        onDismissRequest = onDone,
        modifier = Modifier.testTag(NOTIFICATION_PROMPT_TAG),
        title = { Text(stringResource(R.string.notification_prompt_title)) },
        text = { Text(stringResource(R.string.notification_prompt_body)) },
        confirmButton = {
            TextButton(onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onDone()
                }
            }) { Text(stringResource(R.string.notification_prompt_allow)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.notification_prompt_later)) } },
    )
}
