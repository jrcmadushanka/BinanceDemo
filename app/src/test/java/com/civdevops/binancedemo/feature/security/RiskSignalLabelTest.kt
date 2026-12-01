package com.civdevops.binancedemo.feature.security

import com.civdevops.binancedemo.domain.security.RiskSignal
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every signal has its own plain-language line in Settings → Security (spec §6.14). */
class RiskSignalLabelTest {
    @Test
    fun everySignal_hasADistinctLabel() {
        val labels = RiskSignal.entries.map { it.label() }

        assertEquals(RiskSignal.entries.size, labels.toSet().size)
    }
}
