package com.civdevops.binancedemo.data.auth

import com.civdevops.binancedemo.domain.auth.AuthError
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Spec §6.2: wrong password, user not found, email in use, network, too many requests. */
@RunWith(RobolectricTestRunner::class)
class FirebaseAuthErrorsTest {

    private fun map(e: Throwable) = FirebaseAuthErrors.map(e)

    @Test
    fun transportFailures() {
        assertEquals(AuthError.NETWORK, map(FirebaseNetworkException("offline")))
        assertEquals(AuthError.TOO_MANY_REQUESTS, map(FirebaseTooManyRequestsException("slow down")))
    }

    @Test
    fun credentialFailures() {
        assertEquals(
            AuthError.INVALID_CREDENTIALS,
            map(FirebaseAuthInvalidCredentialsException("ERROR_INVALID_CREDENTIAL", "m")),
        )
        assertEquals(
            AuthError.INVALID_CREDENTIALS,
            map(FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "m")),
        )
        assertEquals(AuthError.INVALID_EMAIL, map(FirebaseAuthInvalidCredentialsException("ERROR_INVALID_EMAIL", "m")))
        assertEquals(
            AuthError.WEAK_PASSWORD,
            map(FirebaseAuthWeakPasswordException("ERROR_WEAK_PASSWORD", "m", "short")),
        )
    }

    @Test
    fun userFailures() {
        assertEquals(AuthError.USER_NOT_FOUND, map(FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "m")))
        assertEquals(AuthError.USER_DISABLED, map(FirebaseAuthInvalidUserException("ERROR_USER_DISABLED", "m")))
        assertEquals(AuthError.EMAIL_IN_USE, map(FirebaseAuthUserCollisionException("ERROR_EMAIL_ALREADY_IN_USE", "m")))
    }

    @Test
    fun aGenericAuthException_isMappedByItsCode() {
        assertEquals(AuthError.EMAIL_IN_USE, map(FirebaseAuthException("ERROR_EMAIL_ALREADY_IN_USE", "m")))
        assertEquals(AuthError.TOO_MANY_REQUESTS, map(FirebaseAuthException("ERROR_TOO_MANY_REQUESTS", "m")))
        assertEquals(AuthError.UNKNOWN, map(FirebaseAuthException("ERROR_SOMETHING_NEW", "m")))
    }

    @Test
    fun anythingElse_isUnknown() {
        assertEquals(AuthError.UNKNOWN, map(IOException("boom")))
        assertEquals(AuthError.UNKNOWN, map(IllegalStateException()))
    }

    @Test
    fun theProfileType_isGoogle_onlyWhenGoogleIsLinked() {
        assertEquals(ProfileType.GOOGLE, FirebaseAuthErrors.profileType(listOf("firebase", "google.com")))
        assertEquals(ProfileType.EMAIL, FirebaseAuthErrors.profileType(listOf("firebase", "password")))
        assertEquals(ProfileType.EMAIL, FirebaseAuthErrors.profileType(emptyList()))
    }
}
