package com.rehansyed.batterysync.ha

import android.util.Log
import com.rehansyed.batterysync.shared.HomeAssistant
import com.rehansyed.batterysync.shared.HomeAssistant.Problem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.security.cert.CertificateException
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Talks to the user's own Home Assistant: REST with the long-lived access token as a Bearer header, and the
 * WebSocket API for the registry lists (names and areas). Nothing else is contacted.
 *
 * The token is never logged, never put in a URL and never part of a result or exception text: log lines carry
 * only the host, the path and the outcome, and every line passes through [HomeAssistant.redact] anyway.
 * Redirects are not followed, so the token is never sent on to another address.
 */
class HaClient(
    baseUrl: String,
    private val token: String,
    private val http: OkHttpClient = defaultHttp,
    log: (String) -> Unit = { Log.i(TAG, it) },
) {
    private val base: HttpUrl = baseUrl.toHttpUrl()
    val host: String = base.host
    private val log: (String) -> Unit = { line -> log(HomeAssistant.redact(line, token)) }

    /** A call's outcome: the value, or why it failed in words for the user. */
    sealed interface Result<out T> {
        data class Ok<T>(val value: T) : Result<T>
        data class Failed(val problem: Problem, val code: Int? = null, val message: String) : Result<Nothing>
    }

    private fun failed(problem: Problem, code: Int? = null): Result.Failed =
        Result.Failed(problem, code, HomeAssistant.problemText(problem, host, code))

    private fun url(vararg segments: String, query: Map<String, String?> = emptyMap()): HttpUrl =
        base.newBuilder().apply {
            addPathSegment("api")
            segments.forEach { addPathSegment(it) }
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()

    private suspend fun <T> get(url: HttpUrl, notFound: (() -> T)? = null, read: (String) -> T): Result<T> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").header("Accept", "application/json").get().build()
        val path = url.encodedPath
        try {
            http.newCall(request).execute().use { response ->
                if (response.code == 404 && notFound != null) {
                    log("GET $host$path: 404")
                    return@withContext Result.Ok(notFound())
                }
                if (!response.isSuccessful) {
                    log("GET $host$path: HTTP ${response.code}")
                    return@withContext failed(HomeAssistant.problemFor(response.code), response.code)
                }
                val body = response.body?.string().orEmpty()
                val value = try {
                    read(body)
                } catch (e: Exception) {
                    log("GET $host$path: unexpected body")
                    return@withContext failed(Problem.NOT_HOME_ASSISTANT, response.code)
                }
                log("GET $host$path: ok")
                Result.Ok(value)
            }
        } catch (e: IOException) {
            val problem = problemOf(e)
            log("GET $host$path: ${problem.name.lowercase()}")
            failed(problem)
        }
    }

    /** GET /api/: "API running." with a valid token. */
    suspend fun check(): Result<Unit> = when (val r = get(url("")) { HomeAssistant.isApiRunning(it) }) {
        is Result.Ok -> if (r.value) Result.Ok(Unit) else failed(Problem.NOT_HOME_ASSISTANT)
        is Result.Failed -> r
    }

    /** Every entity's state (the picker). */
    suspend fun states(): Result<List<HomeAssistant.HaState>> = get(url("states")) { HomeAssistant.parseStates(it) }

    /** One entity's state; Ok(null) when Home Assistant has no such entity (404). */
    suspend fun state(entityId: String): Result<HomeAssistant.HaState?> =
        get(url("states", entityId), notFound = { null }) { HomeAssistant.parseOneState(it) }

    /** History of [entityIds] from [startMs] to [endMs], `minimal_response` without attributes. */
    suspend fun history(startMs: Long, endMs: Long, entityIds: List<String>): Result<Map<String, List<HomeAssistant.Point>>> {
        if (entityIds.isEmpty()) return Result.Ok(emptyMap())
        val u = url(
            "history", "period", Instant.ofEpochMilli(startMs).toString(),
            query = linkedMapOf(
                "filter_entity_id" to entityIds.joinToString(","),
                "end_time" to Instant.ofEpochMilli(endMs).toString(),
                "minimal_response" to null,
                "no_attributes" to null,
            ),
        )
        return get(u) { HomeAssistant.parseHistory(it) }
    }

    /**
     * The entity, device and area registries over the WebSocket API, for names and areas in the picker. Null when the
     * socket fails or times out; a list Home Assistant refuses (a user without access) comes back empty.
     */
    suspend fun registry(timeoutMs: Long = 15_000): HomeAssistant.Registry? = withContext(Dispatchers.IO) {
        val incoming = Channel<String>(Channel.UNLIMITED)
        val wsUrl = base.newBuilder().addPathSegment("api").addPathSegment("websocket").build()
        val socket = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { incoming.trySend(text) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { incoming.close() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { incoming.close() }
        })
        try {
            withTimeoutOrNull(timeoutMs) {
                suspend fun next(): JsonObject? = incoming.receiveCatching().getOrNull()?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
                fun JsonObject.type() = (this["type"] as? JsonPrimitive)?.contentOrNull
                // auth_required, then our token (only inside the socket, never in the URL), then auth_ok.
                if (next()?.type() != "auth_required") return@withTimeoutOrNull null
                socket.send(buildJsonObject { put("type", "auth"); put("access_token", token) }.toString())
                val auth = next()
                if (auth?.type() != "auth_ok") {
                    log("WS $host: ${auth?.type() ?: "closed"}")
                    return@withTimeoutOrNull null
                }
                val commands = mapOf(1 to "config/entity_registry/list", 2 to "config/device_registry/list", 3 to "config/area_registry/list")
                commands.forEach { (id, type) -> socket.send(buildJsonObject { put("id", id); put("type", type) }.toString()) }
                val results = mutableMapOf<Int, JsonElement?>()
                while (results.size < commands.size) {
                    val msg = next() ?: return@withTimeoutOrNull null
                    if (msg.type() != "result") continue
                    val id = (msg["id"] as? JsonPrimitive)?.intOrNull ?: continue
                    val ok = (msg["success"] as? JsonPrimitive)?.contentOrNull == "true"
                    results[id] = if (ok) msg["result"] else null
                }
                log("WS $host: registry ok")
                HomeAssistant.Registry(
                    entities = HomeAssistant.parseEntityRegistry(results[1]),
                    devices = HomeAssistant.parseDeviceRegistry(results[2]),
                    areas = HomeAssistant.parseAreaRegistry(results[3]),
                )
            }.also { if (it == null) log("WS $host: no registry") }
        } finally {
            socket.close(1000, null)
            incoming.cancel()
        }
    }

    companion object {
        const val TAG = "HomeAssistant"
        private val json = Json { ignoreUnknownKeys = true }

        val defaultHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }

        /** What went wrong, from the exception OkHttp threw. */
        fun problemOf(e: IOException): Problem {
            var c: Throwable? = e
            while (c != null) {
                when (c) {
                    is UnknownHostException -> return Problem.UNKNOWN_HOST
                    is SocketTimeoutException -> return Problem.TIMEOUT
                    is SSLException, is CertificateException -> return Problem.TLS
                    is UnknownServiceException -> if (c.message?.contains("CLEARTEXT", ignoreCase = true) == true) return Problem.CLEARTEXT
                    is ConnectException, is NoRouteToHostException -> return Problem.UNREACHABLE
                    is InterruptedIOException -> if (c.message?.contains("timeout", ignoreCase = true) == true) return Problem.TIMEOUT
                }
                c = c.cause
            }
            return Problem.UNREACHABLE
        }
    }
}
