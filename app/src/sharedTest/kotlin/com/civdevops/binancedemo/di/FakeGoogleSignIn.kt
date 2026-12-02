package com.civdevops.binancedemo.di

import android.content.Context
import com.civdevops.binancedemo.feature.auth.GoogleIdTokenSource
import com.civdevops.binancedemo.feature.auth.GoogleTokenResult
import kotlinx.coroutines.CompletableDeferred

/** Returns [result] instead of opening the account picker. */
class FakeGoogleSignIn(
    override var configured: Boolean = true,
    var result: GoogleTokenResult = GoogleTokenResult.Token("token-1"),
) : GoogleIdTokenSource {
    var requests = 0
        private set

    /** If set, the "picker" stays open until this completes. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun requestIdToken(activityContext: Context): GoogleTokenResult {
        requests++
        gate?.await()
        return result
    }
}
