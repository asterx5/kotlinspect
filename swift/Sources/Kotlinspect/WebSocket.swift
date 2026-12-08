import Foundation
@_implementationOnly import KotlinspectCore

/// Records a `URLSessionWebSocketTask` in Kotlinspect: the handshake, every message sent and
/// received, and how the connection ended. The automatic URLSession capture can't see WebSocket
/// tasks, so open them through this wrapper and send and receive with it:
///
/// ```swift
/// let socket = URLSession.shared.kotlinspectWebSocket(with: URL(string: "wss://example.com/live")!)
/// socket.resume()
/// try await socket.send(.string("hello"))
/// let reply = try await socket.receive()
/// socket.cancel(with: .normalClosure, reason: nil)
/// ```
///
/// Everything is forwarded to the task, which stays available as `task`. Messages are recorded
/// when a send completes and when a receive delivers them. When Kotlinspect is disabled (Release
/// builds) nothing is recorded.
public final class KotlinspectWebSocket: @unchecked Sendable {
    /// The wrapped task. Sending or receiving on it directly bypasses the recording.
    public let task: URLSessionWebSocketTask

    // A KSWebSocketHandle; typed loosely so the Kotlin type stays out of this public class.
    private let handle: AnyObject
    private let lock = NSLock()
    private var opened = false
    private var ended = false
    // Held until the connection ends: they record its end even if the app stops receiving.
    private var observations: [NSKeyValueObservation] = []

    private var ks: KSWebSocketHandle { handle as! KSWebSocketHandle }

    /// Wraps `task` and starts its record. Pass `session` to record into a Kotlinspect session
    /// other than the active one (a request tagged with `kotlinspectSession(_:)` also works).
    public init(_ task: URLSessionWebSocketTask, session: SessionID? = nil) {
        self.task = task
        let request = task.originalRequest ?? task.currentRequest
        let headers = request?.allHTTPHeaderFields ?? [:]
        let names = Array(headers.keys)
        let tagged = request.flatMap { URLProtocol.property(forKey: RequestKeys.session, in: $0) as? String }
        handle = KSBridge.shared.beginWebSocket(
            url: request?.url?.absoluteString ?? "",
            headerNames: names,
            headerValues: names.map { headers[$0] ?? "" },
            startedAtEpochMillis: Int64(Date().timeIntervalSince1970 * 1000),
            source: "urlsession",
            sessionId: session?.rawValue ?? tagged
        )
        guard KSBridge.shared.isEnabled else { return }
        let responseObservation = task.observe(\.response, options: [.new]) { [self] _, _ in markOpened() }
        let stateObservation = task.observe(\.state, options: [.new]) { [self] task, _ in
            if task.state == .completed { taskCompleted() }
        }
        lock.lock()
        observations = [responseObservation, stateObservation]
        lock.unlock()
    }

    public func resume() {
        task.resume()
    }

    public func send(_ message: URLSessionWebSocketTask.Message, completionHandler: @escaping @Sendable (Error?) -> Void) {
        task.send(message) { [self] error in
            if error == nil {
                markOpened()
                if !isEnded {
                    switch message {
                    case .string(let text): ks.sentText(text: text)
                    case .data(let data): ks.sentBinary(size: Int64(data.count))
                    @unknown default: break
                    }
                }
            }
            completionHandler(error)
        }
    }

    public func send(_ message: URLSessionWebSocketTask.Message) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            send(message) { error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume() }
            }
        }
    }

    public func receive(completionHandler: @escaping @Sendable (Result<URLSessionWebSocketTask.Message, Error>) -> Void) {
        task.receive { [self] result in
            switch result {
            case .success(let message):
                markOpened()
                if !isEnded {
                    switch message {
                    case .string(let text): ks.receivedText(text: text)
                    case .data(let data): ks.receivedBinary(size: Int64(data.count))
                    @unknown default: break
                    }
                }
            case .failure(let error):
                receiveFailed(error)
            }
            completionHandler(result)
        }
    }

    public func receive() async throws -> URLSessionWebSocketTask.Message {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<URLSessionWebSocketTask.Message, Error>) in
            receive { result in continuation.resume(with: result) }
        }
    }

    public func sendPing(pongReceiveHandler: @escaping @Sendable (Error?) -> Void) {
        task.sendPing(pongReceiveHandler: pongReceiveHandler)
    }

    /// Closes the connection with a close frame, recorded as sent by the app.
    public func cancel(with closeCode: URLSessionWebSocketTask.CloseCode, reason: Data?) {
        let text = reason.flatMap { String(data: $0, encoding: .utf8) }
        let code = Int32(closeCode.rawValue)
        if !isEnded { ks.sentClose(code: code, reason: text) }
        task.cancel(with: closeCode, reason: reason)
        end { $0.closed(code: code, reason: text) }
    }

    /// Cancels the connection without a close frame.
    public func cancel() {
        task.cancel()
        end { $0.cancelled() }
    }

    // MARK: Recording

    private var isEnded: Bool {
        lock.lock()
        defer { lock.unlock() }
        return ended
    }

    /// Records the handshake response once it is known.
    private func markOpened() {
        guard let http = task.response as? HTTPURLResponse else { return }
        lock.lock()
        if opened || ended {
            lock.unlock()
            return
        }
        opened = true
        lock.unlock()
        let (names, values) = Self.headers(http)
        ks.opened(
            statusCode: Int32(http.statusCode),
            statusText: HTTPURLResponse.localizedString(forStatusCode: http.statusCode),
            headerNames: names,
            headerValues: values,
            httpVersion: nil
        )
    }

    private func receiveFailed(_ error: Error) {
        if task.closeCode != .invalid {
            taskCompleted()
        } else if (error as? URLError)?.code == .cancelled {
            end { $0.cancelled() }
        } else {
            fail(error)
        }
    }

    /// The task ended: a close from the server, a failure, or a close the app already recorded.
    private func taskCompleted() {
        let closeCode = task.closeCode
        if closeCode != .invalid {
            let code = Int32(closeCode.rawValue)
            let reason = task.closeReason.flatMap { String(data: $0, encoding: .utf8) }
            end {
                $0.receivedClose(code: code, reason: reason)
                $0.closed(code: code, reason: reason)
            }
        } else if let error = task.error {
            if (error as? URLError)?.code == .cancelled {
                end { $0.cancelled() }
            } else {
                fail(error)
            }
        } else {
            end { $0.closed(code: -1, reason: nil) }
        }
    }

    private func fail(_ error: Error) {
        lock.lock()
        let wasOpened = opened
        lock.unlock()
        // A refused handshake keeps its status, such as 401 or 404.
        if !wasOpened, let http = task.response as? HTTPURLResponse, http.statusCode != 101 {
            let (names, values) = Self.headers(http)
            end { $0.failed(error: error.localizedDescription, statusCode: Int32(http.statusCode), headerNames: names, headerValues: values) }
        } else {
            end { $0.failed(error: error.localizedDescription, statusCode: -1, headerNames: [], headerValues: []) }
        }
    }

    /// Runs `record` once, for whichever end is seen first, and stops observing the task.
    private func end(_ record: (KSWebSocketHandle) -> Void) {
        lock.lock()
        if ended {
            lock.unlock()
            return
        }
        ended = true
        let done = observations
        observations = []
        lock.unlock()
        record(ks)
        done.forEach { $0.invalidate() }
    }

    private static func headers(_ http: HTTPURLResponse) -> ([String], [String]) {
        let headers = http.allHeaderFields.reduce(into: [String: String]()) { $0["\($1.key)"] = "\($1.value)" }
        let names = Array(headers.keys)
        return (names, names.map { headers[$0] ?? "" })
    }
}

extension URLSession {
    /// A WebSocket task on this session, recorded in Kotlinspect. Call `resume()` to connect.
    public func kotlinspectWebSocket(with url: URL, protocols: [String] = [], session: SessionID? = nil) -> KotlinspectWebSocket {
        KotlinspectWebSocket(protocols.isEmpty ? webSocketTask(with: url) : webSocketTask(with: url, protocols: protocols), session: session)
    }

    /// A WebSocket task for `request` on this session, recorded in Kotlinspect.
    public func kotlinspectWebSocket(with request: URLRequest, session: SessionID? = nil) -> KotlinspectWebSocket {
        KotlinspectWebSocket(webSocketTask(with: request), session: session)
    }
}
