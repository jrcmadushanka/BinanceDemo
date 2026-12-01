package com.civdevops.binancedemo.domain.auth

import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.session.SessionManager
import com.civdevops.binancedemo.domain.testing.FakeAuthRepository
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.InMemoryProfileRepository
import com.civdevops.binancedemo.domain.testing.InMemorySessionStore
import com.civdevops.binancedemo.domain.testing.SequentialIdGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountAuthTest {

    private val auth = FakeAuthRepository()
    private val store = InMemorySessionStore()
    private val profiles = InMemoryProfileRepository()
    private val session =
        SessionManager(store, profiles, StaticConfigRepository(), SequentialIdGenerator(), FakeClock(), auth)
    private val accounts = AccountAuth(auth, session)

    private fun <T> AuthResult<T>.value(): T = (this as AuthResult.Success).value

    @Test
    fun signIn_opensTheAccountsProfile() = runTest {
        val user = auth.addAccount("alice@example.com", "password1")

        val profile = accounts.signIn("alice@example.com", "password1").value()

        assertEquals(user.uid, profile.id)
        assertEquals(ProfileType.EMAIL, profile.type)
        assertEquals(profile, session.activeProfile.first())
    }

    @Test
    fun signIn_trimsTheEmail_butNeverThePassword() = runTest {
        auth.addAccount("alice@example.com", " password1 ")

        val result = accounts.signIn("  alice@example.com ", " password1 ")

        assertTrue(result is AuthResult.Success)
    }

    @Test
    fun invalidInput_failsBeforeReachingTheProvider() = runTest {
        assertEquals(AuthResult.Failure(AuthError.INVALID_EMAIL), accounts.signIn("nope", "password1"))
        assertEquals(AuthResult.Failure(AuthError.WEAK_PASSWORD), accounts.signIn("a@b.co", "short"))
        assertEquals(AuthResult.Failure(AuthError.INVALID_EMAIL), accounts.signUp("a@b", "password1"))
        assertEquals(AuthResult.Failure(AuthError.WEAK_PASSWORD), accounts.signUp("a@b.co", "1234567"))
        assertEquals(AuthResult.Failure(AuthError.INVALID_EMAIL), accounts.resetPassword(""))

        assertTrue(auth.calls.isEmpty())
    }

    @Test
    fun providerErrors_arePassedThrough_andNoProfileIsOpened() = runTest {
        auth.addAccount("alice@example.com", "password1")

        assertEquals(
            AuthResult.Failure(AuthError.INVALID_CREDENTIALS),
            accounts.signIn("alice@example.com", "wrong-password"),
        )
        assertEquals(AuthResult.Failure(AuthError.USER_NOT_FOUND), accounts.signIn("bob@example.com", "password1"))
        auth.failNext = AuthError.NETWORK
        assertEquals(AuthResult.Failure(AuthError.NETWORK), accounts.signIn("alice@example.com", "password1"))

        assertNull(session.activeProfile.first())
        assertTrue(profiles.all.isEmpty())
    }

    @Test
    fun signUp_createsTheAccountAndProfile_andSendsAVerificationEmail() = runTest {
        val profile = accounts.signUp("new@example.com", "password1").value()

        assertEquals(profile, session.activeProfile.first())
        assertEquals(1, auth.verificationEmails)
    }

    @Test
    fun signUp_stillSignsIn_whenTheVerificationEmailFails() = runTest {
        auth.failing["sendEmailVerification"] = AuthError.TOO_MANY_REQUESTS

        val profile = accounts.signUp("new@example.com", "password1").value()

        assertEquals(profile, session.activeProfile.first())
        assertTrue("sendEmailVerification" in auth.calls)
    }

    @Test
    fun signUp_withAnEmailInUse_fails() = runTest {
        auth.addAccount("taken@example.com", "password1")

        assertEquals(AuthResult.Failure(AuthError.EMAIL_IN_USE), accounts.signUp("taken@example.com", "password2"))
        assertEquals(0, auth.verificationEmails)
    }

    @Test
    fun resetPassword_sendsToTheTrimmedEmail() = runTest {
        assertEquals(AuthResult.Success(Unit), accounts.resetPassword(" alice@example.com "))
        assertEquals(listOf("alice@example.com"), auth.resetEmails)
    }

    @Test
    fun google_opensAGoogleProfile() = runTest {
        val profile = accounts.signInWithGoogle("token-1").value()

        assertEquals("google-token-1", profile.id)
        assertEquals(ProfileType.GOOGLE, profile.type)
        assertEquals(profile, session.activeProfile.first())
    }

    @Test
    fun google_aBlankToken_isNotConfigured_andNeverReachesTheProvider() = runTest {
        assertEquals(AuthResult.Failure(AuthError.UNKNOWN), accounts.signInWithGoogle(" "))
        assertTrue(auth.calls.isEmpty())
    }

    @Test
    fun resendVerification_callsTheProvider() = runTest {
        accounts.signUp("new@example.com", "password1")

        assertEquals(AuthResult.Success(Unit), accounts.resendVerification())
        assertEquals(2, auth.verificationEmails)
    }

    @Test
    fun withoutFirebase_everyAccountCallIsNotConfigured() = runTest {
        val local = FakeAuthRepository(available = false)
        val offline = AccountAuth(
            local,
            SessionManager(store, profiles, StaticConfigRepository(), SequentialIdGenerator(), FakeClock(), local),
        )

        assertEquals(AuthResult.Failure(AuthError.NOT_CONFIGURED), offline.signIn("a@b.co", "password1"))
        assertEquals(AuthResult.Failure(AuthError.NOT_CONFIGURED), offline.signInWithGoogle("t"))
        assertTrue(profiles.all.isEmpty())
    }
}
