package com.civdevops.binancedemo.data.binance.okhttp

import com.civdevops.binancedemo.data.binance.BinanceAllowlist
import com.civdevops.binancedemo.data.binance.transport.HttpResponse
import com.civdevops.binancedemo.data.binance.transport.HttpTransport
import com.civdevops.binancedemo.data.binance.transport.SocketHandle
import com.civdevops.binancedemo.data.binance.transport.SocketListener
import com.civdevops.binancedemo.data.binance.transport.TransportFailure
import com.civdevops.binancedemo.data.binance.transport.WebSocketTransport
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.logging.HttpLoggingInterceptor

/** The only package that sees OkHttp (spec §4.4 rule 5). */
object BinanceOkHttp {

    /** Timeouts shared by REST and the WebSocket handshake. No custom trust, no interceptors. */
    fun baseBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)

    /**
     * The production client (spec §9.2): modern TLS only, so cleartext is refused before any byte is
     * sent; no redirects (Binance never redirects these calls, and a redirect must not move us to
     * another host); every request checked against [allowlist]; BASIC logging in debug builds only.
     */
    fun create(debug: Boolean = false, allowlist: BinanceAllowlist = BinanceAllowlist()): OkHttpClient =
        hardened(baseBuilder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)), allowlist, debug).build()

    /** The redirect, allowlist and logging rules of [create], applied to [builder]. */
    fun hardened(builder: OkHttpClient.Builder, allowlist: BinanceAllowlist, debug: Boolean): OkHttpClient.Builder =
        builder
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(AllowlistInterceptor(allowlist))
            .apply {
                if (debug) addInterceptor(HttpLoggingInterceptor().setLevel(HttpLoggingInterceptor.Level.BASIC))
            }

    /**
     * Maps an OkHttp failure to a [TransportFailure]. Only connect-level failures are
     * [TransportFailure.Unreachable], the one kind that may switch hosts.
     */
    fun classify(e: IOException): TransportFailure = when (e) {
        // A blocked request is treated like a TLS failure: a security error, never retried elsewhere.
        is SSLException, is UnknownServiceException, is BlockedRequestException ->
            TransportFailure.Tls(e.message.orEmpty(), e)

        is UnknownHostException, is ConnectException, is NoRouteToHostException ->
            TransportFailure.Unreachable(e.message.orEmpty(), e)

        // A connect timeout is a connection-level failure; a read timeout happened after connecting.
        is SocketTimeoutException ->
            if (e.message.orEmpty().contains("connect", ignoreCase = true)) {
                TransportFailure.Unreachable(e.message.orEmpty(), e)
            } else {
                TransportFailure.Timeout(e.message.orEmpty(), e)
            }

        is InterruptedIOException -> TransportFailure.Timeout(e.message.orEmpty(), e)

        else -> TransportFailure.Io(e.message.orEmpty(), e)
    }

    private const val CONNECT_TIMEOUT_SECONDS = 10L
    private const val READ_TIMEOUT_SECONDS = 10L
}

class OkHttpHttpTransport(private val client: OkHttpClient) : HttpTransport {

    override suspend fun get(url: String): HttpResponse = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).get().build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(BinanceOkHttp.classify(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use { HttpResponse(it.code, it.headers.toMap(), it.body.string()) }
                    } catch (e: IOException) {
                        continuation.resumeWithException(BinanceOkHttp.classify(e))
                        return
                    }
                    continuation.resume(result)
                }
            },
        )
    }
}

class OkHttpWebSocketTransport(private val client: OkHttpClient) : WebSocketTransport {

    override fun open(url: String, listener: SocketListener): SocketHandle {
        val socket = client.newWebSocket(Request.Builder().url(url).build(), Adapter(listener))
        return object : SocketHandle {
            override fun close() {
                socket.close(NORMAL_CLOSURE, null)
            }

            override fun cancel() {
                socket.cancel()
            }
        }
    }

    private class Adapter(private val listener: SocketListener) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = listener.onOpen()

        override fun onMessage(webSocket: WebSocket, text: String) = listener.onMessage(text)

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(NORMAL_CLOSURE, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
            listener.onClosed(failure = null, httpStatus = null, retryAfter = null)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val failure = if (t is IOException) BinanceOkHttp.classify(t) else TransportFailure.Io(t.toString(), t)
            // A refused handshake (429, 418, 403, 451) arrives here with the HTTP response.
            listener.onClosed(failure, response?.code, response?.header("Retry-After"))
        }
    }

    private companion object {
        const val NORMAL_CLOSURE = 1000
    }
}

/** A request [AllowlistInterceptor] refused to send. */
class BlockedRequestException(message: String) : IOException(message)

/** Rejects any request outside the allowlist before it reaches the network (spec §9.2). */
class AllowlistInterceptor(private val allowlist: BinanceAllowlist) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!allowlist.allows(url.scheme, url.host, url.port, url.encodedPath)) {
            throw BlockedRequestException("Blocked by the network allowlist: ${url.host}${url.encodedPath}")
        }
        return chain.proceed(chain.request())
    }
}

private fun okhttp3.Headers.toMap(): Map<String, String> = names().associateWith { get(it).orEmpty() }

/** Both transports on one shared client, so DI modules never see an OkHttp type. */
class OkHttpBinanceTransports(client: OkHttpClient) {
    val http: HttpTransport = OkHttpHttpTransport(client)
    val sockets: WebSocketTransport = OkHttpWebSocketTransport(client)
}
