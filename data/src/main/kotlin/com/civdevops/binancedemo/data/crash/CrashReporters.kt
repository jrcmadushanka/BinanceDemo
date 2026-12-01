package com.civdevops.binancedemo.data.crash

import android.util.Log
import com.civdevops.binancedemo.domain.diagnostics.CrashReporter
import com.civdevops.binancedemo.domain.diagnostics.Redactor
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * A copy of [original] whose messages are redacted down the cause chain, with the same stack traces.
 * Crash reports name the exception type and where it happened, never amounts, emails or tokens.
 */
class RedactedException(original: Throwable) :
    RuntimeException(
        "${original::class.java.name}: ${Redactor.redact(original.message.orEmpty())}",
        original.cause?.let { RedactedException(it) },
    ) {
    init {
        stackTrace = original.stackTrace
    }
}

/** Crashlytics with redacted output (spec §1.2 P14). Bound only in builds with Firebase. */
class CrashlyticsReporter : CrashReporter {
    private val crashlytics: FirebaseCrashlytics get() = FirebaseCrashlytics.getInstance()

    override fun log(message: String) = crashlytics.log(Redactor.redact(message))

    override fun recordNonFatal(error: Throwable) = crashlytics.recordException(RedactedException(error))
}

/** Builds without Firebase: redacted Logcat only. */
class LogcatReporter : CrashReporter {
    override fun log(message: String) {
        Log.i(TAG, Redactor.redact(message))
    }

    override fun recordNonFatal(error: Throwable) {
        Log.w(TAG, RedactedException(error))
    }

    private companion object {
        const val TAG = "BinanceDemo"
    }
}
