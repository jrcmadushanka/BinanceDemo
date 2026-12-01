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

/** Firebase Auth failures → typed [AuthError] (spec §6.2). Kept out of the adapter so it is tested. */
object FirebaseAuthErrors {

    fun map(error: Throwable): AuthError = when (error) {
        is FirebaseNetworkException -> AuthError.NETWORK

        is FirebaseTooManyRequestsException -> AuthError.TOO_MANY_REQUESTS

        is FirebaseAuthWeakPasswordException -> AuthError.WEAK_PASSWORD

        is FirebaseAuthUserCollisionException -> AuthError.EMAIL_IN_USE

        is FirebaseAuthInvalidUserException -> when (error.errorCode) {
            "ERROR_USER_DISABLED" -> AuthError.USER_DISABLED
            else -> AuthError.USER_NOT_FOUND
        }

        // With email-enumeration protection on, a wrong password and an unknown user both arrive as
        // ERROR_INVALID_CREDENTIAL; the message never says which.
        is FirebaseAuthInvalidCredentialsException -> when (error.errorCode) {
            "ERROR_INVALID_EMAIL" -> AuthError.INVALID_EMAIL
            else -> AuthError.INVALID_CREDENTIALS
        }

        is FirebaseAuthException -> byCode(error.errorCode)

        else -> AuthError.UNKNOWN
    }

    private fun byCode(code: String): AuthError = when (code) {
        "ERROR_INVALID_EMAIL" -> AuthError.INVALID_EMAIL
        "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" -> AuthError.INVALID_CREDENTIALS
        "ERROR_USER_NOT_FOUND" -> AuthError.USER_NOT_FOUND
        "ERROR_USER_DISABLED" -> AuthError.USER_DISABLED
        "ERROR_EMAIL_ALREADY_IN_USE" -> AuthError.EMAIL_IN_USE
        "ERROR_WEAK_PASSWORD" -> AuthError.WEAK_PASSWORD
        "ERROR_TOO_MANY_REQUESTS" -> AuthError.TOO_MANY_REQUESTS
        else -> AuthError.UNKNOWN
    }

    /** The profile type from the user's linked providers: Google if Google is linked, else email. */
    fun profileType(providerIds: List<String>): ProfileType =
        if (GOOGLE_PROVIDER in providerIds) ProfileType.GOOGLE else ProfileType.EMAIL

    const val GOOGLE_PROVIDER = "google.com"
}
