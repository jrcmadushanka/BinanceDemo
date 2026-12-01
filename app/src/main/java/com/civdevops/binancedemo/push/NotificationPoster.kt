package com.civdevops.binancedemo.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.civdevops.binancedemo.MainActivity
import com.civdevops.binancedemo.R
import com.civdevops.binancedemo.core.designsystem.format.MoneyFormatter
import com.civdevops.binancedemo.domain.push.DeepLinkRoute
import com.civdevops.binancedemo.domain.push.NotificationChannelId
import com.civdevops.binancedemo.domain.push.PushNotification
import com.civdevops.binancedemo.domain.push.TradeNotifier
import com.civdevops.binancedemo.domain.trading.Fill
import com.civdevops.binancedemo.domain.trading.Side
import java.util.concurrent.atomic.AtomicInteger

/**
 * Posts notifications (spec §6.10). Every one is `VISIBILITY_PRIVATE` with a public version that has
 * no amounts, and its tap is an explicit, immutable intent to [MainActivity] carrying only an
 * allowlisted route; the activity still sends it through the auth gate. The permission is checked at
 * the moment of posting, never cached.
 */
class NotificationPoster(private val context: Context, private val formatter: MoneyFormatter) : TradeNotifier {

    private val ids = AtomicInteger(FIRST_ID)

    /** Creates the four channels; safe to call on every start. */
    fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        CHANNELS.forEach { (id, name, importance) ->
            manager.createNotificationChannel(NotificationChannel(id.id, context.getString(name), importance))
        }
    }

    fun post(notification: PushNotification) {
        val public = build(notification.channel, notification.title, null, notification.route)
        show(build(notification.channel, notification.title, notification.body, notification.route, public))
    }

    /** The local receipt (spec §6.10): amounts only in the private version. */
    override fun tradeFilled(fill: Fill) {
        val title = context.getString(
            if (fill.side == Side.BUY) R.string.notification_trade_bought else R.string.notification_trade_sold,
        )
        val body = context.getString(
            R.string.notification_trade_body,
            formatter.btc(fill.qty),
            formatter.usd(fill.notional),
            formatter.price(fill.price),
        )
        val channel = NotificationChannelId.TRADE_ACTIVITY
        val public = build(channel, context.getString(R.string.notification_trade_public), null, DeepLinkRoute.HISTORY)
        show(build(channel, title, body, DeepLinkRoute.HISTORY, public))
    }

    private fun build(
        channel: NotificationChannelId,
        title: String,
        body: String?,
        route: DeepLinkRoute,
        publicVersion: android.app.Notification? = null,
    ): android.app.Notification = NotificationCompat.Builder(context, channel.id)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .apply { if (body != null) setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body)) }
        .setContentIntent(tapIntent(route))
        .setAutoCancel(true)
        .setVisibility(
            if (publicVersion == null) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE,
        )
        .apply { if (publicVersion != null) setPublicVersion(publicVersion) }
        .build()

    /** Explicit target, immutable, and only the route string as an extra (no nested intents). */
    private fun tapIntent(route: DeepLinkRoute): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_ROUTE, route.key)
        return PendingIntent.getActivity(
            context,
            route.ordinal,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun show(notification: android.app.Notification) {
        if (!canPost()) return
        try {
            NotificationManagerCompat.from(context).notify(ids.incrementAndGet(), notification)
        } catch (
            @Suppress("SwallowedException") e: SecurityException,
        ) {
            // The permission was revoked between the check and the call; nothing to show.
        }
    }

    private fun canPost(): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private companion object {
        const val FIRST_ID = 1_000

        val CHANNELS = listOf(
            Triple(
                NotificationChannelId.ANNOUNCEMENTS,
                R.string.channel_announcements,
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
            Triple(
                NotificationChannelId.MARKET_UPDATES,
                R.string.channel_market_updates,
                NotificationManager.IMPORTANCE_LOW,
            ),
            Triple(
                NotificationChannelId.TRADE_ACTIVITY,
                R.string.channel_trade_activity,
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
            Triple(
                NotificationChannelId.SECURITY_ALERTS,
                R.string.channel_security_alerts,
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
    }
}
