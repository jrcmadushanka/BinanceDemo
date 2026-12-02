package com.civdevops.binancedemo.data.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import com.civdevops.binancedemo.domain.integrity.MacProvider
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * Keystore HMAC-SHA256 key per profile, `ledger_mac_<profileId>`. No user auth so a trade never has
 * to wait for a prompt, and StrongBox is used when available. The key never leaves the secure
 * hardware. If the key is missing or broken we return a null MAC and the sealer reports
 * `KEY_MISSING`.
 */
class KeystoreMacProvider : MacProvider {

    private val keyStore: KeyStore get() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override fun ensureKey(profileId: String) {
        if (key(profileId) == null) createKey(alias(profileId))
    }

    override fun mac(profileId: String, data: ByteArray): ByteArray? {
        val key = key(profileId) ?: return null
        return try {
            Mac.getInstance(ALGORITHM).run {
                init(key)
                doFinal(data)
            }
        } catch (@Suppress("SwallowedException") e: GeneralSecurityException) {
            // If the Keystore can't use the key anymore (e.g. it was invalidated) we treat it as
            // lost.
            null
        }
    }

    private fun key(profileId: String): SecretKey? = try {
        (keyStore.getEntry(alias(profileId), null) as? KeyStore.SecretKeyEntry)?.secretKey
    } catch (@Suppress("SwallowedException") e: GeneralSecurityException) {
        null
    }

    private fun createKey(alias: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                generate(alias, strongBox = true)
            } catch (@Suppress("SwallowedException") e: StrongBoxUnavailableException) {
                generate(alias, strongBox = false)
            }
        } else {
            generate(alias, strongBox = false)
        }
    }

    private fun generate(alias: String, strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .apply { if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true) }
            .build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ALGORITHM = "HmacSHA256"

        fun alias(profileId: String) = "ledger_mac_$profileId"
    }
}
