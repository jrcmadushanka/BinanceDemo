package com.civdevops.binancedemo.data.security

/** A secret encrypted with a hardware key: the GCM nonce and the ciphertext (tag included). */
class WrappedSecret(val iv: ByteArray, val ciphertext: ByteArray)

/**
 * Encrypts and decrypts small secrets with a Keystore key that never leaves secure hardware. The
 * key doesn't need user auth, so the splash and background work can still open the database.
 */
interface KeyProvider {
    fun hasKey(): Boolean

    /** Creates the key first if it doesn't exist. */
    fun wrap(plain: ByteArray): WrappedSecret

    /** Throws if the key is missing or the secret fails authentication. */
    fun unwrap(secret: WrappedSecret): ByteArray

    fun deleteKey()
}

/** Where the wrapped passphrase is stored (`noBackupFilesDir/db.key.enc`). */
interface SecretFile {
    fun read(): ByteArray?

    fun write(bytes: ByteArray)

    fun delete()
}

/** We can't get the database passphrase back on this device. */
class PassphraseUnavailableException(val reason: Passphrase.Reason) : Exception(reason.name)

sealed interface Passphrase {
    /** The raw passphrase. Whoever calls this has to zero [bytes] after opening the database. */
    class Ready(val bytes: ByteArray) : Passphrase

    data class Unavailable(val reason: Reason) : Passphrase

    enum class Reason {
        /** Key file is gone but there's a database, so it can never be opened again. */
        KEY_FILE_MISSING,

        /** Keystore key is missing or invalid, or the file is damaged. */
        UNWRAP_FAILED,
    }
}

/**
 * The database passphrase: 32 random bytes made on first launch, wrapped with [KeyProvider] and
 * saved as `[version][iv length][iv][ciphertext]`. It's never a `String` and never logged. If
 * there's a database but no usable key we report it, we never quietly make a new one.
 */
class PassphraseStore(
    private val keys: KeyProvider,
    private val file: SecretFile,
    private val random: (Int) -> ByteArray,
) {
    /** [databaseExists] is whether there's already an encrypted database file on disk. */
    fun load(databaseExists: Boolean): Passphrase {
        val stored = file.read()
        return when {
            stored != null -> unwrap(stored)
            databaseExists -> Passphrase.Unavailable(Passphrase.Reason.KEY_FILE_MISSING)
            else -> create()
        }
    }

    /**
     * Runs [block] with the passphrase in SQLCipher's raw key format, then zeroes the passphrase
     * and key no matter what. Throws [PassphraseUnavailableException] if there's no usable key.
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

    /** For "Start fresh": forget the key and the wrapped passphrase. The caller deletes the database. */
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
        // The Keystore throws a bunch of different exception types here, they all mean "can't
        // decrypt".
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
         * SQLCipher raw key format, `x'<64 hex digits>'`, as bytes. Since the key is already 256
         * random bits we don't need key derivation, so this skips the KDF and keeps startup fast.
         * Caller zeroes both arrays.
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
