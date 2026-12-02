package com.civdevops.binancedemo.push

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.civdevops.binancedemo.MainActivity
import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.push.DeepLinkRoute
import com.civdevops.binancedemo.domain.push.NotificationChannelId
import com.civdevops.binancedemo.domain.push.PushNotification
import com.civdevops.binancedemo.domain.trading.Fill
import com.civdevops.binancedemo.domain.trading.Quote
import com.civdevops.binancedemo.domain.trading.Side
import com.civdevops.binancedemo.domain.trading.Wallet
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Channels, lock screen privacy, explicit immutable tap intents, and the permission is respected. */
@RunWith(RobolectricTestRunner::class)
class NotificationPosterTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val poster = NotificationPoster(app, MoneyFormatter(Locale.US))

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun posted(): List<Notification> = shadowOf(manager).allNotifications

    private val fill = Fill(
        side = Side.BUY,
        price = Price.parse("65210.45"),
        qty = Btc.parse("0.01533496"),
        notional = Usd.parse("1000.00"),
        walletAfter = Wallet("p", Usd.parse("9000.00"), Btc.parse("0.01533496"), 1),
        quote = Quote(Price.parse("65210.45"), 1, 1, 1),
    )

    @Test
    fun theFourChannels_areCreated() {
        poster.createChannels()

        assertEquals(
            NotificationChannelId.entries.map { it.id }.toSet(),
            manager.notificationChannels.map { it.id }.toSet(),
        )
    }

    @Test
    fun withoutThePermission_nothingIsPosted() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        poster.post(PushNotification(NotificationChannelId.ANNOUNCEMENTS, "Hi", "There", DeepLinkRoute.HOME))
        poster.tradeFilled(fill)

        assertTrue(posted().isEmpty())
    }

    @Test
    fun aReceipt_isPrivate_andItsPublicVersionHasNoAmounts() {
        grant()

        poster.tradeFilled(fill)

        val notification = posted().single()
        assertEquals(NotificationChannelId.TRADE_ACTIVITY.id, notification.channelId)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, notification.visibility)
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains("$1,000.00"))
        val public = checkNotNull(notification.publicVersion)
        val publicText = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT)
            .joinToString(" ") { public.extras.getCharSequence(it)?.toString().orEmpty() }
        assertFalse(publicText, publicText.contains("$") || publicText.any { it.isDigit() })
    }

    @Test
    fun aTap_isAnExplicitImmutableIntent_toTheActivity_withOnlyTheRoute() {
        grant()

        poster.post(PushNotification(NotificationChannelId.MARKET_UPDATES, "BTC", "Moved", DeepLinkRoute.MARKET))

        val notification = posted().single()
        val pending = checkNotNull(notification.contentIntent)
        assertTrue("immutable", pending.isImmutable)
        val intent = shadowOf(pending).savedIntent
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals("market", intent.getStringExtra(MainActivity.EXTRA_ROUTE))
        assertEquals(setOf(MainActivity.EXTRA_ROUTE), intent.extras?.keySet())
        assertEquals(NotificationChannelId.MARKET_UPDATES.id, notification.channelId)
    }
}
