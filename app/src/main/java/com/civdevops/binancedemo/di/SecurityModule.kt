package com.civdevops.binancedemo.di

import android.content.Context
import com.civdevops.binancedemo.BuildConfig
import com.civdevops.binancedemo.data.di.IoDispatcher
import com.civdevops.binancedemo.data.security.AndroidSystemProbe
import com.civdevops.binancedemo.data.security.DeviceRiskChecks
import com.civdevops.binancedemo.domain.security.DeviceRiskDetector
import com.civdevops.binancedemo.feature.security.AppVersion
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher

/** Device risk checks (X9, spec §6.14). UI tests replace this module with a fixed result. */
@Module
@InstallIn(SingletonComponent::class)
object SecurityModule {
    @Provides
    fun provideDeviceRiskDetector(
        @ApplicationContext context: Context,
        @IoDispatcher io: CoroutineDispatcher,
    ): DeviceRiskDetector = DeviceRiskChecks(AndroidSystemProbe(context, isReleaseBuild = !BuildConfig.DEBUG), io)

    @Provides
    fun provideAppVersion(): AppVersion = AppVersion(BuildConfig.VERSION_CODE.toLong())
}
