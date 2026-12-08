package io.github.asterx5.kotlinspect.internal.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.asterx5.kotlinspect.CallState
import io.github.asterx5.kotlinspect.internal.Codecs
import io.github.asterx5.kotlinspect.internal.KotlinspectHost
import io.github.asterx5.kotlinspect.internal.callState
import io.github.asterx5.kotlinspect.internal.db.MessageDirections
import io.github.asterx5.kotlinspect.internal.db.MessageEntity
import io.github.asterx5.kotlinspect.internal.db.MessageSummary
import io.github.asterx5.kotlinspect.internal.db.MessageTypes
import io.github.asterx5.kotlinspect.internal.db.RecordEntity
import io.github.asterx5.kotlinspect.internal.formatBytes
import io.github.asterx5.kotlinspect.internal.formatElapsed
import io.github.asterx5.kotlinspect.internal.formatTime
import io.github.asterx5.kotlinspect.internal.formatTimestamp
import io.github.asterx5.kotlinspect.internal.uimodel.MessageFilter
import io.github.asterx5.kotlinspect.internal.uimodel.closeCodeMeaning
import io.github.asterx5.kotlinspect.internal.uimodel.directionLabel
import io.github.asterx5.kotlinspect.internal.uimodel.displayMethod
import io.github.asterx5.kotlinspect.internal.uimodel.filterMessages
import io.github.asterx5.kotlinspect.internal.uimodel.messageCounts
import io.github.asterx5.kotlinspect.internal.uimodel.messagesLabel
import io.github.asterx5.kotlinspect.internal.uimodel.messagePreview
import io.github.asterx5.kotlinspect.internal.uimodel.socketStatus
import io.github.asterx5.kotlinspect.internal.uimodel.sourceLabel
import io.ktor.util.date.getTimeMillis
import kotlinx.coroutines.delay

private enum class SocketTab { Messages, Handshake, Overview }

/**
 * One WebSocket connection: its state, its messages (newest first, live while open) and its
 * handshake. Opening a message shows it in full.
 */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("DEPRECATION")
@Composable
internal fun WebSocketScreen(
    host: KotlinspectHost,
    recordId: String,
    onBack: () -> Unit,
    onOpenMessage: (Long) -> Unit,
    onCopied: (String) -> Unit,
    onExport: (String) -> Unit,
) {
    val c = Ks.colors
    val record by remember(recordId) { host.record(recordId) }.collectAsState(null)
    val messages by remember(recordId) { host.messages(recordId) }.collectAsState(emptyList())
    var tab by remember { mutableStateOf(SocketTab.Messages) }
    var filter by remember { mutableStateOf(MessageFilter.All) }
    var query by remember { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val copy: (String, String) -> Unit = { label, text ->
        clipboard.setText(AnnotatedString(text))
        onCopied(label)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Action("‹ Calls", onClick = onBack)
            Spacer(Modifier.weight(1f))
            record?.let { r ->
                Action("Share as HAR") { onExport(r.id) }
                Spacer(Modifier.width(4.dp))
                Action("Copy URL", emphasized = true) { copy("URL", r.url) }
            }
        }
        val r = record
        if (r == null) {
            EmptyState("Connection not found", "It may have been cleared.")
            return
        }
        val shown = remember(messages, filter, query) { filterMessages(messages, query, filter) }
        val counts = remember(messages) { MessageFilter.entries.associateWith { f -> messages.count(f::matches) } }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp)) {
            item(key = "hero") { SocketHero(r) }
            item(key = "url") { UrlBlock(r, copy) }
            stickyHeader(key = "tabs") {
                Box(Modifier.fillMaxWidth().background(c.bg).padding(vertical = 10.dp)) {
                    Segmented(
                        listOf("Messages · ${messages.size}", "Handshake", "Overview"),
                        tab.ordinal,
                        { tab = SocketTab.entries[it] },
                    )
                }
            }
            when (tab) {
                SocketTab.Messages -> {
                    item(key = "filters") {
                        Column {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                MessageFilter.entries.forEach { f ->
                                    Chip(f.label, filter == f, counts[f] ?: 0) { filter = f }
                                }
                            }
                            SearchField(query, { query = it }, "Search messages", Modifier.padding(bottom = 8.dp))
                            if (r.messagesDropped > 0) {
                                KsText(
                                    "${r.messagesDropped} older messages were removed: each connection keeps its newest 1,000.",
                                    Ks.type.caption,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                            }
                        }
                    }
                    if (shown.isEmpty()) {
                        item(key = "no-messages") {
                            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                KsText(
                                    when {
                                        messages.isNotEmpty() -> "Nothing matches"
                                        r.callState == CallState.Pending -> "Waiting for messages…"
                                        else -> "No messages"
                                    },
                                    Ks.type.body,
                                    color = c.textMuted,
                                )
                            }
                        }
                    }
                    items(shown, key = { it.id }, contentType = { "message" }) { m ->
                        MessageRow(m, r.startedAt) { onOpenMessage(m.id) }
                    }
                }
                SocketTab.Handshake -> item(key = "handshake") { Handshake(r, copy) }
                SocketTab.Overview -> item(key = "overview") { SocketFacts(r) }
            }
        }
    }
}

@Composable
private fun SocketHero(r: RecordEntity) {
    val c = Ks.colors
    val state = r.callState
    val color = c.socketColor(state, r.closeCode)
    // An open connection's age ticks every second.
    var now by remember { mutableLongStateOf(getTimeMillis()) }
    LaunchedEffect(state) {
        while (state == CallState.Pending) {
            now = getTimeMillis()
            delay(1_000)
        }
    }
    val age = if (state == CallState.Pending) (now - r.startedAt).coerceAtLeast(0) else r.durationMs
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MethodBadge(r.displayMethod)
            Spacer(Modifier.width(8.dp))
            KsText(r.host, Ks.type.caption, maxLines = 1, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            if (state == CallState.Pending) {
                Box(Modifier.padding(bottom = 12.dp)) { Dot(color, 10.dp) }
                Spacer(Modifier.width(8.dp))
            }
            KsText(socketStatus(r), Ks.type.hero, color = color)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).padding(bottom = 4.dp)) {
                KsText(
                    when {
                        state == CallState.Pending -> "Connected"
                        r.closeCode != null -> closeCodeMeaning(r.closeCode!!) ?: "Closed"
                        else -> state.name
                    },
                    Ks.type.bodyStrong,
                    color = color,
                    maxLines = 1,
                )
                KsText(r.closeReason ?: r.protocol.orEmpty(), Ks.type.caption, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 4.dp)) {
                KsText(formatElapsed(age), Ks.type.monoStrong)
                KsText(messageCounts(r.messagesSent, r.messagesReceived), Ks.type.caption)
            }
        }
        r.error?.let {
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.error.copy(alpha = 0.12f)).padding(12.dp)) {
                KsText(it, Ks.type.monoSmall, color = c.error)
            }
        }
    }
}

@Composable
private fun MessageRow(m: MessageSummary, startedAt: Long, onClick: () -> Unit) {
    val c = Ks.colors
    val sent = m.direction == MessageDirections.SENT
    val tint = when {
        m.type == MessageTypes.CLOSE -> c.warn
        sent -> c.accent
        else -> c.ok
    }
    val preview = remember(m.id, m.preview) { messagePreview(m) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            KsText(if (sent) "↑" else "↓", Ks.type.bodyStrong, color = tint)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            KsText(
                preview,
                if (m.type == MessageTypes.TEXT) Ks.type.monoSmall else Ks.type.caption.copy(color = tint),
                maxLines = 2,
            )
            Spacer(Modifier.height(2.dp))
            KsText(
                listOfNotNull(
                    formatTime(m.timestamp),
                    "+" + formatElapsed((m.timestamp - startedAt).coerceAtLeast(0)),
                    if (m.type == MessageTypes.CLOSE) null else formatBytes(m.size),
                    if (m.truncated) "truncated" else null,
                ).joinToString("  ·  "),
                Ks.type.caption,
                maxLines = 1,
            )
        }
    }
    Hairline(Modifier.padding(start = 32.dp))
}

@Composable
private fun Handshake(r: RecordEntity, copy: (String, String) -> Unit) {
    val requestHeaders = remember(r.requestHeaders) { Codecs.decodeHeaders(r.requestHeaders) }
    val responseHeaders = remember(r.responseHeaders) { Codecs.decodeHeaders(r.responseHeaders) }
    Column {
        SectionLabel("Request headers · ${requestHeaders.size}", trailing = {
            if (requestHeaders.isNotEmpty()) Action("Copy") { copy("Headers", requestHeaders.joinToString("\n") { "${it.first}: ${it.second}" }) }
        })
        if (requestHeaders.isEmpty()) KsText("None", Ks.type.caption) else KeyValueTable(requestHeaders, stacked = true)
        SectionLabel("Response · ${r.statusCode?.let { "$it ${r.statusText.orEmpty()}".trim() } ?: "none"}", trailing = {
            if (responseHeaders.isNotEmpty()) Action("Copy") { copy("Headers", responseHeaders.joinToString("\n") { "${it.first}: ${it.second}" }) }
        })
        if (responseHeaders.isEmpty()) {
            KsText(if (r.callState == CallState.Pending) "Waiting for the server…" else r.error ?: "None", Ks.type.caption)
        } else {
            KeyValueTable(responseHeaders, stacked = true)
        }
    }
}

@Composable
private fun SocketFacts(r: RecordEntity) {
    Column {
        SectionLabel("Connection")
        KeyValueTable(
            listOfNotNull(
                "Started" to formatTimestamp(r.startedAt),
                r.responseStartedAt?.let { "Connected" to formatTime(it) },
                r.lastActivityAt?.let { "Last message" to formatTime(it) },
                r.completedAt?.let { "Ended" to formatTimestamp(it) },
                "State" to socketStatus(r),
                r.closeCode?.let { code -> "Close code" to (closeCodeMeaning(code)?.let { "$code · $it" } ?: code.toString()) },
                r.closeReason?.let { "Close reason" to it },
                "Sent" to messagesLabel(r.messagesSent),
                "Received" to messagesLabel(r.messagesReceived),
                if (r.messagesDropped > 0) "Removed" to "${r.messagesDropped} oldest" else null,
                "Stored" to formatBytes(r.messageBytes),
                "Source" to sourceLabel(r.source),
                "Protocol" to (r.protocol ?: "—"),
                r.serverIpAddress?.let { "Server" to it },
            ),
        )
    }
}

/** One message in full: pretty JSON when it is JSON, with copy. */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("DEPRECATION")
@Composable
internal fun MessageScreen(host: KotlinspectHost, messageId: Long, onBack: () -> Unit, onCopied: (String) -> Unit) {
    val c = Ks.colors
    val message by remember(messageId) { host.message(messageId) }.collectAsState(null)
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Action("‹ Messages", onClick = onBack)
            Spacer(Modifier.weight(1f))
            message?.payload?.let { text ->
                Action("Copy", emphasized = true) {
                    clipboard.setText(AnnotatedString(text))
                    onCopied("Message")
                }
            }
        }
        val m = message
        if (m == null) {
            EmptyState("Message not found", "It may have been cleared.")
            return
        }
        val body = rememberBody(if (m.type == MessageTypes.TEXT) m.payload else null, active = true)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp)) {
            item(key = "header") { MessageHeader(m) }
            if (m.type != MessageTypes.TEXT) return@LazyColumn
            item(key = "body-header") {
                SectionLabel("Text · ${formatBytes(m.size)}")
                if (m.truncated) KsText("Only the first ${formatBytes(m.payload?.encodeToByteArray()?.size?.toLong())} were kept.", Ks.type.caption, modifier = Modifier.padding(bottom = 6.dp))
                if (body.canPrettify) {
                    Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip("Pretty", body.pretty) { body.pretty = true }
                        Chip("Raw", !body.pretty) { body.pretty = false }
                    }
                }
            }
            val lines = body.highlighted?.lines
            if (m.payload.isNullOrEmpty()) {
                item(key = "empty") { KsText("Empty", Ks.type.caption) }
            } else if (lines == null) {
                item(key = "formatting") { CodeEdge(top = true); CodeEdge(top = false, text = "Formatting…") }
            } else {
                val gutter = lines.size.toString().length
                item(key = "code-top") { CodeEdge(top = true) }
                items(lines.size, key = { "line-$it" }, contentType = { "code-line" }) { index -> CodeLine(index + 1, gutter, lines[index]) }
                item(key = "code-bottom") { CodeEdge(top = false) }
            }
        }
    }
}

@Composable
private fun MessageHeader(m: MessageEntity) {
    val c = Ks.colors
    val sent = m.direction == MessageDirections.SENT
    val tint = if (m.type == MessageTypes.CLOSE) c.warn else if (sent) c.accent else c.ok
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        KsText(directionLabel(m.direction), Ks.type.hero, color = tint)
        Spacer(Modifier.height(4.dp))
        KsText(
            listOf(
                when (m.type) {
                    MessageTypes.TEXT -> "Text"
                    MessageTypes.BINARY -> "Binary"
                    else -> "Close frame"
                },
                formatTimestamp(m.timestamp).substringBefore(' ') + " " + formatTime(m.timestamp),
            ).joinToString("  ·  "),
            Ks.type.caption,
        )
        when (m.type) {
            MessageTypes.BINARY -> {
                Spacer(Modifier.height(16.dp))
                KsText("${formatBytes(m.size)} of binary data. Binary messages are listed with their size only.", Ks.type.body, color = c.textMuted)
            }
            MessageTypes.CLOSE -> {
                Spacer(Modifier.height(16.dp))
                KeyValueTable(
                    listOfNotNull(
                        "Code" to (m.closeCode?.let { code -> closeCodeMeaning(code)?.let { "$code · $it" } ?: code.toString() } ?: "None"),
                        "Reason" to (m.payload ?: "None"),
                    ),
                )
            }
        }
    }
}
