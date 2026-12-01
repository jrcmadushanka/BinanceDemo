package com.civdevops.binancedemo.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.domain.auth.AuthError
import com.civdevops.binancedemo.domain.config.LoginOption
import kotlinx.coroutines.flow.drop

const val LOGIN_DEMO_TAG = "login_demo"
const val LOGIN_EMAIL_TAG = "login_email"
const val LOGIN_PASSWORD_TAG = "login_password"
const val LOGIN_SUBMIT_TAG = "login_submit"
const val LOGIN_MODE_TAG = "login_mode"
const val LOGIN_RESET_TAG = "login_reset"
const val LOGIN_GOOGLE_TAG = "login_google"
const val LOGIN_ERROR_TAG = "login_error"

@Composable
fun authErrorMessage(error: AuthError): String = stringResource(
    when (error) {
        AuthError.INVALID_EMAIL -> R.string.auth_error_invalid_email
        AuthError.WEAK_PASSWORD -> R.string.auth_error_weak_password
        AuthError.INVALID_CREDENTIALS -> R.string.auth_error_invalid_credentials
        AuthError.USER_NOT_FOUND -> R.string.auth_error_user_not_found
        AuthError.USER_DISABLED -> R.string.auth_error_user_disabled
        AuthError.EMAIL_IN_USE -> R.string.auth_error_email_in_use
        AuthError.NETWORK -> R.string.auth_error_network
        AuthError.TOO_MANY_REQUESTS -> R.string.auth_error_too_many_requests
        AuthError.CANCELLED -> R.string.auth_error_cancelled
        AuthError.NO_CREDENTIALS -> R.string.auth_error_no_credentials
        AuthError.NOT_CONFIGURED -> R.string.auth_error_not_configured
        AuthError.UNKNOWN -> R.string.auth_error_unknown
    },
)

/** Login (spec §6.2): demo, email/password and Google, by flag and build. */
@Composable
fun LoginRoute(viewModel: LoginViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LoginScreen(
        state = state,
        onDemo = viewModel::startDemo,
        onEmailChange = viewModel::onEmailChange,
        onPasswordChange = viewModel::onPasswordChange,
        onSubmit = viewModel::submit,
        onToggleMode = viewModel::toggleMode,
        onResetPassword = viewModel::resetPassword,
        onGoogle = { viewModel.signInWithGoogle(context) },
    )
}

@Composable
@Suppress("LongParameterList", "LongMethod")
fun LoginScreen(
    state: LoginUiState,
    onDemo: () -> Unit,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onToggleMode: () -> Unit,
    onResetPassword: () -> Unit,
    onGoogle: () -> Unit,
) {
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
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
        AssistChip(onClick = {}, enabled = false, label = { Text(stringResource(R.string.paper_trading_badge)) })
        Text(stringResource(R.string.login_subtitle), textAlign = TextAlign.Center)

        if (LoginOption.DEMO in state.options) {
            Button(
                onClick = onDemo,
                enabled = !state.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 480.dp)
                    .testTag(LOGIN_DEMO_TAG),
            ) {
                Text(stringResource(R.string.login_demo))
            }
            Text(
                stringResource(R.string.login_demo_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        val accounts = LoginOption.EMAIL in state.options || LoginOption.GOOGLE in state.options
        if (accounts && LoginOption.DEMO in state.options) {
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
        }

        if (LoginOption.EMAIL in state.options) {
            EmailForm(state, onEmailChange, onPasswordChange, onSubmit, onToggleMode, onResetPassword)
        }

        if (LoginOption.GOOGLE in state.options) {
            OutlinedButton(
                onClick = onGoogle,
                enabled = !state.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 480.dp)
                    .testTag(LOGIN_GOOGLE_TAG),
            ) {
                Text(stringResource(R.string.login_google))
            }
        }

        state.error?.let {
            Text(
                authErrorMessage(it),
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .testTag(LOGIN_ERROR_TAG)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (state.notice == LoginNotice.RESET_EMAIL_SENT) {
            Text(
                stringResource(R.string.login_reset_sent),
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
@Suppress("LongParameterList", "LongMethod")
private fun EmailForm(
    state: LoginUiState,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onToggleMode: () -> Unit,
    onResetPassword: () -> Unit,
) {
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val signUp = state.mode == EmailMode.SIGN_UP
    Column(
        Modifier
            .fillMaxWidth()
            .widthIn(max = 480.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = state.email,
            onValueChange = onEmailChange,
            label = { Text(stringResource(R.string.login_email)) },
            singleLine = true,
            isError = state.emailError != null,
            supportingText = state.emailError?.let { { Text(authErrorMessage(it)) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(LOGIN_EMAIL_TAG),
        )
        // Held in plain `remember` (not saveable): the password never goes into saved instance state.
        val password = remember { TextFieldState(state.password) }
        LaunchedEffect(password) { snapshotFlow { password.text.toString() }.drop(1).collect(onPasswordChange) }
        LaunchedEffect(state.password) {
            // The ViewModel clears the password after a sign-in; mirror that in the field.
            if (state.password.isEmpty() && password.text.isNotEmpty()) password.clearText()
        }
        OutlinedSecureTextField(
            state = password,
            label = { Text(stringResource(R.string.login_password)) },
            isError = state.passwordError != null,
            supportingText = {
                Text(state.passwordError?.let { authErrorMessage(it) } ?: stringResource(R.string.login_password_hint))
            },
            textObfuscationMode = if (showPassword) {
                TextObfuscationMode.Visible
            } else {
                TextObfuscationMode.RevealLastTyped
            },
            trailingIcon = {
                TextButton(onClick = { showPassword = !showPassword }) {
                    val label = if (showPassword) R.string.login_hide_password else R.string.login_show_password
                    Text(stringResource(label))
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(LOGIN_PASSWORD_TAG),
        )
        Button(
            onClick = onSubmit,
            enabled = !state.busy,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(LOGIN_SUBMIT_TAG),
        ) {
            Text(stringResource(if (signUp) R.string.login_create_account else R.string.login_sign_in))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onToggleMode, enabled = !state.busy, modifier = Modifier.testTag(LOGIN_MODE_TAG)) {
                Text(stringResource(if (signUp) R.string.login_have_account else R.string.login_need_account))
            }
            if (!signUp) {
                TextButton(
                    onClick = onResetPassword,
                    enabled = !state.busy,
                    modifier = Modifier.testTag(LOGIN_RESET_TAG),
                ) {
                    Text(stringResource(R.string.login_forgot_password))
                }
            }
        }
    }
}
