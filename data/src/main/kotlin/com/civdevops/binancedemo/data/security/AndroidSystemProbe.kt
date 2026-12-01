package com.civdevops.binancedemo.data.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Debug
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.SecretKeyFactory

/**
 * The Android side of [SystemProbe] (spec §6.14): build properties, file existence and flags. No
 * package queries, no shell commands, no native code. `ro.debuggable` is read through `Build.TYPE`
 * (`userdebug`/`eng` images set it), so no hidden system-property API is used.
 */
class AndroidSystemProbe(context: Context, override val isReleaseBuild: Boolean) : SystemProbe {

    private val appInfoFlags = context.applicationInfo.flags

    override fun fileExists(path: String): Boolean = File(path).exists()

    override val buildTags: String? get() = Build.TAGS
    override val buildType: String? get() = Build.TYPE
    override val fingerprint: String get() = Build.FINGERPRINT.orEmpty()
    override val model: String get() = Build.MODEL.orEmpty()
    override val hardware: String get() = Build.HARDWARE.orEmpty()
    override val product: String get() = Build.PRODUCT.orEmpty()
    override val appDebuggable: Boolean get() = appInfoFlags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    override val debuggerConnected: Boolean get() = Debug.isDebuggerConnected()

    /** From the database wrapping key's [KeyInfo]; null if that key does not exist yet. */
    override val keysHardwareBacked: Boolean?
        get() = try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val key = (keyStore.getEntry(KeystoreKeyProvider.DB_WRAP_KEY, null) as? KeyStore.SecretKeyEntry)?.secretKey
            key?.let {
                val info = SecretKeyFactory.getInstance(it.algorithm, ANDROID_KEYSTORE)
                    .getKeySpec(it, KeyInfo::class.java) as KeyInfo
                hardwareBacked(info)
            }
        } catch (@Suppress("SwallowedException") e: GeneralSecurityException) {
            null
        }

    private fun hardwareBacked(info: KeyInfo): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        info.securityLevel != KeyProperties.SECURITY_LEVEL_SOFTWARE &&
            info.securityLevel != KeyProperties.SECURITY_LEVEL_UNKNOWN
    } else {
        @Suppress("DEPRECATION")
        info.isInsideSecureHardware
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
