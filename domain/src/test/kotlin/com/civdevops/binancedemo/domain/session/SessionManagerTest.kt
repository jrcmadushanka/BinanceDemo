package com.civdevops.binancedemo.domain.session

import com.civdevops.binancedemo.domain.auth.AuthUser
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.profile.ProfileType
import com.civdevops.binancedemo.domain.testing.FakeAuthRepository
import com.civdevops.binancedemo.domain.testing.FakeClock
import com.civdevops.binancedemo.domain.testing.InMemoryProfileRepository
import com.civdevops.binancedemo.domain.testing.InMemorySessionStore
import com.civdevops.binancedemo.domain.testing.SequentialIdGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionManagerTest {

    private val store = InMemorySessionStore()
    private val profiles = InMemoryProfileRepository()
    private val config = StaticConfigRepository()
    private val clock = FakeClock()
    private val auth = FakeAuthRepository()
    private val session = SessionManager(store, profiles, config, SequentialIdGenerator("u"), clock, auth)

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

        val fresh = SessionManager(InMemorySessionStore(), profiles, config, SequentialIdGenerator("v"), clock, auth)
        assertEquals(Usd.parse("1000.00"), fresh.startDemo().initialUsd)
        assertEquals(Usd.parse("10000.00"), profiles.all.getValue(first.id).initialUsd)
    }

    @Test
    fun restore_returnsTheLastSignedInProfile_orNull() = runTest {
        assertNull(session.restore())

        val profile = session.startDemo()

        assertEquals(profile, SessionManager(store, profiles, config, SequentialIdGenerator(), clock, auth).restore())
    }

    @Test
    fun aDemoIdWhoseProfileIsGone_createsANewOne() = runTest {
        store.setDemoProfileId("demo-missing")

        assertEquals("demo-u-1", session.startDemo().id)
    }

    private val alice = AuthUser("uid-alice", ProfileType.EMAIL, "alice@example.com", null, false)

    @Test
    fun anAccountSignIn_usesTheUidAsTheProfileId_andFundsItFromConfig() = runTest {
        config.update(AppConfig(initialDemoCredit = Usd.parse("2500.00")))

        val profile = session.startAccount(alice)

        assertEquals("uid-alice", profile.id)
        assertEquals(ProfileType.EMAIL, profile.type)
        assertEquals("alice@example.com", profile.displayName)
        assertEquals(Usd.parse("2500.00"), profile.initialUsd)
        assertEquals(clock.wallMillis, profile.createdAt)
        assertEquals(profile, session.activeProfile.first())
    }

    @Test
    fun aReturningAccount_keepsItsProfile_andItsOriginalCredit() = runTest {
        val first = session.startAccount(alice)
        session.signOut()
        config.update(AppConfig(initialDemoCredit = Usd.parse("1000.00")))

        val again = session.startAccount(alice.copy(displayName = "Alice"))

        assertEquals(first, again)
        assertEquals(1, profiles.all.size)
    }

    @Test
    fun theDisplayName_prefersTheProviderName_thenTheEmail_thenAGenericName() = runTest {
        assertEquals("Ann", session.startAccount(alice.copy(uid = "a", displayName = "Ann")).displayName)
        assertEquals("alice@example.com", session.startAccount(alice.copy(uid = "b", displayName = " ")).displayName)
        assertEquals(
            SessionManager.ACCOUNT_NAME,
            session.startAccount(alice.copy(uid = "c", email = null, displayName = null)).displayName,
        )
    }

    @Test
    fun accountsAndTheDemo_areSeparateProfiles() = runTest {
        val demo = session.startDemo()
        val account = session.startAccount(alice)
        val google = session.startAccount(AuthUser("uid-g", ProfileType.GOOGLE, "g@gmail.com", "G", true))

        assertEquals(3, setOf(demo.id, account.id, google.id).size)
        assertEquals(ProfileType.GOOGLE, google.type)
    }

    @Test
    fun restore_keepsAnAccountProfile_whileTheProviderHasThatAccount() = runTest {
        val profile = session.startAccount(alice)
        auth.setCurrent(alice)

        assertEquals(profile, session.restore())
    }

    @Test
    fun restore_endsTheSession_whenTheProviderNoLongerHasTheAccount() = runTest {
        session.startAccount(alice)
        auth.setCurrent(null)

        assertNull(session.restore())
        assertNull("the stale session is cleared", store.activeNow)
        assertEquals("the profile's data stays on the device", 1, profiles.all.size)
    }

    @Test
    fun restore_endsTheSession_whenTheProviderHasADifferentAccount() = runTest {
        session.startAccount(alice)
        auth.setCurrent(alice.copy(uid = "uid-bob"))

        assertNull(session.restore())
    }

    @Test
    fun restore_neverAsksTheProvider_aboutTheDemoProfile() = runTest {
        val demo = session.startDemo()
        auth.setCurrent(null)

        assertEquals(demo, session.restore())
    }

    @Test
    fun signingOutOfAnAccount_alsoSignsOutOfTheProvider() = runTest {
        session.startAccount(alice)

        session.signOut()

        assertNull(store.activeNow)
        assertEquals(1, auth.signOuts)
    }

    @Test
    fun signingOutOfTheDemo_neverCallsTheProvider() = runTest {
        session.startDemo()

        session.signOut()

        assertEquals(0, auth.signOuts)
        assertTrue(auth.calls.isEmpty())
    }
}
