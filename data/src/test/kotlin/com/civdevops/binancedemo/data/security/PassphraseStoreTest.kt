package com.civdevops.binancedemo.data.security

import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §6.12 unit tests: wrap/unwrap through a fake KeyProvider; the array is zeroed after use. */
class PassphraseStoreTest {

    /** Real AES-GCM in software, standing in for the Keystore. */
    private class SoftwareKeyProvider : KeyProvider {
        var key: SecretKey? = null

        override fun hasKey() = key != null

        override fun wrap(plain: ByteArray): WrappedSecret {
            val k = key ?: KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, k) }
            return WrappedSecret(cipher.iv, cipher.doFinal(plain))
        }

        override fun unwrap(secret: WrappedSecret): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key), GCMParameterSpec(128, secret.iv))
            return cipher.doFinal(secret.ciphertext)
        }

        override fun deleteKey() {
            key = null
        }
    }

    private class MemoryFile : SecretFile {
        var bytes: ByteArray? = null

        override fun read() = bytes?.copyOf()

        override fun write(bytes: ByteArray) {
            this.bytes = bytes.copyOf()
        }

        override fun delete() {
            bytes = null
        }
    }

    private val keys = SoftwareKeyProvider()
    private val file = MemoryFile()
    private var generated = 0
    private val store = PassphraseStore(keys, file) { size ->
        generated++
        ByteArray(size) { (it + 1).toByte() }
    }

    private fun ready(result: Passphrase) = (result as Passphrase.Ready).bytes

    @Test
    fun theFirstLaunch_makesA32BytePassphrase_andStoresItOnlyWrapped() {
        val passphrase = ready(store.load(databaseExists = false))

        assertEquals(32, passphrase.size)
        assertEquals(1, generated)
        assertTrue(keys.hasKey())
        val stored = checkNotNull(file.bytes)
        assertFalse(
            "the plain passphrase is not in the file",
            stored.toList().windowed(32).any {
                it ==
                    passphrase.toList()
            },
        )
    }

    @Test
    fun laterLaunches_unwrapTheSamePassphrase() {
        val first = ready(store.load(databaseExists = false)).copyOf()

        val again = ready(store.load(databaseExists = true))

        assertArrayEquals(first, again)
        assertEquals("never regenerated", 1, generated)
    }

    @Test
    fun aMissingKeyFile_withADatabase_isUnavailable_andNothingIsRegenerated() {
        assertEquals(
            Passphrase.Unavailable(Passphrase.Reason.KEY_FILE_MISSING),
            store.load(databaseExists = true),
        )
        assertEquals(0, generated)
        assertNull(file.bytes)
    }

    @Test
    fun aLostKeystoreKey_isUnavailable() {
        store.load(databaseExists = false)
        keys.deleteKey()

        assertEquals(Passphrase.Unavailable(Passphrase.Reason.UNWRAP_FAILED), store.load(databaseExists = true))
    }

    @Test
    fun aDifferentKey_orADamagedFile_isUnavailable() {
        store.load(databaseExists = false)
        keys.key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertEquals(Passphrase.Unavailable(Passphrase.Reason.UNWRAP_FAILED), store.load(databaseExists = true))

        listOf(byteArrayOf(), byteArrayOf(9, 12), byteArrayOf(1, 40, 1, 2), byteArrayOf(1, 0, 5)).forEach {
            file.bytes = it
            assertEquals(
                it.toList().toString(),
                Passphrase.Unavailable(Passphrase.Reason.UNWRAP_FAILED),
                store.load(true),
            )
        }
    }

    @Test
    fun withRawKey_givesSqlCipherTheRawKeyForm_andZeroesItAfterwards() {
        var seen: ByteArray? = null
        var text = ""

        store.withRawKey(databaseExists = false) { key ->
            seen = key
            text = String(key, Charsets.US_ASCII)
        }

        assertEquals("x'" + (1..32).joinToString("") { "%02x".format(it) } + "'", text)
        assertTrue("zeroed after use", checkNotNull(seen).all { it == 0.toByte() })
    }

    @Test
    fun withRawKey_zeroesTheKey_evenWhenOpeningFails() {
        var seen: ByteArray? = null

        val failure = runCatching {
            store.withRawKey(databaseExists = false) { key ->
                seen = key
                error("wrong key")
            }
        }.exceptionOrNull()

        assertEquals("wrong key", failure?.message)
        assertTrue(checkNotNull(seen).all { it == 0.toByte() })
    }

    @Test
    fun withRawKey_reportsAnUnavailableKey_withoutCallingTheBlock() {
        var called = false

        val failure = runCatching { store.withRawKey(databaseExists = true) { called = true } }.exceptionOrNull()

        assertEquals(Passphrase.Reason.KEY_FILE_MISSING, (failure as PassphraseUnavailableException).reason)
        assertFalse(called)
    }

    @Test
    fun reset_forgetsTheKeyAndTheFile_soTheNextLoadStartsOver() {
        store.load(databaseExists = false)

        store.reset()

        assertNull(file.bytes)
        assertFalse(keys.hasKey())
        assertTrue(store.load(databaseExists = false) is Passphrase.Ready)
        assertEquals(2, generated)
    }

    @Test
    fun rawKey_encodesEveryByteAsTwoLowercaseHexDigits() {
        val key = PassphraseStore.rawKey(byteArrayOf(0, 15, 16, -1))

        assertEquals("x'000f10ff'", String(key, Charsets.US_ASCII))
    }
}
