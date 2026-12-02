package com.civdevops.binancedemo.data.crash

import android.util.Log
import com.civdevops.binancedemo.domain.diagnostics.CrashReporter
import com.civdevops.binancedemo.domain.diagnostics.Redactor
import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Copy of [original] with the messages redacted all the way down the cause chain, but the same
 * stack traces. Crash reports still show the exception type and where it happened, just no amounts,
 * emails or tokens.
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

/** Crashlytics with redacted output. Only used in builds with Firebase. */
class CrashlyticsReporter : CrashReporter {
    private val crashlytics: FirebaseCrashlytics get() = FirebaseCrashlytics.getInstance()

    override fun log(message: String) = crashlytics.log(Redactor.redact(message))

    override fun recordNonFatal(error: Throwable) = crashlytics.recordException(RedactedException(error))
}

/** No Firebase, so just redacted Logcat. */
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
