package com.civdevops.binancedemo.domain.session

import kotlinx.coroutines.flow.Flow

/** Settings → Theme (spec §6.9). Dark is the default (spec §10). */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

interface UiSettingsStore {
    val themeMode: Flow<ThemeMode>

    suspend fun setThemeMode(mode: ThemeMode)
}
