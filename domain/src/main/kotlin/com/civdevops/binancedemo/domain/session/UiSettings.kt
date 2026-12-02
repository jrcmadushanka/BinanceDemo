package com.civdevops.binancedemo.domain.session

import kotlinx.coroutines.flow.Flow

/** Theme setting. Dark by default. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

interface UiSettingsStore {
    val themeMode: Flow<ThemeMode>

    suspend fun setThemeMode(mode: ThemeMode)

    /** Whether we already showed the notification explainer after the first sign in. */
    val notificationPromptShown: Flow<Boolean>

    suspend fun setNotificationPromptShown()

    /** App version where the user dismissed the device risk banner, or null. */
    val riskBannerDismissedVersion: Flow<Long?>

    suspend fun dismissRiskBanner(appVersion: Long)
}
