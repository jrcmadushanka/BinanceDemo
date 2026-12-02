package com.civdevops.binancedemo.di

import com.civdevops.binancedemo.data.binance.BinanceRequest
import com.civdevops.binancedemo.data.binance.transport.HttpResponse
import com.civdevops.binancedemo.data.binance.transport.HttpTransport
import com.civdevops.binancedemo.data.binance.transport.SocketHandle
import com.civdevops.binancedemo.data.binance.transport.SocketListener
import com.civdevops.binancedemo.data.binance.transport.TransportFailure
import com.civdevops.binancedemo.data.binance.transport.WebSocketTransport
import com.civdevops.binancedemo.data.di.BinanceTransportModule
import dagger.Module
import dagger.Provides
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Singleton

/** Records what the app tried to reach; nothing leaves the device. */
class OfflineTransports :
    HttpTransport,
    WebSocketTransport {
    val urls = CopyOnWriteArrayList<String>()

    override suspend fun execute(baseUrl: String, request: BinanceRequest): HttpResponse {
        urls += baseUrl + request.target
        throw TransportFailure.Unreachable("instrumented tests never reach Binance")
    }

    override fun open(url: String, listener: SocketListener): SocketHandle {
        urls += url
        return object : SocketHandle {
            override fun close() = Unit

            override fun cancel() = Unit
        }
    }
}

/** Instrumented tests never talk to Binance (spec §11.3). */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [BinanceTransportModule::class])
object OfflineBinanceModule {
    @Provides
    @Singleton
    fun provideOfflineTransports(): OfflineTransports = OfflineTransports()

    @Provides
    fun provideHttpTransport(transports: OfflineTransports): HttpTransport = transports

    @Provides
    fun provideWebSocketTransport(transports: OfflineTransports): WebSocketTransport = transports
}
