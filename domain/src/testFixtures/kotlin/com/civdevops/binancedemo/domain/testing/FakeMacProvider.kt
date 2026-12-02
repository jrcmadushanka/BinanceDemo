package com.civdevops.binancedemo.domain.testing

import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.integrity.IntegritySealer
import com.civdevops.binancedemo.domain.integrity.LedgerReader
import com.civdevops.binancedemo.domain.integrity.MacProvider

/**
 * Fake keyed hash for tests, not a real MAC. Every profile has a key by default so two instances
 * agree until one calls [loseKey]. It's 64-bit FNV-1a run twice with different seeds, which is
 * enough for any edited field to change the output.
 */
class FakeMacProvider : MacProvider {
    private val generations = mutableMapOf<String, Int>()
    private val lost = mutableSetOf<String>()

    /** How many MACs were computed, to check the order path isn't doing extra work. */
    var calls: Int = 0
        private set

    /** A lost key comes back as a new one, so old MACs stop matching. */
    override fun ensureKey(profileId: String) {
        if (lost.remove(profileId)) generations[profileId] = (generations[profileId] ?: 0) + 1
    }

    /** Like clearing app data or wiping the Keystore. */
    fun loseKey(profileId: String) {
        lost += profileId
    }

    override fun mac(profileId: String, data: ByteArray): ByteArray? {
        if (profileId in lost) return null
        calls++
        val key = "$profileId#${generations[profileId] ?: 0}".encodeToByteArray()
        return fnv(SEED_A, key, data) + fnv(SEED_B, key, data)
    }

    private fun fnv(seed: Long, key: ByteArray, data: ByteArray): ByteArray {
        var h = seed
        for (b in key + 0 + data) {
            h = (h xor (b.toLong() and BYTE_MASK)) * PRIME
        }
        return ByteArray(Long.SIZE_BYTES) { i -> (h ushr (i * Byte.SIZE_BITS)).toByte() }
    }

    private companion object {
        const val SEED_A = -0x340d631b7bdddcdbL
        const val SEED_B = 0x1234_5678_9abc_def0L
        const val PRIME = 0x100000001b3L
        const val BYTE_MASK = 0xFFL
    }
}

fun testSealer(macs: MacProvider = FakeMacProvider()): IntegritySealer = IntegritySealer(macs)

/** Monitor with nothing to verify, for tests that only care about the lock state. */
fun testMonitor(sealer: IntegritySealer = testSealer(), reader: LedgerReader = LedgerReader { null }) =
    IntegrityMonitor(reader, sealer)
