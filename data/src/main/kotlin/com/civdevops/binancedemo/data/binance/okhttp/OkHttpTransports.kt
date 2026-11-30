package com.civdevops.binancedemo.data.binance.okhttp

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
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** The only package that sees OkHttp (spec §4.4 rule 5). */
object BinanceOkHttp {

    /** Timeouts shared by REST and the WebSocket handshake. No custom trust, no interceptors. */
    fun baseBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)

    /** The production client: modern TLS only, so cleartext is refused before any byte is sent (spec §9.2). */
    fun create(): OkHttpClient = baseBuilder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS)).build()

    /**
     * Maps an OkHttp failure to a [TransportFailure]. Only connect-level failures are
     * [TransportFailure.Unreachable], the one kind that may switch hosts.
     */
    fun classify(e: IOException): TransportFailure = when (e) {
        is SSLException, is UnknownServiceException -> TransportFailure.Tls(e.message.orEmpty(), e)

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

private fun okhttp3.Headers.toMap(): Map<String, String> = names().associateWith { get(it).orEmpty() }

/** Both transports on one shared client, so DI modules never see an OkHttp type. */
class OkHttpBinanceTransports(client: OkHttpClient = BinanceOkHttp.create()) {
    val http: HttpTransport = OkHttpHttpTransport(client)
    val sockets: WebSocketTransport = OkHttpWebSocketTransport(client)
}
