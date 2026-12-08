@file:OptIn(ExperimentalKotlinspectApi::class)

package io.github.asterx5.kotlinspect

import io.github.asterx5.kotlinspect.internal.isError
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** GraphQL calls are labeled by whichever source captured them; others are left alone. */
class GraphQlCaptureTest {
    @AfterTest
    fun tearDown() {
        Kotlinspect.installRuntime(null)
    }

    private val json = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test
    fun ktorCallsAreLabeledAndErrorsCounted() = runTest {
        val rt = testRuntime()
        val client = mockClient(rt) { request ->
            val body = (request.body as io.ktor.http.content.TextContent).text
            when {
                body.contains("GetUser") -> respond("""{"data":{"user":{"id":"1"}}}""", headers = json)
                body.contains("AddTodo") -> respond("""{"errors":[{"message":"denied"}],"data":null}""", headers = json)
                else -> respond("""{"results":[]}""", headers = json)
            }
        }
        suspend fun post(body: String) = client.post("https://api.example.com/graphql") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }.bodyAsText()

        post("""{"operationName":"GetUser","query":"query GetUser { user(id: 1) { id } }"}""")
        post("""{"query":"mutation AddTodo { add(text: \"x\") { id } }"}""")
        post("""{"query":"shoes","page":1}""")

        val records = rt.records().associateBy { it.requestBody!! }
        val get = records.values.single { it.operationName == "GetUser" }
        assertEquals("query", get.graphqlType)
        assertNull(get.graphqlErrors)
        assertFalse(get.isError)

        val add = records.values.single { it.operationName == "AddTodo" }
        assertEquals("mutation", add.graphqlType)
        assertEquals(1, add.graphqlErrors)
        assertEquals(200, add.statusCode)
        assertTrue(add.isError, "a GraphQL error counts as an error in the inspector")

        val search = records.values.single { it.requestBody!!.contains("shoes") }
        assertNull(search.graphqlType)
        assertNull(search.operationName)

        val session = rt.currentSessionId.value!!
        assertEquals(1, rt.database.records().observeCounts(session).first().errors)
        val summary = rt.database.records().observeSummaries(session).first().single { it.operationName == "AddTodo" }
        assertEquals("mutation", summary.graphqlType)
        assertEquals(1, summary.graphqlErrors)
        assertTrue(summary.isError)
    }

    @Test
    fun getRequestsAndPersistedQueries() = runTest {
        val rt = testRuntime()
        val client = mockClient(rt) { respond("""{"data":{}}""", headers = json) }
        client.get("https://api.example.com/graphql?query=%7B%20viewer%20%7B%20id%20%7D%20%7D")
        client.get("https://api.example.com/graphql?operationName=Feed&extensions=%7B%22persistedQuery%22%3A%7B%22version%22%3A1%2C%22sha256Hash%22%3A%22a%22%7D%7D")
        val byUrl = rt.records().associateBy { it.url }
        assertEquals(listOf("query" to null, "persisted" to "Feed"), byUrl.values.sortedBy { it.startedAt }.map { it.graphqlType to it.operationName })
    }

    @Test
    fun anAdaptersOwnOperationNameWins() = runTest {
        val rt = testRuntime()
        Kotlinspect.installRuntime(rt)
        val handle = KotlinspectIngest.begin(
            CapturedRequest(
                "POST",
                "https://api.example.com/graphql",
                listOf(CapturedHeader("Content-Type", "application/json")),
                CapturedBody("""{"query":"query Inner { a }"}""".encodeToByteArray(), -1, "application/json"),
                1,
            ),
            CaptureSource.custom("test"),
            operationName = "ApiService.load",
        )
        handle.responseReceived(CapturedResponse(200, "OK", emptyList(), null))
        handle.completed(CapturedBody("""{"data":{"a":1}}""".encodeToByteArray(), -1, "application/json"))
        val r = rt.records().single()
        assertEquals("ApiService.load", r.operationName)
        assertEquals("query", r.graphqlType)
    }
}
