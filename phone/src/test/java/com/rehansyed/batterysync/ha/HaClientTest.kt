package com.rehansyed.batterysync.ha

import com.rehansyed.batterysync.shared.HomeAssistant.Problem
import kotlinx.coroutines.test.runTest
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

/** The Home Assistant client against a fake Home Assistant (MockWebServer). */
class HaClientTest {
    private val token = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.test-token-value.signature"
    private val logs = mutableListOf<String>()
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() {
        server.shutdown()
        // Whatever happened in a test, the token never reached a log line.
        assertTrue("token leaked into logs: $logs", logs.none { it.contains(token) || it.contains("test-token-value") })
    }

    private fun client(base: String = server.url("/").toString().trimEnd('/')) = HaClient(base, token, log = { logs += it })

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun checkSendsBearerAndAcceptsApiRunning() = runTest {
        server.enqueue(json("""{"message": "API running."}"""))
        assertEquals(HaClient.Result.Ok(Unit), client().check())
        val req = server.takeRequest()
        assertEquals("/api/", req.path)
        assertEquals("Bearer $token", req.getHeader("Authorization"))
        assertFalse(req.requestUrl.toString().contains(token))
    }

    @Test fun unauthorizedIsExplained() = runTest {
        server.enqueue(json("""{"message":"401: Unauthorized"}""", 401))
        val r = client().check() as HaClient.Result.Failed
        assertEquals(Problem.UNAUTHORIZED, r.problem)
        assertTrue(r.message.contains("401"))
        assertFalse(r.message.contains(token))
    }

    @Test fun somethingElseAnswering() = runTest {
        server.enqueue(MockResponse().setBody("<html>router login</html>"))
        assertEquals(Problem.NOT_HOME_ASSISTANT, (client().check() as HaClient.Result.Failed).problem)
    }

    @Test fun redirectIsNotFollowed() = runTest {
        server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "https://elsewhere.example/api/"))
        assertEquals(Problem.REDIRECT, (client().check() as HaClient.Result.Failed).problem)
        assertEquals(1, server.requestCount)
    }

    @Test fun unreachableIsExplained() = runTest {
        // A port held for the whole test by a socket that is bound but never listens: a connection to it is refused at
        // once, and while it is held the system cannot hand it to another server (a freed port could be taken by a
        // test running in parallel, which then answered).
        Socket().use { held ->
            held.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
            val r = client("http://127.0.0.1:${held.localPort}").check() as HaClient.Result.Failed
            assertEquals(Problem.UNREACHABLE, r.problem)
            assertTrue(r.message.contains("127.0.0.1"))
        }
    }

    @Test fun droppedConnection() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertTrue(client().check() is HaClient.Result.Failed)
    }

    @Test fun problemsFromExceptions() {
        assertEquals(Problem.TLS, HaClient.problemOf(SSLHandshakeException("bad cert")))
        assertEquals(Problem.TLS, HaClient.problemOf(IOException("wrapped", java.security.cert.CertificateException("x"))))
        assertEquals(Problem.UNKNOWN_HOST, HaClient.problemOf(UnknownHostException("ha.local")))
        assertEquals(Problem.TIMEOUT, HaClient.problemOf(java.net.SocketTimeoutException("read timed out")))
        assertEquals(Problem.CLEARTEXT, HaClient.problemOf(java.net.UnknownServiceException("CLEARTEXT communication to ha not permitted by network security policy")))
    }

    @Test fun statesAndOneState() = runTest {
        server.enqueue(json("""[{"entity_id":"sensor.door_battery","state":"64","attributes":{"device_class":"battery","unit_of_measurement":"%"},"last_changed":"2026-11-29T08:00:00+00:00"}]"""))
        val all = (client().states() as HaClient.Result.Ok).value
        assertEquals("sensor.door_battery", all.single().entityId)
        assertEquals("/api/states", server.takeRequest().path)

        server.enqueue(json("""{"entity_id":"sensor.door_battery","state":"63","attributes":{},"last_changed":"2026-11-29T09:00:00+00:00"}"""))
        assertEquals("63", (client().state("sensor.door_battery") as HaClient.Result.Ok).value!!.state)
        assertEquals("/api/states/sensor.door_battery", server.takeRequest().path)

        server.enqueue(json("""{"message":"Entity not found."}""", 404))
        assertNull((client().state("sensor.gone") as HaClient.Result.Ok).value)
    }

    @Test fun historyRequestShape() = runTest {
        server.enqueue(json("""[[{"entity_id":"sensor.door_battery","state":"70","last_changed":"2026-11-20T00:00:00+00:00"},{"state":"69","last_changed":"2026-11-21T00:00:00+00:00"}]]"""))
        val start = java.time.Instant.parse("2026-11-19T10:00:00Z").toEpochMilli()
        val end = java.time.Instant.parse("2026-11-29T10:00:00Z").toEpochMilli()
        val h = (client().history(start, end, listOf("sensor.door_battery", "binary_sensor.door_charging")) as HaClient.Result.Ok).value
        assertEquals(2, h.getValue("sensor.door_battery").size)
        val url = server.takeRequest().requestUrl!!
        assertEquals("/api/history/period/2026-11-19T10:00:00Z", url.encodedPath)
        assertEquals("sensor.door_battery,binary_sensor.door_charging", url.queryParameter("filter_entity_id"))
        assertEquals("2026-11-29T10:00:00Z", url.queryParameter("end_time"))
        assertTrue(url.queryParameterNames.contains("minimal_response"))
        assertTrue(url.queryParameterNames.contains("no_attributes"))
    }

    @Test fun badJsonIsNotHomeAssistant() = runTest {
        server.enqueue(json("""{"not":"a list"}"""))
        assertEquals(Problem.NOT_HOME_ASSISTANT, (client().states() as HaClient.Result.Failed).problem)
    }

    /** A fake Home Assistant WebSocket: auth_required, checks the token, then answers the three registry lists. */
    private fun fakeSocket(acceptToken: Boolean, refuseDevices: Boolean = false) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send("""{"type":"auth_required","ha_version":"2026.11.0"}""")
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val obj = Json.parseToJsonElement(text).jsonObject
            fun str(k: String) = obj.getValue(k).jsonPrimitive.content
            val id = obj["id"]?.jsonPrimitive?.int
            when (str("type")) {
                "auth" -> webSocket.send(
                    if (acceptToken && str("access_token") == token) """{"type":"auth_ok"}"""
                    else """{"type":"auth_invalid","message":"Invalid access token"}""",
                )
                "config/entity_registry/list" -> webSocket.send("""{"id":$id,"type":"result","success":true,"result":[{"entity_id":"sensor.door_battery","device_id":"d1","area_id":null}]}""")
                "config/device_registry/list" -> webSocket.send(
                    if (refuseDevices) """{"id":$id,"type":"result","success":false,"error":{"code":"unauthorized"}}"""
                    else """{"id":$id,"type":"result","success":true,"result":[{"id":"d1","name":"Reolink Doorbell","area_id":"front","connections":[]}]}""",
                )
                "config/area_registry/list" -> webSocket.send("""{"id":$id,"type":"result","success":true,"result":[{"area_id":"front","name":"Front door"}]}""")
            }
        }
    }

    @Test fun registryOverWebSocket() = runTest {
        server.enqueue(MockResponse().withWebSocketUpgrade(fakeSocket(acceptToken = true)))
        val reg = client().registry(5_000)
        assertNotNull(reg)
        assertEquals("Front door", reg!!.area("sensor.door_battery"))
        assertEquals("Reolink Doorbell", reg.device("sensor.door_battery")?.shownName)
        assertEquals("/api/websocket", server.takeRequest().path)
    }

    @Test fun registryPartRefused() = runTest {
        server.enqueue(MockResponse().withWebSocketUpgrade(fakeSocket(acceptToken = true, refuseDevices = true)))
        val reg = client().registry(5_000)!!
        assertTrue(reg.devices.isEmpty())
        assertEquals(1, reg.entities.size)
    }

    @Test fun registryWithBadTokenIsNull() = runTest {
        server.enqueue(MockResponse().withWebSocketUpgrade(fakeSocket(acceptToken = false)))
        assertNull(client().registry(5_000))
    }
}
