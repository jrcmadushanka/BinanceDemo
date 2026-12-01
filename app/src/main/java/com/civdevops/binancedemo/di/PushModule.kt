package com.civdevops.binancedemo.di

import android.content.Context
import com.civdevops.binancedemo.BuildConfig
import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.data.di.ApplicationScope
import com.civdevops.binancedemo.data.push.FcmPushService
import com.civdevops.binancedemo.data.push.NoOpPushService
import com.civdevops.binancedemo.data.push.PushRegistrationStore
import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.push.PushController
import com.civdevops.binancedemo.domain.push.PushService
import com.civdevops.binancedemo.domain.push.TradeNotifier
import com.civdevops.binancedemo.push.NotificationPoster
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope

/** Notifications and FCM (spec §6.10). Without Firebase config the push service is a no-op. */
@Module
@InstallIn(SingletonComponent::class)
object PushModule {
    @Provides
    @Singleton
    fun providePushService(registrations: PushRegistrationStore): PushService =
        if (BuildConfig.FIREBASE_ENABLED) FcmPushService(registrations) else NoOpPushService()

    @Provides
    @Singleton
    fun providePushController(
        config: ConfigRepository,
        push: PushService,
        @ApplicationScope scope: CoroutineScope,
    ): PushController = PushController(config, push, scope)

    @Provides
    @Singleton
    fun provideNotificationPoster(@ApplicationContext context: Context, formatter: MoneyFormatter): NotificationPoster =
        NotificationPoster(context, formatter)

    @Provides
    fun provideTradeNotifier(poster: NotificationPoster): TradeNotifier = poster
}
