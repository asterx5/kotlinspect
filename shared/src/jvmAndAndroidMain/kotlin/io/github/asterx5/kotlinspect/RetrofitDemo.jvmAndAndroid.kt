package io.github.asterx5.kotlinspect

import io.github.asterx5.kotlinspect.okhttp.KotlinspectEventListenerFactory
import io.github.asterx5.kotlinspect.okhttp.kotlinspect
import io.github.asterx5.kotlinspect.okhttp.kotlinspectWebSockets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

private interface HttpBinApi {
    @GET("json")
    suspend fun json(): String

    @POST("post")
    suspend fun post(@Body body: RequestBody): String

    @GET("status/404")
    suspend fun missing(): Response<String>

    @GET("delay/5")
    suspend fun slow(): String
}

private object RetrofitDemoImpl : RetrofitDemo {
    // The interceptor records every call; the event listener adds DNS, connect and TLS timings.
    private val client = OkHttpClient.Builder()
        .kotlinspect()
        .eventListenerFactory(KotlinspectEventListenerFactory())
        .readTimeout(2, TimeUnit.SECONDS)
        .build()

    private val api = Retrofit.Builder()
        .baseUrl("https://httpbin.org/")
        .client(client)
        .addConverterFactory(ScalarsConverterFactory.create())
        .build()
        .create(HttpBinApi::class.java)

    override suspend fun getJson(): String = "${api.json().length} bytes"

    override suspend fun postJson(): String =
        "${api.post("""{"username":"demo","items":[1,2,3]}""".toRequestBody("application/json".toMediaType())).length} bytes"

    override suspend fun notFound(): String = "HTTP ${api.missing().code()}"

    override suspend fun timeout(): String = api.slow()

    override suspend fun webSocket(): String {
        val done = CompletableDeferred<String>()
        var echoes = 0
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                webSocket.send("hello from OkHttp")
                webSocket.send("""{"type":"ping","n":1}""")
                webSocket.send("bye")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.startsWith("Request served by")) return // the echo server's greeting
                if (++echoes == 3) webSocket.close(1000, "done")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                done.complete("closed $code after $echoes echoes")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                done.complete("failed: ${t.message}")
            }
        }
        client.kotlinspectWebSockets().newWebSocket(Request.Builder().url(ECHO_SERVER).build(), listener)
        return withTimeout(15_000) { done.await() }
    }

    private const val ECHO_SERVER = "wss://echo.websocket.org"
}

actual fun retrofitDemo(): RetrofitDemo? = RetrofitDemoImpl
