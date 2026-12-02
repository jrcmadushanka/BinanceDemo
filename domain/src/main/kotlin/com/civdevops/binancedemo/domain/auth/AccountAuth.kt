package com.civdevops.binancedemo.domain.auth

import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.session.SessionManager

/**
 * Handles email/password and Google sign in. We validate the input first so bad values never hit
 * the provider, and when sign in works we open (or create) the profile for that account.
 */
class AccountAuth(private val auth: AuthRepository, private val session: SessionManager) {

    suspend fun signIn(email: String, password: String): AuthResult<Profile> {
        val trimmed = email.trim()
        invalid(trimmed, password)?.let { return AuthResult.Failure(it) }
        return open(auth.signIn(trimmed, password))
    }

    /**
     * Creates the account and then tries to send a verification email. Verifying is optional, you
     * can trade without it.
     */
    suspend fun signUp(email: String, password: String): AuthResult<Profile> {
        val trimmed = email.trim()
        invalid(trimmed, password)?.let { return AuthResult.Failure(it) }
        val created = auth.signUp(trimmed, password)
        if (created is AuthResult.Success) auth.sendEmailVerification()
        return open(created)
    }

    suspend fun resetPassword(email: String): AuthResult<Unit> {
        val trimmed = email.trim()
        CredentialsValidator.emailError(trimmed)?.let { return AuthResult.Failure(it) }
        return auth.sendPasswordReset(trimmed)
    }

    suspend fun signInWithGoogle(idToken: String): AuthResult<Profile> {
        if (idToken.isBlank()) return AuthResult.Failure(AuthError.UNKNOWN)
        return open(auth.signInWithGoogle(idToken))
    }

    suspend fun resendVerification(): AuthResult<Unit> = auth.sendEmailVerification()

    private fun invalid(email: String, password: String): AuthError? =
        CredentialsValidator.emailError(email) ?: CredentialsValidator.passwordError(password)

    private suspend fun open(result: AuthResult<AuthUser>): AuthResult<Profile> = when (result) {
        is AuthResult.Success -> AuthResult.Success(session.startAccount(result.value))
        is AuthResult.Failure -> result
    }
}
