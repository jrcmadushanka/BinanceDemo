package com.civdevops.binancedemo.data.auth

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import com.civdevops.binancedemo.domain.auth.AuthError
import com.civdevops.binancedemo.domain.auth.AuthRepository
import com.civdevops.binancedemo.domain.auth.AuthResult
import com.civdevops.binancedemo.domain.auth.AuthUser
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/**
 * Firebase Auth (spec §6.2). A thin adapter: error mapping and the profile type live in
 * [FirebaseAuthErrors]. Bound only when the build has a google-services.json (spec §9.6).
 */
@Suppress("TooManyFunctions") // one function per AuthRepository call, plus private helpers
class FirebaseAuthRepository(private val context: Context) : AuthRepository {

    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()

    override val available: Boolean = true

    override fun currentUser(): AuthUser? = auth.currentUser?.toAuthUser()

    override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> =
        user { auth.signInWithEmailAndPassword(email, password).await().user }

    override suspend fun signUp(email: String, password: String): AuthResult<AuthUser> =
        user { auth.createUserWithEmailAndPassword(email, password).await().user }

    override suspend fun sendPasswordReset(email: String): AuthResult<Unit> =
        unit { auth.sendPasswordResetEmail(email).await() }

    override suspend fun sendEmailVerification(): AuthResult<Unit> =
        unit { checkNotNull(auth.currentUser).sendEmailVerification().await() }

    override suspend fun signInWithGoogle(idToken: String): AuthResult<AuthUser> =
        user { auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await().user }

    override suspend fun reload(): AuthUser? {
        val user = auth.currentUser ?: return null
        runCatchingAuth { user.reload().await() }
        return auth.currentUser?.toAuthUser()
    }

    override suspend fun signOut() {
        auth.signOut()
        // Also clear Credential Manager's state, so the next Google sign-in offers every account.
        runCatchingAuth { CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest()) }
    }

    private suspend fun user(block: suspend () -> FirebaseUser?): AuthResult<AuthUser> =
        when (val result = runCatchingAuth(block)) {
            is AuthResult.Success -> result.value?.let { AuthResult.Success(it.toAuthUser()) }
                ?: AuthResult.Failure(AuthError.UNKNOWN)

            is AuthResult.Failure -> result
        }

    private suspend fun unit(block: suspend () -> Any?): AuthResult<Unit> = when (val result = runCatchingAuth(block)) {
        is AuthResult.Success -> AuthResult.Success(Unit)
        is AuthResult.Failure -> result
    }

    private suspend fun <T> runCatchingAuth(block: suspend () -> T): AuthResult<T> = try {
        AuthResult.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        AuthResult.Failure(FirebaseAuthErrors.map(e))
    }

    private fun FirebaseUser.toAuthUser() = AuthUser(
        uid = uid,
        type = FirebaseAuthErrors.profileType(providerData.map { it.providerId }),
        email = email,
        displayName = displayName,
        emailVerified = isEmailVerified,
    )
}
