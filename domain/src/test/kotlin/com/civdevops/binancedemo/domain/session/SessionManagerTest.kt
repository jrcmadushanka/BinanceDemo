package com.civdevops.binancedemo.domain.session

import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.InMemoryProfileRepository
import com.civdevops.binancedemo.domain.testing.InMemorySessionStore
import com.civdevops.binancedemo.domain.testing.SequentialIdGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionManagerTest {

    private val store = InMemorySessionStore()
    private val profiles = InMemoryProfileRepository()
    private val config = StaticConfigRepository()
    private val clock = FakeClock()
    private val session = SessionManager(store, profiles, config, SequentialIdGenerator("u"), clock)

    @Test
    fun theFirstDemoSignIn_createsAFundedDemoProfile_andSignsIn() = runTest {
        val profile = session.startDemo()

        assertEquals("demo-u-1", profile.id)
        assertEquals(ProfileType.DEMO, profile.type)
        assertEquals(Usd.parse("10000.00"), profile.initialUsd)
        assertEquals(clock.wallMillis, profile.createdAt)
        assertEquals(profile, session.activeProfile.first())
        assertEquals(1, profiles.all.size)
    }

    @Test
    fun theDemoProfile_isReused_afterSignOut() = runTest {
        val first = session.startDemo()
        session.signOut()
        assertNull(session.activeProfile.first())

        val again = session.startDemo()

        assertEquals(first, again)
        assertEquals("never a second demo profile", 1, profiles.all.size)
    }

    @Test
    fun aCreditChange_onlyAffectsProfilesCreatedAfterwards() = runTest {
        val first = session.startDemo()
        config.update(AppConfig(initialDemoCredit = Usd.parse("1000.00")))

        assertEquals(Usd.parse("10000.00"), session.startDemo().initialUsd)

        val fresh = SessionManager(InMemorySessionStore(), profiles, config, SequentialIdGenerator("v"), clock)
        assertEquals(Usd.parse("1000.00"), fresh.startDemo().initialUsd)
        assertEquals(Usd.parse("10000.00"), profiles.all.getValue(first.id).initialUsd)
    }

    @Test
    fun restore_returnsTheLastSignedInProfile_orNull() = runTest {
        assertNull(session.restore())

        val profile = session.startDemo()

        assertEquals(profile, SessionManager(store, profiles, config, SequentialIdGenerator(), clock).restore())
    }

    @Test
    fun aDemoIdWhoseProfileIsGone_createsANewOne() = runTest {
        store.setDemoProfileId("demo-missing")

        assertEquals("demo-u-1", session.startDemo().id)
    }
}
