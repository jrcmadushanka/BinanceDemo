package com.civdevops.binancedemo.data.binance.transport

import com.civdevops.binancedemo.data.binance.BinanceRequest

/*
 * Network seams for the Binance code. The gateway, the stream manager and the parsers only see these
 * types; the Retrofit (REST) and OkHttp (WebSocket) adapters in `data/binance/okhttp` implement them.
 */

/** A received HTTP response. Header lookup ignores case. */
class HttpResponse(val code: Int, headers: Map<String, String>, val body: String) {
    private val headers: Map<String, String> = headers.mapKeys { it.key.lowercase() }

    fun header(name: String): String? = headers[name.lowercase()]

    val isSuccessful: Boolean get() = code in HTTP_OK_MIN..HTTP_OK_MAX

    private companion object {
        const val HTTP_OK_MIN = 200
        const val HTTP_OK_MAX = 299
    }
}

/** Why a request never produced an HTTP response. */
sealed class TransportFailure(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** DNS failure, refused or timed-out connect, no route. The only kind that may switch hosts (spec §7.1). */
    class Unreachable(message: String, cause: Throwable? = null) : TransportFailure(message, cause)

    /** Connected, but the response did not arrive in time. Transient. */
    class Timeout(message: String, cause: Throwable? = null) : TransportFailure(message, cause)

    /** TLS handshake or certificate failure. Never retried over another path (spec §7.4). */
    class Tls(message: String, cause: Throwable? = null) : TransportFailure(message, cause)

    /** Any other I/O failure, e.g. a reset connection. Transient. */
    class Io(message: String, cause: Throwable? = null) : TransportFailure(message, cause)
}

/** HTTPS GET only: the gateway never sends anything else (spec §7.2). */
interface HttpTransport {
    /**
     * Sends [request] to the REST host [baseUrl] (e.g. `https://data-api.binance.vision`). Returns any
     * HTTP status as a response; throws [TransportFailure] when there is none.
     */
    suspend fun execute(baseUrl: String, request: BinanceRequest): HttpResponse
}

/** Callbacks of one socket. They may arrive on any thread. */
interface SocketListener {
    fun onOpen()

    fun onMessage(text: String)

    /** The socket ended. [failure] is null for a normal close; [httpStatus] is set when the handshake was refused. */
    fun onClosed(failure: TransportFailure?, httpStatus: Int?, retryAfter: String?)
}

interface SocketHandle {
    /** Starts a normal close handshake. */
    fun close()

    /** Drops the connection at once (dead or stalled socket). */
    fun cancel()
}

interface WebSocketTransport {
    fun open(url: String, listener: SocketListener): SocketHandle
}
