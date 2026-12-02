package com.civdevops.binancedemo.data.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM key in the Android Keystore under [alias]. No user auth needed, and it uses StrongBox
 * when the device has it. The key never leaves the secure hardware.
 */
class KeystoreKeyProvider(private val alias: String = DB_WRAP_KEY) : KeyProvider {

    private val keyStore: KeyStore get() = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    override fun hasKey(): Boolean = keyStore.containsAlias(alias)

    override fun wrap(plain: ByteArray): WrappedSecret {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, existingKey() ?: createKey())
        return WrappedSecret(cipher.iv, cipher.doFinal(plain))
    }

    override fun unwrap(secret: WrappedSecret): ByteArray {
        val key = checkNotNull(existingKey()) { "Keystore key is missing" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, secret.iv))
        return cipher.doFinal(secret.ciphertext)
    }

    override fun deleteKey() {
        if (hasKey()) keyStore.deleteEntry(alias)
    }

    private fun existingKey(): SecretKey? = (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun createKey(): SecretKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        try {
            generate(strongBox = true)
        } catch (
            @Suppress("SwallowedException") e: StrongBoxUnavailableException,
        ) {
            generate(strongBox = false)
        }
    } else {
        generate(strongBox = false)
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .apply { if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true) }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    companion object {
        const val DB_WRAP_KEY = "db_wrap_key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val KEY_BITS = 256
    }
}

/** The wrapped passphrase file, kept in `noBackupFilesDir` so it never ends up in a backup. */
class NoBackupSecretFile(private val file: File) : SecretFile {
    override fun read(): ByteArray? = if (file.exists()) file.readBytes() else null

    override fun write(bytes: ByteArray) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes)
        check(tmp.renameTo(file) || (file.delete() && tmp.renameTo(file))) { "could not store the key file" }
    }

    override fun delete() {
        file.delete()
    }

    companion object {
        const val NAME = "db.key.enc"
    }
}

/** Random bytes from `SecureRandom` for the passphrase. */
fun secureRandomBytes(size: Int): ByteArray = ByteArray(size).also { SecureRandom().nextBytes(it) }
