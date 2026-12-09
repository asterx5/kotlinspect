# Kotlinspect in pure iOS apps (Swift package)

Use this for an iOS app with no Kotlin at all: Swift with SwiftUI or UIKit, networking through
URLSession, Alamofire or Moya. The app needs no Kotlin, Gradle or CocoaPods; the package carries a
prebuilt engine. Kotlin Multiplatform apps must not add the package (two Kotlin runtimes); they
follow the Gradle steps and `ios-native.md`.

Requirements: iOS 14 or newer, Xcode with Swift 5.9 or newer. It runs on devices and Apple Silicon
simulators; Intel (x86_64) simulators are not supported.

## 1. Add the package

In Xcode: File > Add Package Dependencies > `https://github.com/asterx5/kotlinspect`, a release
version, product **Kotlinspect**, added to the app target. For a beta version use the rule
**Exact Version** (`exact: "1.0.0-beta13"`): "Up to Next Major" never resolves a prerelease. Check
the latest version on https://github.com/asterx5/kotlinspect/releases.

With a `Package.swift` or XcodeGen, the same URL and product:

```swift
.package(url: "https://github.com/asterx5/kotlinspect", exact: "1.0.0-beta13"),
// target dependencies:
.product(name: "Kotlinspect", package: "kotlinspect"),
```

## 2. Nothing else is required in Debug builds

The package starts itself after launch and records `URLSession.shared` and every session built from
`.default` or `.ephemeral` configurations. Run a Debug build: the bubble appears and counts calls.
If it does not, add one line early (the `App` initializer or `application(_:didFinishLaunching...)`):

```swift
import Kotlinspect
Kotlinspect.start()
```

Use `start` with a `Configuration` for redaction (`redactedHeaders`), `excludedHosts` (for example a
host with certificate pinning), `retention`, `maxBodyBytes` or `showOverlayAutomatically = false`.

## 3. Alamofire and Moya

Nothing to add. Alamofire's `Session` (and so Moya's providers) build their URLSession from
`.default`, so the automatic capture records their calls like any other. Don't change how the app
creates its sessions. Only a session made from a configuration built some other way, or a
background session, is not recorded.

If a host with certificate pinning misbehaves under the automatic capture, put it in
`excludedHosts`. (A separate Alamofire adapter package exists in the repository but is not
published yet; don't add it.)

## 4. WebSocket tasks

URLSession WebSocket tasks are not captured automatically. Where the app creates one, open it
through the wrapper and send and receive with the wrapper (it forwards to the task):

```swift
let socket = session.kotlinspectWebSocket(with: url)   // or KotlinspectWebSocket(existingTask)
socket.resume()
try await socket.send(.string("hello"))
let reply = try await socket.receive()
```

## 5. Optional

- Sessions: `Kotlinspect.startSession("Checkout")`, `request.kotlinspectSession(id)`.
- SwiftUI: `.kotlinspectOverlay()` to place the bubble, `KotlinspectInspectorView()` to embed the
  inspector, `Kotlinspect.openInspector()` from a debug button.
- HAR: `try await Kotlinspect.exportHAR()` returns a file URL.
- Logs: `Kotlog.d("Tag", "message", layer: "datasource")`.

## Notes

- Release builds do nothing unless the app calls `Kotlinspect.start(Configuration(enabled: true))`
  with `allowInRelease = true`.
- iOS 14 or newer.
- The automatic capture re-issues requests on its own session, so custom URLCache, cookie storage
  and timeouts of the app's session don't apply to them; put a host in `excludedHosts` if that
  matters.
- Not captured: background sessions, stream tasks, `file:` and `data:` URLs, WebSocket tasks that
  don't go through `KotlinspectWebSocket`.

## 6. Verify

Build and run a Debug build on a simulator or device and make a request: the bubble shows a count,
a toast appears, and tapping the bubble opens the inspector with the call. If nothing appears:

- It is a Release build: Kotlinspect is off there by default.
- The package was added to a different target than the app.
- The request is made before launch finished: call `Kotlinspect.start()` early.
- The session is a background session or built from a custom configuration (see Notes).
- "Could not resolve package dependencies" on a beta: use Exact Version.
