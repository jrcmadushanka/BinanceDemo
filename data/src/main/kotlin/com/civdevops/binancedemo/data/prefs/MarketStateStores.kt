package com.civdevops.binancedemo.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import com.civdevops.binancedemo.domain.market.ratelimit.CooldownStore
import com.civdevops.binancedemo.domain.market.ratelimit.PersistedCooldown
import com.civdevops.binancedemo.domain.time.ClockSnapshot
import com.civdevops.binancedemo.domain.time.ClockStore
import kotlinx.coroutines.flow.first

// Both stores use the same plain DataStore ("market_state") since there's no money data in it. Each
// one only uses its own keys.

/** Rate limit cooldown. No keys means the gateway is open. */
class DataStoreCooldownStore(private val dataStore: DataStore<Preferences>) : CooldownStore {

    override suspend fun load(): PersistedCooldown? {
        val prefs = dataStore.data.first()
        val durationMs = prefs[DURATION_MS] ?: return null
        return PersistedCooldown(
            banned = prefs[BANNED] ?: false,
            untilElapsed = prefs[UNTIL_ELAPSED] ?: 0L,
            untilWall = prefs[UNTIL_WALL] ?: 0L,
            durationMs = durationMs,
            probeRequired = prefs[PROBE_REQUIRED] ?: false,
            bootCount = prefs[BOOT_COUNT] ?: 0,
        )
    }

    override suspend fun save(cooldown: PersistedCooldown?) {
        dataStore.edit { prefs ->
            if (cooldown == null) {
                KEYS.forEach { prefs.remove(it) }
            } else {
                prefs[BANNED] = cooldown.banned
                prefs[UNTIL_ELAPSED] = cooldown.untilElapsed
                prefs[UNTIL_WALL] = cooldown.untilWall
                prefs[DURATION_MS] = cooldown.durationMs
                prefs[PROBE_REQUIRED] = cooldown.probeRequired
                prefs[BOOT_COUNT] = cooldown.bootCount
            }
        }
    }

    private companion object {
        val BANNED = booleanPreferencesKey("cooldown_banned")
        val UNTIL_ELAPSED = longPreferencesKey("cooldown_until_elapsed")
        val UNTIL_WALL = longPreferencesKey("cooldown_until_wall")
        val DURATION_MS = longPreferencesKey("cooldown_duration_ms")
        val PROBE_REQUIRED = booleanPreferencesKey("cooldown_probe_required")
        val BOOT_COUNT = intPreferencesKey("cooldown_boot_count")
        val KEYS = listOf(BANNED, UNTIL_ELAPSED, UNTIL_WALL, DURATION_MS, PROBE_REQUIRED, BOOT_COUNT)
    }
}

/** Last [com.civdevops.binancedemo.domain.time.ServerClock] sync. */
class DataStoreClockStore(private val dataStore: DataStore<Preferences>) : ClockStore {

    override suspend fun load(): ClockSnapshot? {
        val prefs = dataStore.data.first()
        // All four keys are written in one edit, so either they all exist or none do.
        val serverTime = prefs[SERVER_TIME] ?: return null
        return ClockSnapshot(
            serverTimeAtReceive = serverTime,
            elapsedAtReceive = prefs[ELAPSED] ?: 0L,
            offsetMs = prefs[OFFSET] ?: 0L,
            bootCount = prefs[BOOT_COUNT] ?: NO_BOOT,
        )
    }

    override suspend fun save(snapshot: ClockSnapshot) {
        dataStore.edit { prefs ->
            prefs[SERVER_TIME] = snapshot.serverTimeAtReceive
            prefs[ELAPSED] = snapshot.elapsedAtReceive
            prefs[OFFSET] = snapshot.offsetMs
            prefs[BOOT_COUNT] = snapshot.bootCount
        }
    }

    private companion object {
        val SERVER_TIME = longPreferencesKey("clock_server_time_at_receive")
        val ELAPSED = longPreferencesKey("clock_elapsed_at_receive")
        val OFFSET = longPreferencesKey("clock_offset_ms")
        val BOOT_COUNT = intPreferencesKey("clock_boot_count")

        /** Never matches a real boot, so a half written entry can't be restored (ServerClock checks this). */
        const val NO_BOOT = -1
    }
}
