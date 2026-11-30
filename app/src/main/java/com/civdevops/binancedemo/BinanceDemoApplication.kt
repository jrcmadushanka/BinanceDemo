package com.civdevops.binancedemo

import android.app.Application
import com.civdevops.binancedemo.data.binance.MarketStartup
import com.civdevops.binancedemo.data.platform.TimeChangeObserver
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class BinanceDemoApplication : Application() {

    @Inject
    lateinit var marketStartup: MarketStartup

    @Inject
    lateinit var timeChanges: TimeChangeObserver

    override fun onCreate() {
        super.onCreate()
        // Restores the cooldown and the clock sync, then starts the single market stream (spec §7.4–§7.6).
        marketStartup.start()
        timeChanges.register { marketStartup.onDeviceTimeChanged() }
    }
}
