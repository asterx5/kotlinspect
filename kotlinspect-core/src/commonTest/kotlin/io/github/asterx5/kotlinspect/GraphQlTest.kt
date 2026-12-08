package io.github.asterx5.kotlinspect

import io.github.asterx5.kotlinspect.internal.capture.GraphQl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GraphQlTest {
    private fun detect(body: String?, url: String = "https://api.example.com/graphql", contentType: String? = "application/json") =
        GraphQl.detect(url, contentType, body)?.let { "${it.type}:${it.name}" }

    @Test
    fun apolloStyleRequests() {
        assertEquals(
            "query:GetUser",
            detect("""{"operationName":"GetUser","variables":{"id":"1"},"query":"query GetUser(${'$'}id: ID!) { user(id: ${'$'}id) { id name } }"}"""),
        )
        assertEquals("mutation:AddTodo", detect("""{"query":"mutation AddTodo(${'$'}t: String!) { add(text: ${'$'}t) { id } }","variables":{"t":"x"}}"""))
        assertEquals("subscription:OnMessage", detect("""{"query":"subscription OnMessage { message { text } }"}"""))
    }

    @Test
    fun anonymousAndShorthandOperations() {
        assertEquals("query:null", detect("""{"query":"{ viewer { login } }"}"""))
        assertEquals("query:null", detect("""{"query":"query { viewer { login } }"}"""))
        assertEquals("mutation:null", detect("""{"query":"mutation(${'$'}a: Int) @live { inc(by: ${'$'}a) }"}"""))
    }

    @Test
    fun operationNameChoosesAmongSeveral() {
        val doc = "query A { a } mutation B { b } subscription C { c }"
        assertEquals("mutation:B", detect("""{"operationName":"B","query":"$doc"}"""))
        assertEquals("query:A", detect("""{"query":"$doc"}"""))
        // A name the document doesn't define still labels the call; the first operation gives the type.
        assertEquals("query:Missing", detect("""{"operationName":"Missing","query":"$doc"}"""))
    }

    @Test
    fun fragmentsCommentsAndStringsAreSkipped() {
        val block = "\"\"\""
        val doc = listOf(
            "# a comment with { braces",
            "fragment UserParts on User @include(if: true) { id name }",
            "query Search(\$q: String = \"}{\") {",
            "  search(q: \$q, note: ${block}a block } \" string$block) { ...UserParts }",
            "}",
        ).joinToString("\n")
        assertEquals("query:Search", GraphQl.fromDocument(doc, null)?.let { "${it.type}:${it.name}" })
    }

    @Test
    fun otherBodiesAndUrls() {
        // application/graphql carries the document itself.
        assertEquals("query:Q", detect("query Q { a }", contentType = "application/graphql; charset=utf-8"))
        // GET with the document in the URL.
        assertEquals(
            "query:Feed",
            detect(null, url = "https://api.example.com/graphql?query=query%20Feed%20%7B%20items%20%7B%20id%20%7D%20%7D&operationName=Feed"),
        )
        // Automatic persisted queries, POST and GET.
        assertEquals(
            "persisted:GetUser",
            detect("""{"operationName":"GetUser","extensions":{"persistedQuery":{"version":1,"sha256Hash":"abc"}}}"""),
        )
        assertEquals(
            "persisted:Feed",
            detect(null, url = "https://x.dev/graphql?operationName=Feed&extensions=%7B%22persistedQuery%22%3A%7B%22version%22%3A1%7D%7D"),
        )
        // Batches.
        assertEquals("query:A, B", detect("""[{"query":"query A { a }"},{"query":"mutation B { b }"}]"""))
        assertEquals("query:A, B, C +1", detect("""[{"query":"query A{a}"},{"query":"query B{b}"},{"query":"query C{c}"},{"query":"query D{d}"}]"""))
    }

    @Test
    fun lookalikesAreNotGraphQl() {
        assertNull(detect("""{"query":"shoes"}"""))
        assertNull(detect("""{"query":"query shoes"}"""))
        assertNull(detect("""{"query":"SELECT * FROM users"}"""))
        assertNull(detect("""{"query":{"term":"x"}}"""))
        assertNull(detect("""{"q":"query A { a }"}"""))
        assertNull(detect("""{"query":"query A { a "}"""))
        assertNull(detect("""[{"query":"query A { a }"},{"name":"not an operation"}]"""))
        assertNull(detect("""[]"""))
        assertNull(detect("not json at all"))
        assertNull(detect("""{"truncated":"""))
        assertNull(detect(null, url = "https://shop.example.com/search?query=red%20shoes"))
        assertNull(detect(null))
        assertNull(detect(""))
    }

    @Test
    fun responseErrors() {
        assertEquals(2, GraphQl.errorCount("""{"errors":[{"message":"a"},{"message":"b"}],"data":null}"""))
        assertNull(GraphQl.errorCount("""{"data":{"user":null}}"""))
        assertNull(GraphQl.errorCount("""{"errors":[],"data":{}}"""))
        assertEquals(1, GraphQl.errorCount("""[{"data":{}},{"errors":[{"message":"x"}]}]"""))
        assertNull(GraphQl.errorCount("""{"errors":[{"message":"cut off"""))
        assertNull(GraphQl.errorCount("plain text"))
        assertNull(GraphQl.errorCount(null))
    }

    @Test
    fun longNamesAreCapped() {
        val name = "Q" + "x".repeat(200)
        val op = GraphQl.fromDocument("query $name { a }", null)
        assertEquals(121, op?.name?.length)
    }
}
