package com.civdevops.binancedemo.feature.auth

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.civdevops.binancedemo.domain.auth.AccountAuth
import com.civdevops.binancedemo.domain.auth.AuthError
import com.civdevops.binancedemo.domain.auth.AuthRepository
import com.civdevops.binancedemo.domain.auth.AuthResult
import com.civdevops.binancedemo.domain.auth.CredentialsValidator
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.config.LoginOption
import com.civdevops.binancedemo.domain.config.LoginOptions
import com.civdevops.binancedemo.domain.session.SessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class EmailMode { SIGN_IN, SIGN_UP }

/** Info messages on the login screen (not errors). */
enum class LoginNotice { RESET_EMAIL_SENT, }

data class LoginUiState(
    val options: Set<LoginOption> = setOf(LoginOption.DEMO),
    val mode: EmailMode = EmailMode.SIGN_IN,
    val email: String = "",
    val password: String = "",
    /** Field errors. Shown after submit and cleared when you edit that field. */
    val emailError: AuthError? = null,
    val passwordError: AuthError? = null,
    /** Error for the whole form from the provider (wrong password, network etc). */
    val error: AuthError? = null,
    val notice: LoginNotice? = null,
    val busy: Boolean = false,
)

/**
 * Login with demo, email/password or Google. Each one only shows when its flag is on and the build
 * supports it. We validate before calling the provider. The email survives process death but the
 * password only ever stays in memory.
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val session: SessionManager,
    private val accounts: AccountAuth,
    private val google: GoogleIdTokenSource,
    private val savedState: SavedStateHandle,
    auth: AuthRepository,
    config: ConfigRepository,
) : ViewModel() {

    private data class Form(
        val mode: EmailMode = EmailMode.SIGN_IN,
        val password: String = "",
        val emailError: AuthError? = null,
        val passwordError: AuthError? = null,
        val error: AuthError? = null,
        val notice: LoginNotice? = null,
        val busy: Boolean = false,
    )

    private val form = MutableStateFlow(Form())
    private val email = savedState.getStateFlow(EMAIL_KEY, "")

    val state: StateFlow<LoginUiState> = combine(form, email, config.config) { form, email, appConfig ->
        LoginUiState(
            options = LoginOptions.visible(
                appConfig,
                emailAvailable = auth.available,
                googleAvailable =
                    auth.available && google.configured,
            ),
            mode = form.mode,
            email = email,
            password = form.password,
            emailError = form.emailError,
            passwordError = form.passwordError,
            error = form.error,
            notice = form.notice,
            busy = form.busy,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LoginUiState())

    fun onEmailChange(value: String) {
        savedState[EMAIL_KEY] = value
        form.update { it.copy(emailError = null, error = null, notice = null) }
    }

    fun onPasswordChange(value: String) {
        form.update { it.copy(password = value, passwordError = null, error = null, notice = null) }
    }

    fun toggleMode() {
        form.update {
            val next = if (it.mode == EmailMode.SIGN_IN) EmailMode.SIGN_UP else EmailMode.SIGN_IN
            it.copy(mode = next, emailError = null, passwordError = null, error = null, notice = null)
        }
    }

    /** "Try the demo", works fully offline. */
    fun startDemo() = run { session.startDemo() }

    fun submit() {
        val email = email.value
        val password = form.value.password
        val emailError = CredentialsValidator.emailError(email)
        val passwordError = CredentialsValidator.passwordError(password)
        if (emailError != null || passwordError != null) {
            form.update { it.copy(emailError = emailError, passwordError = passwordError, error = null, notice = null) }
            return
        }
        val signUp = form.value.mode == EmailMode.SIGN_UP
        run { if (signUp) accounts.signUp(email, password) else accounts.signIn(email, password) }
    }

    fun resetPassword() {
        val email = email.value
        CredentialsValidator.emailError(email)?.let { error ->
            form.update { it.copy(emailError = error, error = null, notice = null) }
            return
        }
        run {
            val result = accounts.resetPassword(email)
            if (result is AuthResult.Success) form.update { it.copy(notice = LoginNotice.RESET_EMAIL_SENT) }
            result
        }
    }

    /** Opens the Google account picker. [activityContext] is only used for this call. */
    fun signInWithGoogle(activityContext: Context) = run {
        when (val token = google.requestIdToken(activityContext)) {
            is GoogleTokenResult.Token -> accounts.signInWithGoogle(token.idToken)
            is GoogleTokenResult.Failed -> AuthResult.Failure(token.error)
        }
    }

    /** One action at a time. Closing the Google picker isn't treated as an error. */
    private fun run(block: suspend () -> Any?) {
        if (form.value.busy) return
        form.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            val result = try {
                block()
            } finally {
                form.update { it.copy(busy = false) }
            }
            if (result is AuthResult.Failure && result.error != AuthError.CANCELLED) {
                form.update { it.copy(error = result.error) }
            }
            if (result is AuthResult.Success<*> && result.value != Unit) {
                form.update { it.copy(password = "") }
            }
        }
    }

    private companion object {
        const val EMAIL_KEY = "login_email"
    }
}
