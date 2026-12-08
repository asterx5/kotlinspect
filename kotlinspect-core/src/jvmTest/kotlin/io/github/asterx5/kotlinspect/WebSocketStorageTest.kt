@file:OptIn(ExperimentalKotlinspectApi::class)

package io.github.asterx5.kotlinspect

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.asterx5.kotlinspect.internal.KotlinspectRuntime
import io.github.asterx5.kotlinspect.internal.ResolvedConfig
import io.github.asterx5.kotlinspect.internal.db.KotlinspectDatabase
import io.github.asterx5.kotlinspect.internal.har.HarExporter
import io.github.asterx5.kotlinspect.internal.har.HarSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * How WebSocket records are stored, listed, limited and exported, driven through the public
 * ingest API (as the OkHttp and Swift adapters use it).
 */
class WebSocketStorageTest {
    private val clock = AtomicLong(1_700_000_000_000L)

    @AfterTest
    fun tearDown() {
        Kotlinspect.installRuntime(null)
    }

    private fun runtime(database: KotlinspectDatabase = inMemoryDatabase(), configure: KotlinspectConfigBuilder.() -> Unit = {}): KotlinspectRuntime {
        val config = ResolvedConfig.from(KotlinspectConfigBuilder().apply(configure))
        return KotlinspectRuntime(config, databaseFactory = { database }, clock = { clock.get() }, retentionDelayMillis = Long.MAX_VALUE / 4)
            .also { it.start() }
            .also { Kotlinspect.installRuntime(it) }
    }

    private fun tick(ms: Long = 10) = clock.addAndGet(ms)

    private fun open(url: String = "wss://chat.example.com/live", session: String? = null): WebSocketCaptureHandle =
        KotlinspectIngest.beginWebSocket(
            CapturedRequest("GET", url, listOf(CapturedHeader("Authorization", "Bearer secret")), null, clock.get()),
            CaptureSource.custom("test"),
            sessionId = session,
        ).also {
            it.opened(CapturedResponse(101, "Switching Protocols", listOf(CapturedHeader("Upgrade", "websocket")), "http/1.1"))
        }

    private fun call(path: String) {
        val h = KotlinspectIngest.begin(CapturedRequest("GET", "https://api.example.com$path", emptyList(), null, clock.get()), CaptureSource.custom("test"))
        h.responseReceived(CapturedResponse(200, "OK", emptyList(), "h2"))
        tick(50)
        h.completed(null)
    }

    private suspend fun KotlinspectRuntime.summaries() = database.records().observeSummaries(currentSessionId.value!!).first()

    @Test
    fun aSocketRisesToTheTopWithEachMessage() = runBlocking {
        val rt = runtime()
        val ws = open()
        tick()
        call("/first")
        tick()
        call("/second")
        rt.awaitIdle()
        assertEquals(listOf("/second", "/first", "/live"), rt.summaries().map { it.path })

        tick()
        ws.receivedText("news")
        eventually("the socket to rise") { rt.summaries().first().path == "/live" }
        val top = rt.summaries().first()
        assertEquals("websocket", top.kind)
        assertEquals(1, top.messagesReceived)
        assertEquals(0, top.messagesSent)
        assertEquals(CallState.Pending.name, top.state)

        // Open sockets are not "in flight" and their lifetime stays out of the average.
        val counts = rt.database.records().observeCounts(rt.currentSessionId.value!!).first()
        assertEquals(3, counts.total)
        assertEquals(0, counts.inFlight)
        assertEquals(50, counts.avgMs)
        ws.closed(1000, null)
    }

    @Test
    fun messagesAreStoredRedactedTruncatedAndInOrder() = runBlocking {
        val rt = runtime {
            bodyRedactor { _, body, _ -> body.replace("secret", "***") }
        }
        val ws = open()
        ws.sentText("""{"token":"secret"}""")
        ws.receivedText("y".repeat(40_000))
        ws.sentBinary(2048)
        ws.receivedClose(4001, "go away")
        ws.closed(4001, "go away")
        val socket = rt.endedSocket()
        val messages = rt.messagesOf(socket.id)
        assertEquals(listOf("sent", "received", "sent", "received"), messages.map { it.direction })
        assertEquals("""{"token":"***"}""", messages[0].payload)
        assertEquals(32 * 1024, messages[1].payload!!.length)
        assertEquals(40_000, messages[1].size)
        assertTrue(messages[1].truncated)
        assertNull(messages[2].payload)
        assertEquals(2048, messages[2].size)
        assertEquals("close", messages[3].type)
        assertEquals(4001, messages[3].closeCode)
        assertEquals("go away", messages[3].payload)
        assertEquals(4001, socket.closeCode)
        assertEquals(2, socket.messagesSent)
        assertEquals(1, socket.messagesReceived)
        assertEquals((messages[0].payload!!.length + messages[1].payload!!.length + "go away".length).toLong(), socket.messageBytes)
        // The handshake's headers are redacted like any request's.
        assertTrue(socket.requestHeaders.contains("redacted"))
        assertTrue(!socket.requestHeaders.contains("secret"))
    }

    @Test
    fun afterTheEndNothingMoreIsRecorded() = runBlocking {
        val rt = runtime()
        val ws = open()
        ws.sentText("a")
        ws.closed(1000, "done")
        ws.sentText("late")
        ws.failed("late failure")
        val socket = rt.endedSocket()
        delay(300)
        assertEquals(CallState.Complete.name, rt.database.records().get(socket.id)!!.state)
        assertEquals(listOf("S text:a"), rt.messagesOf(socket.id).map { it.line() })
    }

    @Test
    fun eachSocketKeepsItsNewestThousandMessages() = runBlocking {
        val rt = runtime()
        val ws = open()
        repeat(1_050) { ws.receivedText("m${it + 1}") }
        ws.closed(1000, null)
        val socket = rt.endedSocket()
        val messages = rt.messagesOf(socket.id)
        assertEquals(1_000, messages.size)
        assertEquals("m51", messages.first().payload)
        assertEquals("m1050", messages.last().payload)
        assertEquals(1_050, socket.messagesReceived)
        assertEquals(50, socket.messagesDropped)
        assertEquals(messages.sumOf { it.payload!!.length }.toLong(), socket.messageBytes)
    }

    @Test
    fun clearingTheSessionWhileOpenRecordsTheSocketAgain() = runBlocking {
        val rt = runtime()
        val ws = open()
        ws.receivedText("before")
        eventually("the first message") { rt.allRecords().singleOrNull()?.messagesReceived == 1 }
        rt.clearSession(rt.currentSessionId.value!!)
        rt.awaitIdle()
        assertTrue(rt.allRecords().isEmpty())

        ws.receivedText("after")
        eventually("the socket to come back") { rt.allRecords().singleOrNull()?.messagesReceived == 1 }
        ws.closed(1000, null)
        val socket = rt.endedSocket()
        assertEquals(listOf("R text:after"), rt.messagesOf(socket.id).map { it.line() })
        assertEquals(1, socket.messagesReceived)
    }

    @Test
    fun deletingTheSessionWhileOpenStopsRecordingTheSocket() = runBlocking {
        val rt = runtime()
        val ws = open(session = "Doomed")
        ws.receivedText("before")
        eventually("the first message") { rt.allRecords().singleOrNull()?.messagesReceived == 1 }
        val doomed = rt.database.sessions().byName("Doomed")!!.id
        val recordId = rt.allRecords().single().id
        rt.deleteSession(doomed)
        rt.awaitIdle()

        ws.receivedText("after")
        ws.closed(1000, null)
        delay(400)
        rt.awaitIdle()
        assertTrue(rt.allRecords().isEmpty(), "no record in any session")
        assertNull(rt.database.records().get(recordId))
        assertEquals(0, rt.database.messages().count(recordId), "no orphan messages")
    }

    @Test
    fun retentionKeepsOpenSocketsAndRemovesClosedOnesWithTheirMessages() = runBlocking {
        val rt = runtime { retention = RetentionPolicy.MaxCount(1) }
        val ws = open()
        ws.receivedText("kept")
        tick()
        call("/a")
        tick()
        call("/b")
        rt.awaitIdle()
        rt.applyRetention()
        val afterFirst = rt.allRecords().map { it.path }.toSet()
        assertEquals(setOf("/live", "/b"), afterFirst, "the open socket is never removed")

        ws.closed(1000, null)
        val socket = rt.endedSocket()
        assertEquals(1, rt.database.messages().count(socket.id))
        tick()
        call("/c")
        rt.awaitIdle()
        rt.applyRetention()
        assertEquals(listOf("/c"), rt.allRecords().map { it.path })
        assertEquals(0, rt.database.messages().count(socket.id), "messages went with their record")
    }

    @Test
    fun openSocketsAreMarkedInterruptedOnTheNextLaunch() = runBlocking {
        val file = File.createTempFile("kotlinspect-ws", ".db").apply { delete(); deleteOnExit() }
        fun fileDb() = Room.databaseBuilder<KotlinspectDatabase>(file.absolutePath)
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        val db1 = fileDb()
        val first = runtime(db1) { sessionPolicy = SessionPolicy.Fixed("Same") }
        val ws = open()
        ws.receivedText("last words")
        eventually("the message") { first.allRecords().singleOrNull()?.messagesReceived == 1 }
        first.close()
        db1.close()

        val db2 = fileDb()
        try {
            val second = runtime(db2) { sessionPolicy = SessionPolicy.Fixed("Same") }
            val socket = second.allRecords().single()
            assertEquals(CallState.Cancelled.name, socket.state)
            assertEquals("Interrupted: the app stopped while the connection was open", socket.error)
            assertEquals(listOf("R text:last words"), second.messagesOf(socket.id).map { it.line() })
            second.close()
        } finally {
            db2.close()
        }
    }

    @Test
    fun harExportHasChromesWebSocketFields() = runBlocking {
        val rt = runtime()
        val ws = open()
        ws.sentText("""{"subscribe":"prices"}""")
        tick(1_234)
        ws.receivedText("tick")
        ws.receivedBinary(16)
        ws.sentClose(1000, "bye")
        eventually("the messages") { rt.allRecords().single().messagesReceived == 2 }
        call("/plain")
        rt.awaitIdle()

        // Still open: exported anyway, with the messages so far.
        val session = rt.currentSessionId.value!!
        val result = HarExporter.export(rt, HarSelection.Session(session), HarExportOptions())
        assertTrue(result is HarExportResult.Success, "$result")
        val log = Json.parseToJsonElement(File(result.filePath).readText()).jsonObject["log"]!!.jsonObject
        val entries = log["entries"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, entries.size)
        val socket = entries.single { it["_resourceType"]?.jsonPrimitive?.content == "websocket" }
        assertEquals(101, socket["response"]!!.jsonObject["status"]!!.jsonPrimitive.int)
        val messages = socket["_webSocketMessages"] as JsonArray
        assertEquals(listOf("send", "receive", "receive"), messages.map { it.jsonObject["type"]!!.jsonPrimitive.content })
        assertEquals(listOf(1, 1, 2), messages.map { it.jsonObject["opcode"]!!.jsonPrimitive.int })
        assertEquals("""{"subscribe":"prices"}""", messages[0].jsonObject["data"]!!.jsonPrimitive.content)
        assertEquals("1700000000.000", messages[0].jsonObject["time"]!!.toString())
        assertEquals("1700000001.234", messages[1].jsonObject["time"]!!.toString())
        assertEquals("", messages[2].jsonObject["data"]!!.jsonPrimitive.content)
        val plain = entries.single { it["_resourceType"] == null }
        assertNull(plain["_webSocketMessages"])

        val withoutBodies = HarExporter.export(rt, HarSelection.Session(session), HarExportOptions(includeBodies = false))
        val text = File((withoutBodies as HarExportResult.Success).filePath).readText()
        assertTrue(!text.contains("prices"), "no message text without bodies")
        ws.closed(1000, "bye")
    }

    @Test
    fun concurrentMessagesOnSeveralSocketsAreAllCounted() = runBlocking {
        val rt = runtime()
        val sockets = (1..4).map { open("wss://chat.example.com/s$it") }
        val threads = sockets.flatMap { ws ->
            (1..3).map { t -> Thread { repeat(200) { i -> if (i % 2 == 0) ws.sentText("t$t-$i") else ws.receivedText("t$t-$i") } } }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        sockets.forEach { it.closed(1000, null) }
        eventually("all four sockets to end") { rt.allRecords().count { it.state == CallState.Complete.name } == 4 }
        rt.allRecords().forEach { r ->
            assertEquals(300, r.messagesSent, r.path)
            assertEquals(300, r.messagesReceived, r.path)
            assertEquals(600, rt.database.messages().count(r.id), r.path)
        }
    }

    @Test
    fun aClosedSocketsToastSaysHowItEnded() = runBlocking {
        val rt = runtime()
        val ws = open()
        ws.closed(4001, "kicked")
        val socket = rt.endedSocket()
        val toast = io.github.asterx5.kotlinspect.internal.uimodel.buildToast(1, listOf(socket))!!
        assertEquals("WS", toast.method)
        assertEquals("Closed 4001", toast.status)
        assertTrue(toast.title.startsWith("WS /live · Closed 4001"), toast.title)
    }

    @Test
    fun invalidAndDisabledSocketsRecordNothing() = runBlocking<Unit> {
        val rt = runtime()
        val invalid = KotlinspectIngest.beginWebSocket(CapturedRequest("GET", "not a url", emptyList(), null, 1), CaptureSource.custom("test"))
        invalid.receivedText("x")
        invalid.closed(1000, null)
        rt.awaitIdle()
        delay(200)
        assertTrue(rt.allRecords().isEmpty())

        Kotlinspect.installRuntime(null)
        Kotlinspect.configure { enabled = false }
        try {
            val handle = KotlinspectIngest.beginWebSocket(CapturedRequest("GET", "wss://a.com/x", emptyList(), null, 1), CaptureSource.custom("test"))
            handle.receivedText("x")
            handle.closed(1000, null)
            assertNotNull(handle)
        } finally {
            Kotlinspect.configure { enabled = true }
        }
    }
}
