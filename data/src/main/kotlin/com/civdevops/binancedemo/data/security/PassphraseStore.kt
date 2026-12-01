package com.civdevops.binancedemo.data.security

/** A secret encrypted by a hardware-backed key: the GCM nonce and the ciphertext (with its tag). */
class WrappedSecret(val iv: ByteArray, val ciphertext: ByteArray)

/**
 * Wraps and unwraps small secrets with a Keystore key that never leaves secure hardware (spec §6.12).
 * The key needs no user authentication, so the splash and background work can open the database.
 */
interface KeyProvider {
    fun hasKey(): Boolean

    /** Creates the key if it does not exist yet. */
    fun wrap(plain: ByteArray): WrappedSecret

    /** Throws if the key is missing or the secret does not authenticate. */
    fun unwrap(secret: WrappedSecret): ByteArray

    fun deleteKey()
}

/** Where the wrapped passphrase lives (`noBackupFilesDir/db.key.enc`). */
interface SecretFile {
    fun read(): ByteArray?

    fun write(bytes: ByteArray)

    fun delete()
}

/** The database passphrase cannot be recovered on this device. */
class PassphraseUnavailableException(val reason: Passphrase.Reason) : Exception(reason.name)

sealed interface Passphrase {
    /** The raw passphrase. The caller zeroes [bytes] once the database is open. */
    class Ready(val bytes: ByteArray) : Passphrase

    data class Unavailable(val reason: Reason) : Passphrase

    enum class Reason {
        /** The key file is gone but a database exists: it can never be opened again. */
        KEY_FILE_MISSING,

        /** The Keystore key is missing or invalid, or the file is damaged. */
        UNWRAP_FAILED,
    }
}

/**
 * The database passphrase (spec §6.12): 32 random bytes made on first launch, wrapped by
 * [KeyProvider], stored as `[version][iv length][iv][ciphertext]`. It is never a `String` and is
 * never logged. A database with no usable key is reported, never silently replaced.
 */
class PassphraseStore(
    private val keys: KeyProvider,
    private val file: SecretFile,
    private val random: (Int) -> ByteArray,
) {
    /** [databaseExists]: whether an encrypted database file is already on disk. */
    fun load(databaseExists: Boolean): Passphrase {
        val stored = file.read()
        return when {
            stored != null -> unwrap(stored)
            databaseExists -> Passphrase.Unavailable(Passphrase.Reason.KEY_FILE_MISSING)
            else -> create()
        }
    }

    /**
     * Runs [block] with the passphrase in SQLCipher's raw-key form, then zeroes the passphrase and
     * the key whatever happens. Throws [PassphraseUnavailableException] when there is no usable key.
     */
    fun <T> withRawKey(databaseExists: Boolean, block: (ByteArray) -> T): T {
        val passphrase = when (val loaded = load(databaseExists)) {
            is Passphrase.Ready -> loaded.bytes
            is Passphrase.Unavailable -> throw PassphraseUnavailableException(loaded.reason)
        }
        val key = rawKey(passphrase)
        passphrase.fill(0)
        return try {
            block(key)
        } finally {
            key.fill(0)
        }
    }

    /** "Start fresh": forget the key and the wrapped passphrase. The caller deletes the database. */
    fun reset() {
        file.delete()
        keys.deleteKey()
    }

    private fun create(): Passphrase {
        val passphrase = random(PASSPHRASE_BYTES)
        val wrapped = keys.wrap(passphrase)
        file.write(encode(wrapped))
        return Passphrase.Ready(passphrase)
    }

    private fun unwrap(stored: ByteArray): Passphrase = try {
        val secret = decode(stored) ?: return Passphrase.Unavailable(Passphrase.Reason.UNWRAP_FAILED)
        val passphrase = keys.unwrap(secret)
        if (passphrase.size == PASSPHRASE_BYTES) {
            Passphrase.Ready(passphrase)
        } else {
            passphrase.fill(0)
            Passphrase.Unavailable(Passphrase.Reason.UNWRAP_FAILED)
        }
    } catch (
        @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception,
    ) {
        // Keystore failures come as several unrelated exception types; all mean "cannot decrypt".
        Passphrase.Unavailable(Passphrase.Reason.UNWRAP_FAILED)
    }

    private fun encode(secret: WrappedSecret): ByteArray =
        byteArrayOf(FORMAT_VERSION, secret.iv.size.toByte()) + secret.iv + secret.ciphertext

    private fun decode(bytes: ByteArray): WrappedSecret? {
        if (bytes.size < 2 || bytes[0] != FORMAT_VERSION) return null
        val ivLength = bytes[1].toInt()
        val valid = ivLength in 1..MAX_IV_BYTES && bytes.size > 2 + ivLength
        return if (valid) {
            WrappedSecret(bytes.copyOfRange(2, 2 + ivLength), bytes.copyOfRange(2 + ivLength, bytes.size))
        } else {
            null
        }
    }

    companion object {
        const val PASSPHRASE_BYTES = 32
        private const val FORMAT_VERSION: Byte = 1
        private const val MAX_IV_BYTES = 32

        /**
         * SQLCipher's raw-key form, `x'<64 hex digits>'`, as bytes. A random 256-bit key needs no key
         * derivation, so this skips the KDF and keeps cold start fast. The caller zeroes both arrays.
         */
        fun rawKey(passphrase: ByteArray): ByteArray {
            // x ' <two hex digits per byte> '
            val out = ByteArray(PREFIX.size + passphrase.size * 2 + 1)
            PREFIX.copyInto(out)
            passphrase.forEachIndexed { i, byte ->
                val value = byte.toInt() and BYTE_MASK
                out[PREFIX.size + i * 2] = HEX[value ushr NIBBLE_BITS].code.toByte()
                out[PREFIX.size + i * 2 + 1] = HEX[value and NIBBLE_MASK].code.toByte()
            }
            out[out.size - 1] = QUOTE
            return out
        }

        private const val HEX = "0123456789abcdef"
        private const val QUOTE = '\''.code.toByte()
        private val PREFIX = byteArrayOf('x'.code.toByte(), QUOTE)
        private const val BYTE_MASK = 0xFF
        private const val NIBBLE_MASK = 0x0F
        private const val NIBBLE_BITS = 4
    }
}
