package com.civdevops.binancedemo.domain.testing

import com.civdevops.binancedemo.domain.auth.AuthError
import com.civdevops.binancedemo.domain.auth.AuthRepository
import com.civdevops.binancedemo.domain.auth.AuthResult
import com.civdevops.binancedemo.domain.auth.AuthUser
import com.civdevops.binancedemo.domain.profile.ProfileType

/**
 * An in-memory account provider. Accounts are keyed by email; [failNext] makes the next call fail
 * with that error. Every call is recorded in [calls] so tests can assert nothing reached the provider.
 */
@Suppress("TooManyFunctions") // the whole AuthRepository port plus test controls
class FakeAuthRepository(override val available: Boolean = true) : AuthRepository {

    private data class Account(val user: AuthUser, val password: String)

    private val accounts = mutableMapOf<String, Account>()
    private var current: AuthUser? = null
    private var nextUid = 1

    var failNext: AuthError? = null

    /** Calls by name that always fail with the given error, e.g. `"sendEmailVerification"`. */
    val failing = mutableMapOf<String, AuthError>()
    val calls = mutableListOf<String>()
    val resetEmails = mutableListOf<String>()
    var verificationEmails = 0
        private set
    var signOuts = 0
        private set

    /** Google sign-ins by id token: the token is the account's uid suffix. */
    val googleUsers = mutableMapOf<String, AuthUser>()

    fun addAccount(email: String, password: String, verified: Boolean = false): AuthUser {
        val user = AuthUser("uid-${nextUid++}", ProfileType.EMAIL, email, null, verified)
        accounts[email] = Account(user, password)
        return user
    }

    fun setCurrent(user: AuthUser?) {
        current = user
    }

    fun markVerified(email: String) {
        val account = accounts.getValue(email)
        accounts[email] = account.copy(user = account.user.copy(emailVerified = true))
        if (current?.uid == account.user.uid) current = accounts.getValue(email).user
    }

    override fun currentUser(): AuthUser? = current

    private fun <T> call(name: String, block: () -> AuthResult<T>): AuthResult<T> {
        calls += name
        val error =
            failing[name] ?: failNext.also { failNext = null } ?: AuthError.NOT_CONFIGURED.takeUnless { available }
        return if (error != null) AuthResult.Failure(error) else block()
    }

    override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> = call("signIn") {
        val account = accounts[email]
        when {
            account == null -> AuthResult.Failure(AuthError.USER_NOT_FOUND)
            account.password != password -> AuthResult.Failure(AuthError.INVALID_CREDENTIALS)
            else -> AuthResult.Success(account.user).also { current = account.user }
        }
    }

    override suspend fun signUp(email: String, password: String): AuthResult<AuthUser> = call("signUp") {
        if (email in accounts) {
            AuthResult.Failure(AuthError.EMAIL_IN_USE)
        } else {
            AuthResult.Success(addAccount(email, password)).also { current = it.value }
        }
    }

    override suspend fun sendPasswordReset(email: String): AuthResult<Unit> = call("sendPasswordReset") {
        resetEmails += email
        AuthResult.Success(Unit)
    }

    override suspend fun sendEmailVerification(): AuthResult<Unit> = call("sendEmailVerification") {
        if (current == null) {
            AuthResult.Failure(AuthError.UNKNOWN)
        } else {
            verificationEmails++
            AuthResult.Success(Unit)
        }
    }

    override suspend fun signInWithGoogle(idToken: String): AuthResult<AuthUser> = call("signInWithGoogle") {
        val user = googleUsers.getOrPut(idToken) {
            AuthUser("google-$idToken", ProfileType.GOOGLE, "$idToken@gmail.com", "Google $idToken", true)
        }
        current = user
        AuthResult.Success(user)
    }

    override suspend fun reload(): AuthUser? {
        calls += "reload"
        return current
    }

    override suspend fun signOut() {
        calls += "signOut"
        signOuts++
        current = null
    }
}
