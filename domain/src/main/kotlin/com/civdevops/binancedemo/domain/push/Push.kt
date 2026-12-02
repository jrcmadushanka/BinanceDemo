package com.civdevops.binancedemo.domain.push

import com.civdevops.binancedemo.domain.config.ConfigRepository
import com.civdevops.binancedemo.domain.trading.Fill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Screens a notification tap is allowed to open. Anything not in this list goes to Home, and all of
 * them still need the user to be signed in.
 */
enum class DeepLinkRoute(val key: String) {
    HOME("home"),
    HISTORY("history"),
    MARKET("market"),
    ;

    companion object {
        /** Null when there's no link. Unknown or broken values go to [HOME] instead of failing. */
        fun parse(raw: String?): DeepLinkRoute? {
            if (raw == null) return null
            val key = raw.trim().lowercase()
            return entries.firstOrNull { it.key == key } ?: HOME
        }
    }
}

enum class NotificationChannelId(val id: String) {
    ANNOUNCEMENTS("announcements"),
    MARKET_UPDATES("market_updates"),
    TRADE_ACTIVITY("trade_activity"),
    SECURITY_ALERTS("security_alerts"),
}

/** A push only ever becomes a notification. It can never place a trade. */
data class PushNotification(
    val channel: NotificationChannelId,
    val title: String,
    val body: String,
    val route: DeepLinkRoute,
)

object PushPayloads {
    const val MAX_TITLE = 80
    const val MAX_BODY = 400

    /**
     * Turns an FCM message into a notification, or null if there's no title. We only read `channel`
     * and `route` from the data. `trade_activity` is only for our own local receipts, so a remote
     * message using it gets moved to announcements. Text is trimmed and cut to a max length.
     */
    fun parse(data: Map<String, String>, title: String?, body: String?): PushNotification? {
        val heading = (title ?: data["title"])?.trim()?.take(MAX_TITLE)
        if (heading.isNullOrEmpty()) return null
        val text = (body ?: data["body"]).orEmpty().trim().take(MAX_BODY)
        val channel = REMOTE_CHANNELS.firstOrNull { it.id == data["channel"] } ?: NotificationChannelId.ANNOUNCEMENTS
        return PushNotification(channel, heading, text, DeepLinkRoute.parse(data["route"]) ?: DeepLinkRoute.HOME)
    }

    private val REMOTE_CHANNELS = NotificationChannelId.entries - NotificationChannelId.TRADE_ACTIVITY
}

/** FCM registration. Builds without Firebase just get a no-op. */
interface PushService {
    /** Turns on token generation and subscribes to the `all_users` and `announcements` topics. */
    suspend fun enable()

    /** Unsubscribes, deletes the token and turns off auto registration. */
    suspend fun disable()

    companion object {
        val TOPICS = listOf("all_users", "announcements")
    }
}

/** Watches `ENABLE_PUSH_NOTIFICATIONS` and registers or unregisters to match. */
class PushController(
    private val config: ConfigRepository,
    private val push: PushService,
    private val scope: CoroutineScope,
) {
    fun start(): Job = scope.launch {
        config.config.map { it.enablePushNotifications }.distinctUntilChanged().collect { enabled ->
            try {
                if (enabled) push.enable() else push.disable()
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception,
            ) {
                // Probably offline or no Play services. We try again on the next change or app
                // start.
            }
        }
    }
}

/** Posts a local receipt on the `trade_activity` channel after a trade fills. */
fun interface TradeNotifier {
    fun tradeFilled(fill: Fill)
}
