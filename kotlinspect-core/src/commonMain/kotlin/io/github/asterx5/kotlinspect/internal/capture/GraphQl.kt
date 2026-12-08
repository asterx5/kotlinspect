package io.github.asterx5.kotlinspect.internal.capture

import io.ktor.http.Url
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Recognizes GraphQL operations in captured requests, from any capture source, and counts errors
 * in their responses. It only labels records: requests and responses are never changed.
 *
 * A request is GraphQL when it carries a well-formed GraphQL document (in a JSON body's "query",
 * an application/graphql body, or a "query" URL parameter), or an automatic persisted query
 * (extensions.persistedQuery without a document). A "query" field that is not a document, such as
 * a search string, does not count.
 */
internal object GraphQl {
    const val QUERY: String = "query"
    const val MUTATION: String = "mutation"
    const val SUBSCRIPTION: String = "subscription"

    /** A persisted query sent by hash only: its type is not in the request. */
    const val PERSISTED: String = "persisted"

    private const val MAX_NAME = 120
    private const val MAX_BATCH_NAMES = 3

    class Operation(val type: String, val name: String?)

    fun detect(url: String, contentType: String?, body: String?): Operation? = runCatching {
        val baseType = contentType?.substringBefore(';')?.trim()?.lowercase()
        val fromBody = when {
            body == null -> null
            baseType == "application/graphql" -> fromDocument(body, null)
            body.trimStart().let { it.startsWith("{") || it.startsWith("[") } -> fromJsonBody(body)
            else -> null
        }
        fromBody ?: fromUrl(url)
    }.getOrNull()

    /** The number of errors a GraphQL response reports, or null when it reports none. */
    fun errorCount(body: String?): Int? = runCatching {
        val text = body?.trimStart() ?: return null
        if (!text.startsWith("{") && !text.startsWith("[")) return null
        val total = when (val json = Json.parseToJsonElement(text)) {
            is JsonObject -> errors(json)
            is JsonArray -> json.sumOf { (it as? JsonObject)?.let(::errors) ?: 0 }
            else -> 0
        }
        total.takeIf { it > 0 }
    }.getOrNull()

    private fun errors(o: JsonObject): Int = (o["errors"] as? JsonArray)?.size ?: 0

    private fun fromJsonBody(body: String): Operation? {
        return when (val json = Json.parseToJsonElement(body)) {
            is JsonObject -> fromRequestObject(json)
            is JsonArray -> {
                // A batch: every element must be an operation.
                val ops = json.map { element -> (element as? JsonObject)?.let(::fromRequestObject) ?: return null }
                if (ops.isEmpty()) return null
                val names = ops.mapNotNull { it.name }
                val name = when {
                    names.isEmpty() -> null
                    names.size <= MAX_BATCH_NAMES -> names.joinToString(", ")
                    else -> names.take(MAX_BATCH_NAMES).joinToString(", ") + " +${names.size - MAX_BATCH_NAMES}"
                }
                Operation(ops.first().type, name)
            }
            else -> null
        }
    }

    private fun fromRequestObject(o: JsonObject): Operation? {
        val operationName = o["operationName"].string()
        val query = o["query"].string()
        if (query != null) return fromDocument(query, operationName)
        val extensions = o["extensions"] as? JsonObject
        if (extensions?.get("persistedQuery") is JsonObject) return Operation(PERSISTED, operationName?.cap())
        return null
    }

    private fun fromUrl(url: String): Operation? {
        val params = runCatching { Url(url).parameters }.getOrNull() ?: return null
        val operationName = params["operationName"]?.takeIf { it.isNotBlank() }
        val query = params["query"]
        if (query != null) return fromDocument(query, operationName)
        val extensions = params["extensions"] ?: return null
        val parsed = runCatching { Json.parseToJsonElement(extensions) as? JsonObject }.getOrNull()
        return if (parsed?.get("persistedQuery") is JsonObject) Operation(PERSISTED, operationName?.cap()) else null
    }

    /** The operation a document runs: [operationName]'s, else its first. Null when not a document. */
    fun fromDocument(document: String, operationName: String?): Operation? {
        val operations = Scanner(document).operations() ?: return null
        if (operations.isEmpty()) return null
        val chosen = operationName?.let { name -> operations.firstOrNull { it.name == name } } ?: operations.first()
        return Operation(chosen.type, (operationName ?: chosen.name)?.cap())
    }

    private fun JsonElement?.string(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun String.cap(): String = if (length > MAX_NAME) take(MAX_NAME) + "…" else this

    /**
     * Reads the top-level definitions of a GraphQL document, just far enough to name its
     * operations: selection sets, variables, directives and fragments are skipped as balanced
     * groups, honoring strings, block strings and comments.
     */
    private class Scanner(private val doc: String) {
        private var i = 0
        private val n = doc.length

        /** The operations defined in the document, or null when it is not a well-formed document. */
        fun operations(): List<Operation>? {
            val out = mutableListOf<Operation>()
            while (true) {
                skipIgnored()
                if (i >= n) return out
                if (doc[i] == '{') {
                    // Shorthand query: a bare selection set.
                    if (!skipGroup()) return null
                    out += Operation(QUERY, null)
                    continue
                }
                when (val keyword = name() ?: return null) {
                    QUERY, MUTATION, SUBSCRIPTION -> {
                        skipIgnored()
                        val opName = if (i < n && doc[i] != '{' && doc[i] != '(' && doc[i] != '@') name() ?: return null else null
                        if (!toSelectionSet() || !skipGroup()) return null
                        out += Operation(keyword, opName)
                    }
                    "fragment" -> if (!toSelectionSet() || !skipGroup()) return null
                    else -> return null
                }
            }
        }

        /** Moves to a definition's selection set, past variables, directives and type conditions. */
        private fun toSelectionSet(): Boolean {
            while (true) {
                skipIgnored()
                if (i >= n) return false
                when (doc[i]) {
                    '{' -> return true
                    '(' -> if (!skipGroup()) return false
                    '@' -> {
                        i++
                        name() ?: return false
                    }
                    else -> name() ?: return false
                }
            }
        }

        private fun skipIgnored() {
            while (i < n) {
                val c = doc[i]
                when {
                    c == '#' -> skipComment()
                    c.isWhitespace() || c == ',' || c == '﻿' -> i++
                    else -> return
                }
            }
        }

        private fun skipComment() {
            while (i < n && doc[i] != '\n' && doc[i] != '\r') i++
        }

        private fun name(): String? {
            if (i >= n || !(doc[i] == '_' || doc[i].isAsciiLetter())) return null
            val start = i
            while (i < n && (doc[i] == '_' || doc[i].isAsciiLetter() || doc[i] in '0'..'9')) i++
            return doc.substring(start, i)
        }

        private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

        /** Skips the balanced group opened at the cursor ('{' or '('); false when it never closes. */
        private fun skipGroup(): Boolean {
            val open = doc[i]
            val close = if (open == '{') '}' else ')'
            var depth = 0
            while (i < n) {
                val c = doc[i]
                when {
                    c == '#' -> {
                        skipComment()
                        continue
                    }
                    doc.startsWith("\"\"\"", i) -> {
                        val end = doc.indexOf("\"\"\"", i + 3)
                        if (end < 0) return false
                        i = end + 3
                        continue
                    }
                    c == '"' -> {
                        i++
                        while (i < n && doc[i] != '"') i += if (doc[i] == '\\') 2 else 1
                        if (i >= n) return false
                    }
                    c == open -> depth++
                    c == close -> {
                        depth--
                        if (depth == 0) {
                            i++
                            return true
                        }
                    }
                }
                i++
            }
            return false
        }
    }
}
