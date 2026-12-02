package com.civdevops.binancedemo

import android.app.Application
import com.civdevops.binancedemo.data.binance.MarketStartup
import com.civdevops.binancedemo.data.platform.TimeChangeObserver
import com.civdevops.binancedemo.domain.push.PushController
import com.civdevops.binancedemo.push.NotificationPoster
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class BinanceDemoApplication : Application() {

    @Inject
    lateinit var marketStartup: MarketStartup

    @Inject
    lateinit var timeChanges: TimeChangeObserver

    @Inject
    lateinit var notifications: NotificationPoster

    @Inject
    lateinit var push: PushController

    override fun onCreate() {
        super.onCreate()
        // Restore the cooldown and clock sync, then start the market stream.
        marketStartup.start()
        timeChanges.register { marketStartup.onDeviceTimeChanged() }
        notifications.createChannels()
        // Only registers with FCM while ENABLE_PUSH_NOTIFICATIONS is on.
        push.start()
    }
}
