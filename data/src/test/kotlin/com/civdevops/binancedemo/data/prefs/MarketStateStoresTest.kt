package com.civdevops.binancedemo.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import com.civdevops.binancedemo.domain.market.ratelimit.PersistedCooldown
import com.civdevops.binancedemo.domain.time.ClockSnapshot
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Spec §7.4 and §11.2 persistence 5: the cooldown and the clock sync survive a restart. */
class MarketStateStoresTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()

    /** A fresh DataStore on the same file, like a new process. The previous one is shut down first. */
    private fun openStore(): DataStore<Preferences> {
        scopes.forEach { it.cancel() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }
        // OkioStorage replaces the file atomically on every host. The Android FileStorage used in
        // production renames with File.renameTo, which fails over an existing file on a Windows host.
        val storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
            File(folder.root, "market_state.preferences_pb").absolutePath.toPath()
        }
        return DataStoreFactory.create(storage = storage, scope = scope)
    }

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    private val cooldown = PersistedCooldown(
        banned = true,
        untilElapsed = 120_000L,
        untilWall = 1_764_500_120_000L,
        durationMs = 120_000L,
        probeRequired = false,
        bootCount = 7,
    )

    @Test
    fun cooldown_isAbsentUntilSaved() = runBlocking {
        assertNull(DataStoreCooldownStore(openStore()).load())
    }

    @Test
    fun cooldown_survivesARestart() = runBlocking {
        DataStoreCooldownStore(openStore()).save(cooldown)

        assertEquals(cooldown, DataStoreCooldownStore(openStore()).load())
    }

    @Test
    fun cooldown_probeFlagRoundTrips() = runBlocking {
        val probe = cooldown.copy(banned = false, untilElapsed = 0, untilWall = 0, probeRequired = true)
        DataStoreCooldownStore(openStore()).save(probe)

        assertEquals(probe, DataStoreCooldownStore(openStore()).load())
    }

    @Test
    fun savingNull_clearsTheCooldown_butNotTheClock() = runBlocking {
        val store = openStore()
        val snapshot = ClockSnapshot(1_000_100L, 700L, 1_100L, 7)
        DataStoreClockStore(store).save(snapshot)
        DataStoreCooldownStore(store).save(cooldown)

        DataStoreCooldownStore(store).save(null)

        assertNull(DataStoreCooldownStore(store).load())
        assertEquals(snapshot, DataStoreClockStore(store).load())
    }

    @Test
    fun clock_isAbsentUntilSaved_thenSurvivesARestart() = runBlocking {
        assertNull(DataStoreClockStore(openStore()).load())
        val snapshot = ClockSnapshot(1_000_100L, 700L, -1_100L, 7)

        DataStoreClockStore(openStore()).save(snapshot)

        assertEquals(snapshot, DataStoreClockStore(openStore()).load())
    }
}
