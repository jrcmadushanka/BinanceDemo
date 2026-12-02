package com.civdevops.binancedemo.data.binance.okhttp

import com.civdevops.binancedemo.data.binance.BinanceEndpoint
import com.civdevops.binancedemo.data.binance.BinanceRequest
import com.civdevops.binancedemo.data.binance.transport.HttpResponse
import com.civdevops.binancedemo.data.binance.transport.HttpTransport
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Binance REST API as a Retrofit service. GET only, one method per allowed endpoint.
 *
 * Bodies come back as plain `String` (scalars converter) and get parsed by `BinanceParsers`, which
 * reads prices straight into `BigDecimal` and turns non JSON pages (captive portals) into an error.
 * We use `Response<String>` so we still get the status and headers, since `BinanceGateway` needs
 * `Retry-After` and `X-MBX-USED-WEIGHT-1M` from every response, 429 and 418 included.
 */
interface BinanceRestService {
    @GET("api/v3/ping")
    suspend fun ping(): Response<String>

    @GET("api/v3/time")
    suspend fun time(): Response<String>

    @GET("api/v3/exchangeInfo")
    suspend fun exchangeInfo(@Query("symbol") symbol: String): Response<String>

    /** [startTime] is for gap backfill. If it's null Binance just returns the latest candles. */
    @GET("api/v3/klines")
    suspend fun klines(
        @Query("symbol") symbol: String,
        @Query("interval") interval: String,
        @Query("startTime") startTime: Long?,
        @Query("limit") limit: Int,
    ): Response<String>

    @GET("api/v3/ticker/24hr")
    suspend fun ticker24h(@Query("symbol") symbol: String): Response<String>
}

/**
 * [HttpTransport] built on Retrofit. It uses the same locked down OkHttp client (modern TLS, no
 * redirects, host and path allowlist), so Retrofit doesn't get around any of the network rules.
 *
 * Retrofit only sends the request. Admission, rate limits, retries, request sharing and host
 * failover are all still done in `BinanceGateway`. We build one service per REST host because a
 * Retrofit instance has a fixed base URL and the gateway can switch to the backup host.
 */
class RetrofitHttpTransport(private val client: OkHttpClient) : HttpTransport {

    private val services = ConcurrentHashMap<String, BinanceRestService>()

    override suspend fun execute(baseUrl: String, request: BinanceRequest): HttpResponse {
        val response = try {
            call(service(baseUrl), request)
        } catch (e: IOException) {
            throw BinanceOkHttp.classify(e)
        }
        val body = if (response.isSuccessful) {
            response.body().orEmpty()
        } else {
            response.errorBody()?.use { it.string() }.orEmpty()
        }
        val headers = response.headers()
        return HttpResponse(response.code(), headers.names().associateWith { headers[it].orEmpty() }, body)
    }

    private fun service(baseUrl: String): BinanceRestService = services.getOrPut(baseUrl) {
        Retrofit.Builder()
            .baseUrl(baseUrl.trimEnd('/') + "/")
            .client(client)
            .addConverterFactory(ScalarsConverterFactory.create())
            .build()
            .create(BinanceRestService::class.java)
    }

    private suspend fun call(service: BinanceRestService, request: BinanceRequest): Response<String> =
        when (request.endpoint) {
            BinanceEndpoint.PING -> service.ping()

            BinanceEndpoint.TIME -> service.time()

            BinanceEndpoint.EXCHANGE_INFO -> service.exchangeInfo(request.required(SYMBOL))

            BinanceEndpoint.KLINES -> service.klines(
                symbol = request.required(SYMBOL),
                interval = request.required(INTERVAL),
                startTime = request.param(START_TIME)?.toLong(),
                limit = request.required(LIMIT).toInt(),
            )

            BinanceEndpoint.TICKER_24H -> service.ticker24h(request.required(SYMBOL))
        }

    private fun BinanceRequest.required(name: String): String =
        requireNotNull(param(name)) { "$this has no $name parameter" }

    private companion object {
        const val SYMBOL = "symbol"
        const val INTERVAL = "interval"
        const val START_TIME = "startTime"
        const val LIMIT = "limit"
    }
}
