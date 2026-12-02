package com.civdevops.binancedemo.domain.auth

import com.civdevops.binancedemo.domain.profile.ProfileType

/**
 * A user that is signed in with the auth provider. We use [uid] as the profile id, not the email.
 */
data class AuthUser(
    val uid: String,
    val type: ProfileType,
    val email: String?,
    val displayName: String?,
    val emailVerified: Boolean,
)

/** Sign in errors. The UI turns these into messages, so there is no user text in here. */
enum class AuthError {
    INVALID_EMAIL,
    WEAK_PASSWORD,
    INVALID_CREDENTIALS,
    USER_NOT_FOUND,
    USER_DISABLED,
    EMAIL_IN_USE,
    NETWORK,
    TOO_MANY_REQUESTS,

    /** User closed the Google account picker, so we don't show an error. */
    CANCELLED,

    NO_CREDENTIALS,

    /** No Firebase config in this build, or Google sign in isn't set up. */
    NOT_CONFIGURED,
    UNKNOWN,
}

sealed interface AuthResult<out T> {
    data class Success<T>(val value: T) : AuthResult<T>

    data class Failure(val error: AuthError) : AuthResult<Nothing>
}

/**
 * Wraps the account provider (Firebase Auth). Builds without Firebase use a local only version
 * where [available] is false and every call returns [AuthError.NOT_CONFIGURED].
 */
interface AuthRepository {
    val available: Boolean

    /** The account the provider remembered from last time, or null. */
    fun currentUser(): AuthUser?

    suspend fun signIn(email: String, password: String): AuthResult<AuthUser>

    suspend fun signUp(email: String, password: String): AuthResult<AuthUser>

    suspend fun sendPasswordReset(email: String): AuthResult<Unit>

    suspend fun sendEmailVerification(): AuthResult<Unit>

    suspend fun signInWithGoogle(idToken: String): AuthResult<AuthUser>

    /** Reloads the user, mainly to pick up the email verified flag. Null if signed out. */
    suspend fun reload(): AuthUser?

    suspend fun signOut()
}
