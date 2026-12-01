package com.civdevops.binancedemo.domain.testing

import com.civdevops.binancedemo.domain.integrity.IntegrityMonitor
import com.civdevops.binancedemo.domain.integrity.IntegritySealer
import com.civdevops.binancedemo.domain.integrity.LedgerReader
import com.civdevops.binancedemo.domain.integrity.MacProvider

/**
 * A deterministic keyed hash for tests (not a real MAC). Every profile has a key by default, so two
 * instances agree until one of them calls [loseKey]. 64-bit FNV-1a, run twice with
 * different seeds, is enough to make any edited field change the output.
 */
class FakeMacProvider : MacProvider {
    private val generations = mutableMapOf<String, Int>()
    private val lost = mutableSetOf<String>()

    /** Number of MACs computed, to show the order path does not do extra key work. */
    var calls: Int = 0
        private set

    /** A lost key comes back as a new key, so MACs made under the old one no longer verify. */
    override fun ensureKey(profileId: String) {
        if (lost.remove(profileId)) generations[profileId] = (generations[profileId] ?: 0) + 1
    }

    /** Simulates app data cleared or the Keystore wiped. */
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

/** A sealer over a shared [FakeMacProvider]. */
fun testSealer(macs: MacProvider = FakeMacProvider()): IntegritySealer = IntegritySealer(macs)

/** A monitor that has nothing to verify (for tests that only need the order path's lock state). */
fun testMonitor(sealer: IntegritySealer = testSealer(), reader: LedgerReader = LedgerReader { null }) =
    IntegrityMonitor(reader, sealer)
