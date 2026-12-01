package com.civdevops.binancedemo.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.civdevops.binancedemo.data.push.PushRegistrationStore
import com.civdevops.binancedemo.domain.session.SessionStore
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Session and UI preferences in their own DataStore file (spec §6.2, §6.9). Profile ids are not
 * secret; balances and trades never live here.
 */
class DataStoreSessionStore(private val store: DataStore<Preferences>) :
    SessionStore,
    UiSettingsStore,
    PushRegistrationStore {

    override val activeProfileId: Flow<String?> = store.data.map { it[ACTIVE] }.distinctUntilChanged()

    override suspend fun setActiveProfileId(profileId: String?) {
        store.edit { if (profileId == null) it.remove(ACTIVE) else it[ACTIVE] = profileId }
    }

    override suspend fun demoProfileId(): String? = store.data.first()[DEMO]

    override suspend fun setDemoProfileId(profileId: String) {
        store.edit { it[DEMO] = profileId }
    }

    /** An unknown stored value falls back to the default (dark). */
    override val themeMode: Flow<ThemeMode> = store.data
        .map { prefs -> ThemeMode.entries.firstOrNull { it.name == prefs[THEME] } ?: ThemeMode.DARK }
        .distinctUntilChanged()

    override suspend fun setThemeMode(mode: ThemeMode) {
        store.edit { it[THEME] = mode.name }
    }

    override val notificationPromptShown: Flow<Boolean> =
        store.data.map { it[NOTIFICATION_PROMPT] == true }.distinctUntilChanged()

    override suspend fun setNotificationPromptShown() {
        store.edit { it[NOTIFICATION_PROMPT] = true }
    }

    override val riskBannerDismissedVersion: Flow<Long?> =
        store.data.map { it[RISK_BANNER_DISMISSED] }.distinctUntilChanged()

    override suspend fun dismissRiskBanner(appVersion: Long) {
        store.edit { it[RISK_BANNER_DISMISSED] = appVersion }
    }

    override suspend fun saveRegistrationId(id: String?) {
        store.edit { if (id == null) it.remove(FCM_REGISTRATION) else it[FCM_REGISTRATION] = id }
    }

    private companion object {
        val NOTIFICATION_PROMPT = booleanPreferencesKey("notification_prompt_shown")
        val FCM_REGISTRATION = stringPreferencesKey("fcm_installation_id")
        val ACTIVE = stringPreferencesKey("active_profile_id")
        val DEMO = stringPreferencesKey("demo_profile_id")
        val THEME = stringPreferencesKey("theme_mode")
        val RISK_BANNER_DISMISSED = longPreferencesKey("risk_banner_dismissed_version")
    }
}
