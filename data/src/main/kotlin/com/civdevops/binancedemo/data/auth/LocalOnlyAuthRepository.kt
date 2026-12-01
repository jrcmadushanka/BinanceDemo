package com.civdevops.binancedemo.data.auth

import com.civdevops.binancedemo.domain.auth.AuthError
import com.civdevops.binancedemo.domain.auth.AuthRepository
import com.civdevops.binancedemo.domain.auth.AuthResult
import com.civdevops.binancedemo.domain.auth.AuthUser

/** Builds without Firebase (spec §9.6): demo only. Every account call is [AuthError.NOT_CONFIGURED]. */
class LocalOnlyAuthRepository : AuthRepository {
    override val available: Boolean = false

    override fun currentUser(): AuthUser? = null

    override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> = NOT_CONFIGURED

    override suspend fun signUp(email: String, password: String): AuthResult<AuthUser> = NOT_CONFIGURED

    override suspend fun sendPasswordReset(email: String): AuthResult<Unit> = NOT_CONFIGURED

    override suspend fun sendEmailVerification(): AuthResult<Unit> = NOT_CONFIGURED

    override suspend fun signInWithGoogle(idToken: String): AuthResult<AuthUser> = NOT_CONFIGURED

    override suspend fun reload(): AuthUser? = null

    override suspend fun signOut() = Unit

    private companion object {
        val NOT_CONFIGURED = AuthResult.Failure(AuthError.NOT_CONFIGURED)
    }
}
