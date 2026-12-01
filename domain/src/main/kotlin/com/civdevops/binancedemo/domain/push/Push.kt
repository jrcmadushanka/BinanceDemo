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
 * Where a notification tap may lead (spec §6.10). This is the whole allowlist: anything else goes to
 * Home, and every route is behind the auth gate.
 */
enum class DeepLinkRoute(val key: String) {
    HOME("home"),
    HISTORY("history"),
    MARKET("market"),
    ;

    companion object {
        /** Null when there is no link; an unknown or malformed value is [HOME], never an error. */
        fun parse(raw: String?): DeepLinkRoute? {
            if (raw == null) return null
            val key = raw.trim().lowercase()
            return entries.firstOrNull { it.key == key } ?: HOME
        }
    }
}

/** The notification channels (spec §6.10). */
enum class NotificationChannelId(val id: String) {
    ANNOUNCEMENTS("announcements"),
    MARKET_UPDATES("market_updates"),
    TRADE_ACTIVITY("trade_activity"),
    SECURITY_ALERTS("security_alerts"),
}

/** What a push becomes: a notification and nothing else. Payloads never trade (spec §6.10). */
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
     * An FCM message → a notification to show, or null when it has no title. Only `channel` and
     * `route` are read from the data; `trade_activity` is reserved for local receipts, so a remote
     * message asking for it lands in announcements. Text is trimmed and length-limited.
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

/** FCM registration (spec §6.10). Builds without Firebase bind a no-op. */
interface PushService {
    /** Allows token generation and subscribes to the `all_users` and `announcements` topics. */
    suspend fun enable()

    /** Unsubscribes, deletes the token and stops automatic registration. */
    suspend fun disable()

    companion object {
        val TOPICS = listOf("all_users", "announcements")
    }
}

/** Follows `ENABLE_PUSH_NOTIFICATIONS`: registers when on, unregisters when off (spec §6.10). */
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
                // Offline or Play services missing: registration is retried on the next change or start.
            }
        }
    }
}

/** A local receipt on the `trade_activity` channel after a fill (spec §6.10). */
fun interface TradeNotifier {
    fun tradeFilled(fill: Fill)
}
