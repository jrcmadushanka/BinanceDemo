package com.civdevops.binancedemo.domain.auth

import com.civdevops.binancedemo.domain.profile.ProfileType

/**
 * A signed-in account from the auth provider (spec §6.2). [uid] becomes the profile id; the email is
 * never used as a key. [type] is [ProfileType.EMAIL] or [ProfileType.GOOGLE].
 */
data class AuthUser(
    val uid: String,
    val type: ProfileType,
    val email: String?,
    val displayName: String?,
    val emailVerified: Boolean,
)

/** Typed sign-in failures (spec §6.2). The UI maps each to a message; nothing here is user text. */
enum class AuthError {
    INVALID_EMAIL,
    WEAK_PASSWORD,
    INVALID_CREDENTIALS,
    USER_NOT_FOUND,
    USER_DISABLED,
    EMAIL_IN_USE,
    NETWORK,
    TOO_MANY_REQUESTS,

    /** The user closed the Google account picker. Not shown as an error. */
    CANCELLED,

    /** No Google account is available on the device. */
    NO_CREDENTIALS,

    /** The build has no Firebase config, or Google sign-in is not set up for it. */
    NOT_CONFIGURED,
    UNKNOWN,
}

sealed interface AuthResult<out T> {
    data class Success<T>(val value: T) : AuthResult<T>

    data class Failure(val error: AuthError) : AuthResult<Nothing>
}

/**
 * The account provider (Firebase Auth, spec §6.2). Builds without Firebase bind a local-only version
 * where [available] is false and every call fails with [AuthError.NOT_CONFIGURED].
 */
interface AuthRepository {
    val available: Boolean

    /** The account restored from the provider's own persisted session, or null. */
    fun currentUser(): AuthUser?

    suspend fun signIn(email: String, password: String): AuthResult<AuthUser>

    suspend fun signUp(email: String, password: String): AuthResult<AuthUser>

    suspend fun sendPasswordReset(email: String): AuthResult<Unit>

    suspend fun sendEmailVerification(): AuthResult<Unit>

    suspend fun signInWithGoogle(idToken: String): AuthResult<AuthUser>

    /** Reloads the current account (e.g. to see a new email-verified flag); null when signed out. */
    suspend fun reload(): AuthUser?

    suspend fun signOut()
}
