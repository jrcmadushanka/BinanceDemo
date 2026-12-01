package com.civdevops.binancedemo.feature.auth

import android.annotation.SuppressLint
import android.content.Context
import androidx.credentials.Credential
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.civdevops.binancedemo.domain.auth.AuthError
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.SecureRandom
import java.util.Base64

sealed interface GoogleTokenResult {
    data class Token(val idToken: String) : GoogleTokenResult

    data class Failed(val error: AuthError) : GoogleTokenResult
}

/** Gets a Google ID token for Firebase (spec §6.2). Needs an activity context for the account picker. */
interface GoogleIdTokenSource {
    /** False when the build has no `default_web_client_id` (no Firebase config): the option is hidden. */
    val configured: Boolean

    suspend fun requestIdToken(activityContext: Context): GoogleTokenResult
}

/** Credential Manager's "Sign in with Google" button flow: it lists every Google account on the device. */
class CredentialManagerGoogleSignIn(private val webClientId: String?) : GoogleIdTokenSource {

    override val configured: Boolean = !webClientId.isNullOrBlank()

    override suspend fun requestIdToken(activityContext: Context): GoogleTokenResult {
        val clientId =
            webClientId?.takeIf { it.isNotBlank() } ?: return GoogleTokenResult.Failed(AuthError.NOT_CONFIGURED)
        val option = GetSignInWithGoogleOption.Builder(clientId).setNonce(nonce()).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        return try {
            GoogleCredentials.token(
                CredentialManager.create(activityContext).getCredential(activityContext, request).credential,
            )
        } catch (e: GetCredentialException) {
            GoogleTokenResult.Failed(GoogleCredentials.map(e))
        }
    }

    private fun nonce(): String {
        val bytes = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        private const val NONCE_BYTES = 32

        /**
         * The OAuth web client id the google-services plugin generates; null without Firebase config.
         * Looked up by name because the resource only exists in builds with a google-services.json.
         */
        @SuppressLint("DiscouragedApi")
        fun webClientId(context: Context): String? {
            val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
            return if (id == 0) null else context.getString(id).takeIf { it.isNotBlank() }
        }
    }
}

/** Credential Manager results → token or typed error. Kept apart from the call so it is tested. */
object GoogleCredentials {

    fun token(credential: Credential): GoogleTokenResult {
        val google = credential is CustomCredential && credential.type in GOOGLE_TYPES
        if (!google) return GoogleTokenResult.Failed(AuthError.UNKNOWN)
        return try {
            GoogleTokenResult.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken)
        } catch (
            @Suppress("SwallowedException") e: GoogleIdTokenParsingException,
        ) {
            GoogleTokenResult.Failed(AuthError.UNKNOWN)
        }
    }

    fun map(error: GetCredentialException): AuthError = when (error) {
        is GetCredentialCancellationException -> AuthError.CANCELLED
        is NoCredentialException -> AuthError.NO_CREDENTIALS
        is GetCredentialProviderConfigurationException -> AuthError.NOT_CONFIGURED
        else -> AuthError.UNKNOWN
    }

    private val GOOGLE_TYPES = setOf(
        GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL,
        GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_SIWG_CREDENTIAL,
    )
}
