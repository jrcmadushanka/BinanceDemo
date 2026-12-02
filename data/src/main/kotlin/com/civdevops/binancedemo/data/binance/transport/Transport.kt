package com.civdevops.binancedemo.data.binance.transport

import com.civdevops.binancedemo.data.binance.BinanceRequest

/*
 * Network interfaces for the Binance code. The gateway, stream manager and parsers only use these,
 * the Retrofit (REST) and OkHttp (WebSocket) classes in `data/binance/okhttp` implement them.
 */

/** An HTTP response. Header lookup is case insensitive. */
class HttpResponse(val code: Int, headers: Map<String, String>, val body: String) {
    private val headers: Map<String, String> = headers.mapKeys { it.key.lowercase() }

    fun header(name: String): String? = headers[name.lowercase()]

    val isSuccessful: Boolean get() = code in HTTP_OK_MIN..HTTP_OK_MAX

    private companion object {
        const val HTTP_OK_MIN = 200
        const val HTTP_OK_MAX = 299
    }
}

/** Why we didn't get any HTTP response. */
sealed class TransportFailure(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** DNS failure, connection refused or timed out, no route. The only case where we switch hosts. */
    class Unreachable(message: String, cause: Throwable? = null) : TransportFailure(message, cause)

    /** Connected but the response took too long. Temporary. */
    class Timeout(message: String, cause: Throwable? = null) : TransportFailure(message, cause)

    /** TLS handshake or certificate problem. Never retried another way. */
    class Tls(message: String, cause: Throwable? = null) : TransportFailure(message, cause)

    /** Any other I/O error, like a connection reset. Temporary. */
    class Io(message: String, cause: Throwable? = null) : TransportFailure(message, cause)
}

/** HTTPS GET only, the gateway doesn't send anything else. */
interface HttpTransport {
    /**
     * Sends [request] to [baseUrl] (e.g. `https://data-api.binance.vision`). Any HTTP status comes
     * back as a response, [TransportFailure] is thrown only when there's no response at all.
     */
    suspend fun execute(baseUrl: String, request: BinanceRequest): HttpResponse
}

/** Socket callbacks. Can come in on any thread. */
interface SocketListener {
    fun onOpen()

    fun onMessage(text: String)

    /** Socket closed. [failure] is null for a normal close, [httpStatus] is set if the handshake was refused. */
    fun onClosed(failure: TransportFailure?, httpStatus: Int?, retryAfter: String?)
}

interface SocketHandle {
    /** Normal close. */
    fun close()

    /** Kills the connection right away (for dead or stuck sockets). */
    fun cancel()
}

interface WebSocketTransport {
    fun open(url: String, listener: SocketListener): SocketHandle
}
