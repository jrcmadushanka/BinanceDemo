package com.civdevops.binancedemo.domain.session

import kotlinx.coroutines.flow.Flow

/** Settings → Theme (spec §6.9). Dark is the default (spec §10). */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

interface UiSettingsStore {
    val themeMode: Flow<ThemeMode>

    suspend fun setThemeMode(mode: ThemeMode)

    /** Whether the notification explanation was shown after the first sign-in (spec §6.10). */
    val notificationPromptShown: Flow<Boolean>

    suspend fun setNotificationPromptShown()

    /** The app version whose device risk banner the user dismissed (spec §6.14), or null. */
    val riskBannerDismissedVersion: Flow<Long?>

    suspend fun dismissRiskBanner(appVersion: Long)
}
