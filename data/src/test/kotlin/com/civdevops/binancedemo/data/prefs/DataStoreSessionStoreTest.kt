package com.civdevops.binancedemo.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.civdevops.binancedemo.domain.session.ThemeMode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreSessionStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()

    /** A fresh DataStore on the same file, like a new process (see MarketStateStoresTest for OkioStorage). */
    private fun openStore(): DataStore<Preferences> {
        scopes.forEach { it.cancel() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes += it }
        val storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
            File(folder.root, "session.preferences_pb").absolutePath.toPath()
        }
        return DataStoreFactory.create(storage = storage, scope = scope)
    }

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    @Test
    fun theSession_survivesARestart_andSignOutKeepsTheDemoId() = runBlocking {
        val store = DataStoreSessionStore(openStore())
        assertNull(store.activeProfileId.first())
        assertNull(store.demoProfileId())

        store.setDemoProfileId("demo-1")
        store.setActiveProfileId("demo-1")

        val reopened = DataStoreSessionStore(openStore())
        assertEquals("demo-1", reopened.activeProfileId.first())

        reopened.setActiveProfileId(null)
        assertNull(reopened.activeProfileId.first())
        assertEquals("demo-1", reopened.demoProfileId())
    }

    @Test
    fun theTheme_defaultsToDark_andRoundTrips() = runBlocking {
        val store = DataStoreSessionStore(openStore())
        assertEquals(ThemeMode.DARK, store.themeMode.first())

        store.setThemeMode(ThemeMode.LIGHT)

        assertEquals(ThemeMode.LIGHT, DataStoreSessionStore(openStore()).themeMode.first())
    }

    @Test
    fun anUnknownStoredTheme_fallsBackToDark() = runBlocking {
        val raw = openStore()
        raw.edit { it[stringPreferencesKey("theme_mode")] = "NEON" }

        assertEquals(ThemeMode.DARK, DataStoreSessionStore(raw).themeMode.first())
    }
}
