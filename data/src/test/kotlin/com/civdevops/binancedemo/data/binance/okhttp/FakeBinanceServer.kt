package com.civdevops.binancedemo.data.binance.okhttp

import com.civdevops.binancedemo.data.binance.BinanceHost
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * MockWebServer pretending to be Binance. REST answers by path (last one repeats) and the combined
 * stream at `/stream`, where the test controls the server side through [nextSocket].
 */
class FakeBinanceServer : Closeable {
    private val server = MockWebServer()
    private val answers = ConcurrentHashMap<String, LinkedBlockingDeque<MockResponse>>()
    private val serverSockets = LinkedBlockingQueue<WebSocket>()

    val requests = CopyOnWriteArrayList<RecordedRequest>()

    /** What `/stream` responds with, an upgrade by default. */
    @Volatile
    var streamResponse: () -> MockResponse = { MockResponse.Builder().webSocketUpgrade(ServerSide()).build() }

    val host: BinanceHost

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath
                val queue = answers[path]
                return when {
                    path == "/stream" -> streamResponse()
                    queue == null -> MockResponse.Builder().code(404).build()
                    queue.size > 1 -> queue.removeFirst()
                    else -> queue.peekFirst()
                }
            }
        }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        host = BinanceHost(rest = base, ws = base.replaceFirst("http", "ws"))
    }

    fun respond(path: String, code: Int = 200, body: String = "{}", headers: Map<String, String> = emptyMap()) {
        val builder = MockResponse.Builder().code(code).body(body)
        headers.forEach { (name, value) -> builder.addHeader(name, value) }
        answers.getOrPut(path) { LinkedBlockingDeque() }.addLast(builder.build())
    }

    fun clear(path: String) {
        answers.remove(path)
    }

    fun count(path: String): Int = requests.count { it.url.encodedPath == path }

    /** Server side of the next stream connection. */
    fun nextSocket(): WebSocket =
        checkNotNull(serverSockets.poll(5, TimeUnit.SECONDS)) { "no stream connection within 5 s" }

    override fun close() = server.close()

    private inner class ServerSide : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            serverSockets.put(webSocket)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }
    }
}
