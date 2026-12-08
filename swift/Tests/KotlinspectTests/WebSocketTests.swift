import XCTest
import Network
@testable @_spi(KotlinspectAdapters) import Kotlinspect

/// A local WebSocket server on 127.0.0.1 (Network framework). It answers "close-me" with a close
/// frame (4000, "bye"), any other text with "echo:<text>", binary with the same bytes, and a
/// client's close with a close.
final class EchoServer: @unchecked Sendable {
    private let listener: NWListener
    private let queue = DispatchQueue(label: "kotlinspect.test.echo")
    private(set) var port: UInt16 = 0

    init() throws {
        let parameters = NWParameters.tcp
        let options = NWProtocolWebSocket.Options()
        options.autoReplyPing = true
        parameters.defaultProtocolStack.applicationProtocols.insert(options, at: 0)
        parameters.requiredLocalEndpoint = NWEndpoint.hostPort(host: "127.0.0.1", port: .any)
        listener = try NWListener(using: parameters)
    }

    /// Starts listening and returns once the port is known.
    func start() async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            var resumed = false
            listener.stateUpdateHandler = { [self] state in
                guard !resumed else { return }
                switch state {
                case .ready:
                    resumed = true
                    port = listener.port?.rawValue ?? 0
                    continuation.resume()
                case .failed(let error):
                    resumed = true
                    continuation.resume(throwing: error)
                default:
                    break
                }
            }
            listener.newConnectionHandler = { [self] connection in
                connection.start(queue: queue)
                receive(on: connection)
            }
            listener.start(queue: queue)
        }
    }

    func stop() {
        listener.cancel()
    }

    private func receive(on connection: NWConnection) {
        connection.receiveMessage { [self] data, context, _, error in
            guard error == nil,
                  let metadata = context?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata
            else {
                connection.cancel()
                return
            }
            switch metadata.opcode {
            case .text:
                let text = String(decoding: data ?? Data(), as: UTF8.self)
                if text == "close-me" {
                    send(Data("bye".utf8), opcode: .close, closeCode: .privateCode(4000), on: connection)
                    return
                }
                send(Data("echo:\(text)".utf8), opcode: .text, on: connection)
            case .binary:
                send(data ?? Data(), opcode: .binary, on: connection)
            case .close:
                send(Data(), opcode: .close, closeCode: metadata.closeCode, on: connection)
                return
            default:
                break
            }
            receive(on: connection)
        }
    }

    private func send(_ data: Data, opcode: NWProtocolWebSocket.Opcode, closeCode: NWProtocolWebSocket.CloseCode? = nil, on connection: NWConnection) {
        let metadata = NWProtocolWebSocket.Metadata(opcode: opcode)
        if let closeCode { metadata.closeCode = closeCode }
        let context = NWConnection.ContentContext(identifier: "echo", metadata: [metadata])
        connection.send(content: data, contentContext: context, isComplete: true, completion: .contentProcessed { _ in
            if opcode == .close { connection.cancel() }
        })
    }
}

final class WebSocketTests: XCTestCase {
    private static var started = false
    private var server: EchoServer!

    override func setUp() async throws {
        try await super.setUp()
        if !Self.started {
            // The same configuration as KotlinspectTests, whichever class runs first.
            var configuration = Configuration(enabled: true)
            configuration.retention = .inMemoryOnly
            configuration.maxBodyBytes = 64
            configuration.excludedHosts = ["excluded.kotlinspect.test"]
            Kotlinspect.start(configuration)
            Self.started = true
        }
        server = try EchoServer()
        try await server.start()
    }

    override func tearDown() async throws {
        server.stop()
        try await super.tearDown()
    }

    private func url(_ query: String) -> URL { URL(string: "ws://127.0.0.1:\(server.port)/live?\(query)")! }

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
        try await socket.send(.string("ping"))
        guard case .string(let reply) = try await socket.receive() else { return XCTFail("expected text") }
        XCTAssertEqual(reply, "echo:ping", "the app gets the server's reply unchanged")
        try await socket.send(.data(Data([1, 2, 3])))
        guard case .data(let bytes) = try await socket.receive() else { return XCTFail("expected data") }
        XCTAssertEqual(bytes, Data([1, 2, 3]))
        socket.cancel(with: .normalClosure, reason: Data("done".utf8))

        let entry = try await socketEntry("case=conversation", messages: 4)
        XCTAssertNotNil(entry, "the socket was exported with its four messages")
        XCTAssertEqual(entry?["_resourceType"] as? String, "websocket")
        XCTAssertEqual((entry?["response"] as? [String: Any])?["status"] as? Int, 101)
        let messages = entry?["_webSocketMessages"] as? [[String: Any]] ?? []
        XCTAssertEqual(messages.map { $0["type"] as? String }, ["send", "receive", "send", "receive"])
        XCTAssertEqual(messages.map { $0["opcode"] as? Int }, [1, 1, 2, 2])
        XCTAssertEqual(messages.first?["data"] as? String, "ping")
        XCTAssertEqual(messages[1]["data"] as? String, "echo:ping")
    }

    func testServerCloseIsRecorded() async throws {
        let socket = URLSession(configuration: .default).kotlinspectWebSocket(with: url("case=server-close"))
        socket.resume()
        try await socket.send(.string("close-me"))
        do {
            _ = try await socket.receive()
        } catch {
            // The server closed: receive fails, as it does without Kotlinspect.
        }
        let entry = try await socketEntry("case=server-close", messages: 1)
        XCTAssertNotNil(entry)
        XCTAssertNil(entry?["_error"], "a close is not an error")
    }

    func testWrapperForwardsToTheTask() async throws {
        let task = URLSession(configuration: .default).webSocketTask(with: url("case=forward"))
        let socket = KotlinspectWebSocket(task)
        XCTAssertTrue(socket.task === task)
        socket.resume()
        XCTAssertEqual(task.state, .running)
        try await socket.send(.string("x"))
        _ = try await socket.receive()
        socket.cancel()
        let entry = try await socketEntry("case=forward", messages: 2)
        XCTAssertNotNil(entry)
    }
}
