package com.civdevops.binancedemo.data.binance.okhttp

import com.civdevops.binancedemo.data.binance.BinanceAllowlist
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
import okhttp3.ConnectionSpec
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.logging.HttpLoggingInterceptor

/** Only this package knows about OkHttp and Retrofit. */
object BinanceOkHttp {

    /** Timeouts used by REST and the WebSocket handshake. No custom trust and no interceptors here. */
    fun baseBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)

    /**
     * The real client: modern TLS only (so cleartext fails before anything is sent), no redirects
     * (Binance doesn't redirect these and we don't want to end up on another host), every request
     * checked against [allowlist], and BASIC logging only in debug builds.
     */
    fun create(debug: Boolean = false, allowlist: BinanceAllowlist = BinanceAllowlist()): OkHttpClient =
        hardened(baseBuilder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)), allowlist, debug).build()

    /** Adds the redirect, allowlist and logging setup from [create] to [builder]. */
    fun hardened(builder: OkHttpClient.Builder, allowlist: BinanceAllowlist, debug: Boolean): OkHttpClient.Builder =
        builder
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(AllowlistInterceptor(allowlist))
            .apply {
                if (debug) addInterceptor(HttpLoggingInterceptor().setLevel(HttpLoggingInterceptor.Level.BASIC))
            }

    /**
     * Turns an OkHttp exception into a [TransportFailure]. Only connection failures become
     * [TransportFailure.Unreachable], since that's the only case where we switch hosts.
     */
    fun classify(e: IOException): TransportFailure = when (e) {
        // A blocked request is handled like a TLS error, never retried somewhere else.
        is SSLException, is UnknownServiceException, is BlockedRequestException ->
            TransportFailure.Tls(e.message.orEmpty(), e)

        is UnknownHostException, is ConnectException, is NoRouteToHostException ->
            TransportFailure.Unreachable(e.message.orEmpty(), e)

        // Connect timeout = couldn't connect. Read timeout = connected but no answer.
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
            // A refused handshake (429, 418, 403, 451) ends up here with the HTTP response.
            listener.onClosed(failure, response?.code, response?.header("Retry-After"))
        }
    }

    private companion object {
        const val NORMAL_CLOSURE = 1000
    }
}

/** Thrown when [AllowlistInterceptor] blocks a request. */
class BlockedRequestException(message: String) : IOException(message)

/** Blocks any request that isn't on the allowlist before it hits the network. */
class AllowlistInterceptor(private val allowlist: BinanceAllowlist) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!allowlist.allows(url.scheme, url.host, url.port, url.encodedPath)) {
            throw BlockedRequestException("Blocked by the network allowlist: ${url.host}${url.encodedPath}")
        }
        return chain.proceed(chain.request())
    }
}

/**
 * Both transports share one locked down client, and DI modules never see OkHttp types. REST goes
 * through Retrofit ([RetrofitHttpTransport]) and the stream uses OkHttp's WebSocket.
 */
class OkHttpBinanceTransports(client: OkHttpClient) {
    val http: HttpTransport = RetrofitHttpTransport(client)
    val sockets: WebSocketTransport = OkHttpWebSocketTransport(client)
}
