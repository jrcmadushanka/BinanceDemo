package com.civdevops.binancedemo.domain.push

import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.StaticConfigRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PushTest {

    // --- DeepLinkRoute (spec §6.10 allowlist, U17) ---

    @Test
    fun theAllowlistedRoutes_parse() {
        assertEquals(DeepLinkRoute.HOME, DeepLinkRoute.parse("home"))
        assertEquals(DeepLinkRoute.HISTORY, DeepLinkRoute.parse("history"))
        assertEquals(DeepLinkRoute.MARKET, DeepLinkRoute.parse(" Market "))
    }

    @Test
    fun noRoute_isNoLink() {
        assertNull(DeepLinkRoute.parse(null))
    }

    @Test
    fun anyOtherRoute_goesHome() {
        listOf(
            "",
            "settings",
            "trade?buy=1000",
            "history/../settings",
            "https://evil.example.com",
            "HISTORYX",
        ).forEach {
            assertEquals(it, DeepLinkRoute.HOME, DeepLinkRoute.parse(it))
        }
    }

    // --- PushPayloads ---

    @Test
    fun aNotificationMessage_becomesAnAnnouncement() {
        assertEquals(
            PushNotification(NotificationChannelId.ANNOUNCEMENTS, "Hello", "Welcome", DeepLinkRoute.HOME),
            PushPayloads.parse(emptyMap(), "Hello", "Welcome"),
        )
    }

    @Test
    fun aDataMessage_canChooseItsChannelAndRoute() {
        val data = mapOf(
            "title" to "BTC moved",
            "body" to "Up 5% today",
            "channel" to "market_updates",
            "route" to "market",
        )

        assertEquals(
            PushNotification(NotificationChannelId.MARKET_UPDATES, "BTC moved", "Up 5% today", DeepLinkRoute.MARKET),
            PushPayloads.parse(data, null, null),
        )
    }

    @Test
    fun theNotificationPart_winsOverTheData() {
        val parsed = PushPayloads.parse(mapOf("title" to "data title"), "notification title", "body")

        assertEquals("notification title", parsed?.title)
    }

    @Test
    fun tradeActivity_isLocalOnly_andUnknownChannelsAreAnnouncements() {
        assertEquals(
            NotificationChannelId.ANNOUNCEMENTS,
            PushPayloads.parse(mapOf("channel" to "trade_activity"), "t", "b")?.channel,
        )
        assertEquals(
            NotificationChannelId.ANNOUNCEMENTS,
            PushPayloads.parse(mapOf("channel" to "nope"), "t", "b")?.channel,
        )
        assertEquals(
            NotificationChannelId.SECURITY_ALERTS,
            PushPayloads.parse(mapOf("channel" to "security_alerts"), "t", "b")?.channel,
        )
    }

    @Test
    fun aPayloadAskingToTrade_isStillOnlyANotification() {
        val data = mapOf("action" to "buy", "amount" to "1000", "route" to "trade", "title" to "Buy now", "body" to "")

        assertEquals(
            PushNotification(NotificationChannelId.ANNOUNCEMENTS, "Buy now", "", DeepLinkRoute.HOME),
            PushPayloads.parse(data, null, null),
        )
    }

    @Test
    fun aMessageWithoutATitle_isNotShown() {
        assertNull(PushPayloads.parse(mapOf("body" to "b"), null, null))
        assertNull(PushPayloads.parse(emptyMap(), "   ", "b"))
    }

    @Test
    fun textIsTrimmed_andLengthLimited() {
        val parsed = PushPayloads.parse(emptyMap(), "  " + "t".repeat(200), "b".repeat(1000) + "  ")

        assertEquals(PushPayloads.MAX_TITLE, parsed?.title?.length)
        assertEquals(PushPayloads.MAX_BODY, parsed?.body?.length)
    }

    // --- PushController ---

    private class RecordingPush : PushService {
        val calls = mutableListOf<String>()
        var failEnable = false

        override suspend fun enable() {
            calls += "enable"
            if (failEnable) error("offline")
        }

        override suspend fun disable() {
            calls += "disable"
        }
    }

    @Test
    fun theFlag_registersAndUnregisters_onlyOnChanges() = runTest(UnconfinedTestDispatcher()) {
        val config = StaticConfigRepository()
        val push = RecordingPush()
        PushController(config, push, backgroundScope).start()
        runCurrent()

        config.update(AppConfig(enablePushNotifications = true, enableTrading = false))
        config.update(AppConfig(enablePushNotifications = false))
        runCurrent()
        config.update(AppConfig(enablePushNotifications = true))
        runCurrent()

        assertEquals(listOf("enable", "disable", "enable"), push.calls)
    }

    @Test
    fun aFailedRegistration_doesNotStopTheController() = runTest(UnconfinedTestDispatcher()) {
        val config = StaticConfigRepository()
        val push = RecordingPush().apply { failEnable = true }
        PushController(config, push, backgroundScope).start()
        runCurrent()

        config.update(AppConfig(enablePushNotifications = false))
        runCurrent()

        assertEquals(listOf("enable", "disable"), push.calls)
    }
}
