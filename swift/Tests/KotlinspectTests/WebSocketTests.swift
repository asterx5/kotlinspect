import XCTest
@testable @_spi(KotlinspectAdapters) import Kotlinspect

/// KotlinspectWebSocket against the echo server CI runs on the host
/// (.github/scripts/ws-echo-server.py on port 8765; the simulator shares 127.0.0.1). It says
/// "hello" first, answers text with "echo:<text>", binary with the same bytes, and "close-me" with
/// a close frame (4000, "bye").
final class WebSocketTests: XCTestCase {
    private static var started = false

    override func setUp() {
        super.setUp()
        if !Self.started {
            // The same configuration as KotlinspectTests, whichever class runs first.
            var configuration = Configuration(enabled: true)
            configuration.retention = .inMemoryOnly
            configuration.maxBodyBytes = 64
            configuration.excludedHosts = ["excluded.kotlinspect.test"]
            Kotlinspect.start(configuration)
            Self.started = true
        }
    }

    private func url(_ query: String) -> URL { URL(string: "ws://127.0.0.1:8765/live?\(query)")! }

    private func text(_ message: URLSessionWebSocketTask.Message) -> String? {
        if case .string(let text) = message { return text }
        return nil
    }

    /// The HAR entry whose URL contains `marker`, once it has `messages` messages.
    private func socketEntry(_ marker: String, messages: Int) async throws -> [String: Any]? {
        for _ in 0..<50 {
            let file = try await Kotlinspect.exportHAR(options: .init(includePending: false))
            let json = try JSONSerialization.jsonObject(with: Data(contentsOf: file)) as! [String: Any]
            let entries = (json["log"] as! [String: Any])["entries"] as! [[String: Any]]
            if let entry = entries.first(where: { (($0["request"] as! [String: Any])["url"] as! String).contains(marker) }),
               (entry["_webSocketMessages"] as? [[String: Any]])?.count == messages {
                return entry
            }
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        return nil
    }

    func testConversationIsRecorded() async throws {
        let socket = URLSession(configuration: .default).kotlinspectWebSocket(with: url("case=conversation"))
        socket.resume()
        let greeting = try await socket.receive()
        XCTAssertEqual(text(greeting), "hello", "is the echo server running? (\(url("")))")
        try await socket.send(.string("ping"))
        let reply = try await socket.receive()
        XCTAssertEqual(text(reply), "echo:ping", "the app gets the server's reply unchanged")
        try await socket.send(.data(Data([1, 2, 3])))
        guard case .data(let bytes) = try await socket.receive() else { return XCTFail("expected data") }
        XCTAssertEqual(bytes, Data([1, 2, 3]))
        socket.cancel(with: .normalClosure, reason: Data("done".utf8))

        let entry = try await socketEntry("case=conversation", messages: 5)
        XCTAssertNotNil(entry, "the socket was exported with its five messages")
        XCTAssertEqual(entry?["_resourceType"] as? String, "websocket")
        XCTAssertEqual((entry?["response"] as? [String: Any])?["status"] as? Int, 101)
        let messages = entry?["_webSocketMessages"] as? [[String: Any]] ?? []
        XCTAssertEqual(messages.map { $0["type"] as? String }, ["receive", "send", "receive", "send", "receive"])
        XCTAssertEqual(messages.map { $0["opcode"] as? Int }, [1, 1, 1, 2, 2])
        XCTAssertEqual(messages[1]["data"] as? String, "ping")
        XCTAssertEqual(messages[2]["data"] as? String, "echo:ping")
    }

    func testServerCloseIsRecorded() async throws {
        let socket = URLSession(configuration: .default).kotlinspectWebSocket(with: url("case=server-close"))
        socket.resume()
        _ = try await socket.receive()
        try await socket.send(.string("close-me"))
        do {
            _ = try await socket.receive()
        } catch {
            // The server closed: receive fails, as it does without Kotlinspect.
        }
        let entry = try await socketEntry("case=server-close", messages: 2)
        XCTAssertNotNil(entry)
        XCTAssertNil(entry?["_error"], "a close is not an error")
    }

    /// The automatic capture must leave WebSocket tasks alone (it used to take over their
    /// handshake as an http request, which broke the connection).
    func testPlainWebSocketTasksStillWorkOnCapturedSessions() async throws {
        for session in [URLSession.shared, URLSession(configuration: .default), URLSession(configuration: .ephemeral)] {
            let task = session.webSocketTask(with: url("case=plain"))
            task.resume()
            let greeting = try await withCheckedThrowingContinuation { (c: CheckedContinuation<URLSessionWebSocketTask.Message, Error>) in
                task.receive { c.resume(with: $0) }
            }
            XCTAssertEqual(text(greeting), "hello")
            task.cancel(with: .normalClosure, reason: nil)
        }
    }

    func testWrapperForwardsToTheTask() async throws {
        let task = URLSession(configuration: .default).webSocketTask(with: url("case=forward"))
        let socket = KotlinspectWebSocket(task)
        XCTAssertTrue(socket.task === task)
        socket.resume()
        XCTAssertEqual(task.state, .running)
        _ = try await socket.receive()
        try await socket.send(.string("x"))
        _ = try await socket.receive()
        socket.cancel()
        let entry = try await socketEntry("case=forward", messages: 3)
        XCTAssertNotNil(entry)
    }
}
