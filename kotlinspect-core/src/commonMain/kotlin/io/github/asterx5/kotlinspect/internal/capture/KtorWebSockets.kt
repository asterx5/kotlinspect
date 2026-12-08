package io.github.asterx5.kotlinspect.internal.capture

import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readReason
import kotlinx.coroutines.channels.ChannelIterator
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel

/**
 * Records the frames of a Ktor WebSocket session as the app sends and receives them.
 *
 * The app gets a [DefaultClientWebSocketSession] over this delegate. Everything is the original
 * session's (lifecycle, close, ping, flush, extensions); only [incoming], [outgoing] and [send]
 * are wrapped, and the wrappers forward every call to the original channels, so buffering,
 * cancellation, closing and invokeOnClose behave exactly as without Kotlinspect. Frames are
 * recorded when the app takes them from [incoming] (receive, receiveCatching, tryReceive or
 * iteration, which covers for loops, consumeEach and the flow adapters) and when it sends them.
 * Select clauses (onReceive, onSend) pass through unrecorded.
 */
internal class RecordingWebSocketSession(
    private val delegate: DefaultWebSocketSession,
    private val onSent: (Frame) -> Unit,
    onReceived: (Frame) -> Unit,
) : DefaultWebSocketSession by delegate {
    override val incoming: ReceiveChannel<Frame> = RecordingReceiveChannel(delegate.incoming, onReceived)

    override val outgoing: SendChannel<Frame> = RecordingSendChannel(delegate.outgoing, onSent)

    override suspend fun send(frame: Frame) {
        // A close frame is recorded first: sending it may end the session, and the record with it.
        if (frame is Frame.Close) onSent(frame)
        delegate.send(frame)
        if (frame !is Frame.Close) onSent(frame)
    }
}

private class RecordingReceiveChannel(
    private val upstream: ReceiveChannel<Frame>,
    private val onFrame: (Frame) -> Unit,
) : ReceiveChannel<Frame> by upstream {
    override suspend fun receive(): Frame = upstream.receive().also(onFrame)

    override suspend fun receiveCatching(): ChannelResult<Frame> =
        upstream.receiveCatching().also { result -> result.getOrNull()?.let(onFrame) }

    override fun tryReceive(): ChannelResult<Frame> =
        upstream.tryReceive().also { result -> result.getOrNull()?.let(onFrame) }

    override fun iterator(): ChannelIterator<Frame> = RecordingIterator(upstream.iterator(), onFrame)
}

private class RecordingIterator(
    private val upstream: ChannelIterator<Frame>,
    private val onFrame: (Frame) -> Unit,
) : ChannelIterator<Frame> by upstream {
    override fun next(): Frame = upstream.next().also(onFrame)
}

private class RecordingSendChannel(
    private val upstream: SendChannel<Frame>,
    private val onFrame: (Frame) -> Unit,
) : SendChannel<Frame> by upstream {
    override suspend fun send(element: Frame) {
        if (element is Frame.Close) onFrame(element)
        upstream.send(element)
        if (element !is Frame.Close) onFrame(element)
    }

    override fun trySend(element: Frame): ChannelResult<Unit> =
        upstream.trySend(element).also { if (it.isSuccess) onFrame(element) }
}

/** The code and reason of a close frame, or nulls when it carries none. */
internal fun Frame.Close.codeAndReason(): Pair<Int?, String?> {
    val reason = runCatching { readReason() }.getOrNull() ?: return null to null
    return reason.code.toInt() to reason.message.takeIf { it.isNotEmpty() }
}

/** Wraps [session] so its frames are recorded; the app keeps using the result like the original. */
internal fun recordingSession(
    session: DefaultClientWebSocketSession,
    onSent: (Frame) -> Unit,
    onReceived: (Frame) -> Unit,
): DefaultClientWebSocketSession =
    DefaultClientWebSocketSession(session.call, RecordingWebSocketSession(session, onSent, onReceived))
