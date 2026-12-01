package com.civdevops.binancedemo.feature.auth

import android.content.ContextWrapper
import android.os.Bundle
import androidx.credentials.CustomCredential
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.civdevops.binancedemo.domain.auth.AuthError
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Spec §6.2 Google: cancel, no credentials and the missing-configuration case. */
@RunWith(RobolectricTestRunner::class)
class GoogleCredentialsTest {

    @Test
    fun credentialErrors_areTyped() {
        assertEquals(AuthError.CANCELLED, GoogleCredentials.map(GetCredentialCancellationException()))
        assertEquals(AuthError.NO_CREDENTIALS, GoogleCredentials.map(NoCredentialException()))
        assertEquals(AuthError.NOT_CONFIGURED, GoogleCredentials.map(GetCredentialProviderConfigurationException()))
        assertEquals(AuthError.UNKNOWN, GoogleCredentials.map(GetCredentialInterruptedException()))
    }

    @Test
    fun aGoogleCredential_yieldsItsIdToken() {
        // The credential checks that the token is JWT-shaped; the content is never parsed here.
        val jwt = "eyJhbGciOiJub25lIn0.eyJzdWIiOiIxIn0.c2ln"
        val google = GoogleIdTokenCredential("user@gmail.com", jwt, "User", null, null, null, null)

        assertEquals(GoogleTokenResult.Token(jwt), GoogleCredentials.token(google))
    }

    @Test
    fun anyOtherCredential_isRejected() {
        assertEquals(GoogleTokenResult.Failed(AuthError.UNKNOWN), GoogleCredentials.token(PasswordCredential("a", "b")))
        assertEquals(
            GoogleTokenResult.Failed(AuthError.UNKNOWN),
            GoogleCredentials.token(CustomCredential("some.other.type", Bundle())),
        )
    }

    @Test
    fun aMalformedGoogleCredential_isRejected() {
        val malformed = CustomCredential(GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL, Bundle())

        assertEquals(GoogleTokenResult.Failed(AuthError.UNKNOWN), GoogleCredentials.token(malformed))
    }

    @Test
    fun withoutAWebClientId_googleIsNotConfigured_andNoPickerOpens() = runTest {
        val source = CredentialManagerGoogleSignIn(webClientId = null)

        assertFalse(source.configured)
        assertEquals(GoogleTokenResult.Failed(AuthError.NOT_CONFIGURED), source.requestIdToken(ContextWrapper(null)))
        assertFalse(CredentialManagerGoogleSignIn(" ").configured)
    }
}
