package com.civdevops.binancedemo.core.testing.fakes

import com.civdevops.binancedemo.domain.integrity.LedgerReader
import com.civdevops.binancedemo.domain.integrity.LedgerSnapshot
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.profile.Profile
import com.civdevops.binancedemo.domain.session.ThemeMode
import com.civdevops.binancedemo.domain.session.UiSettingsStore
import com.civdevops.binancedemo.domain.testing.InMemoryProfileRepository
import com.civdevops.binancedemo.domain.testing.InMemoryTradeStore
import com.civdevops.binancedemo.domain.trading.PortfolioRepository
import com.civdevops.binancedemo.domain.trading.Trade
import com.civdevops.binancedemo.domain.trading.Wallet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * Portfolio on top of [InMemoryTradeStore]. New profiles get a sealed starting wallet like Room
 * does. It's also the [LedgerReader] for the integrity check.
 */
class InMemoryPortfolio(
    val store: InMemoryTradeStore = InMemoryTradeStore(),
    val profiles: InMemoryProfileRepository = InMemoryProfileRepository(),
) : PortfolioRepository,
    LedgerReader {
    init {
        profiles.onCreate = { profile: Profile -> store.putWallet(Wallet(profile.id, profile.initialUsd, Btc.ZERO, 0)) }
    }

    override fun observeWallet(profileId: String): Flow<Wallet?> = store.observeWallet(profileId)

    override fun observeTrades(profileId: String): Flow<List<Trade>> = store.observeTrades(profileId)

    override suspend fun resetPortfolio(profileId: String): Boolean {
        val profile = profiles.observeProfile(profileId).first() ?: return false
        return store.reset(profileId, profile.initialUsd)
    }

    override suspend fun load(profileId: String): LedgerSnapshot? {
        val profile = profiles.observeProfile(profileId).first() ?: return null
        return store.ledger(profileId, profile.initialUsd)
    }
}

/** [promptShown] is true by default so the notification dialog doesn't cover the other UI tests. */
class InMemoryUiSettings(initial: ThemeMode = ThemeMode.DARK, promptShown: Boolean = true) : UiSettingsStore {
    override val themeMode = MutableStateFlow(initial)

    override suspend fun setThemeMode(mode: ThemeMode) {
        themeMode.value = mode
    }

    override val notificationPromptShown = MutableStateFlow(promptShown)

    override suspend fun setNotificationPromptShown() {
        notificationPromptShown.value = true
    }

    override val riskBannerDismissedVersion = MutableStateFlow<Long?>(null)

    override suspend fun dismissRiskBanner(appVersion: Long) {
        riskBannerDismissedVersion.value = appVersion
    }
}
