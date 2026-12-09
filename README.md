# Kotlinspect

[![Maven Central](https://img.shields.io/maven-central/v/io.github.asterx5/kotlinspect?label=Maven%20Central&include_prereleases)](https://central.sonatype.com/artifact/io.github.asterx5/kotlinspect)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

> **Breaking change in the release after 1.0.0-beta12: `KtLog` is now `Kotlog`.**
> The logging API was renamed to match the Kotlog feature name. Functions and
> parameters are unchanged, so a project-wide find-and-replace of `KtLog` with
> `Kotlog` (including imports) is all that's needed:
>
> ```kotlin
> // Before
> import io.github.asterx5.kotlog.KtLog
> KtLog.d("Auth", "Token refreshed")
>
> // After
> import io.github.asterx5.kotlog.Kotlog
> Kotlog.d("Auth", "Token refreshed")
> ```

Latest: **1.0.0-beta13**. See the [changelog](CHANGELOG.md).

A network inspector for Kotlin Multiplatform apps that use Ktor (and OkHttp or Retrofit on Android and desktop). Add one dependency and every HTTP call shows up in a floating bubble, a toast, and a full inspector screen on **Android, iOS and Desktop**. It is off in release builds by default.

- **Capture**: method, URL, headers, bodies, status, timing and failures, including in-flight and cancelled calls. Large bodies are truncated, binary bodies are skipped, and streaming responses are passed through untouched.
- **WebSockets**: every message sent and received, live, with how the connection ended. An open socket rises to the top of the list with each message. See [WebSockets](#websockets).
- **GraphQL**: operations are recognized automatically and listed by name (`GetUser`, `AddTodo`), with their type; a response with `errors` counts as an error even with status 200. See [GraphQL](#graphql).
- **Redaction**: `Authorization`, `Proxy-Authorization`, `Cookie` and `Set-Cookie` are hidden by default. You can redact more headers, query parameters or body content.
- **Sessions**: group calls per launch, under a fixed name, or manually, and tag single requests or whole coroutines.
- **Storage**: a private Room database with retention by age, count or size, or memory only.
- **UI**: a draggable bubble (count, in-flight ring, error tint, log count), toasts, and an inspector with Network and Logs tabs, search, filters, pretty-printed JSON and *Copy as cURL*. Compose and native iOS (UIKit) have the same features.
- **Logging**: `Kotlog.d(TAG, "message", "datasource")` prints the platform way and shows in a Logs tab with tag, layer and level filters. See [Kotlog](#logging-with-kotlog).
- **API**: observe counts and calls as `Flow`s to build your own indicators.

## For AI agents

A ready-made skill teaches coding agents (Claude Code, and other agents that read `SKILL.md`
skills) how to add Kotlinspect to a project: picking the right artifact, adding the dependency in
the right module, installing the plugin, logging with Kotlog, and the iOS-without-Compose setup.

- **Download:** [`kotlinspect-skill.zip`](https://github.com/asterx5/kotlinspect/releases/latest/download/kotlinspect-skill.zip) from the latest release.
- **Install for Claude Code:** unzip it into `~/.claude/skills/` (all your projects) or `.claude/skills/` in one project, so you get `skills/kotlinspect/SKILL.md`.
- Then ask the agent something like *"add Kotlinspect to this app so I can see its network calls"*.

The skill's source is in [`skills/kotlinspect`](skills/kotlinspect).

## Installation

Kotlinspect comes in two artifacts:

| Artifact | Contains | Use it when |
|---|---|---|
| `io.github.asterx5:kotlinspect` | Everything, with a Compose UI (bubble, toast, inspector) | Your app uses Compose Multiplatform or Jetpack Compose |
| `io.github.asterx5:kotlinspect-core` | Capture, storage, sessions, the API and the **native iOS UI**. No Compose at all | Your iOS app uses SwiftUI or UIKit, or you only need capture |
| `io.github.asterx5:kotlog` | Just the `Kotlog` logging API, no dependencies | Modules that only log (both artifacts above include it) |

`kotlinspect` includes `kotlinspect-core`, so you only ever add one of them.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        mavenLocal() // only needed for local builds
    }
}

// build.gradle.kts of your shared module
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("io.github.asterx5:kotlinspect:1.0.0-beta13")
        }
    }
}
```

To use a local build in your other projects:

```bash
./gradlew :kotlog:publishToMavenLocal :kotlinspect-core:publishToMavenLocal :kotlinspect:publishToMavenLocal
```

Then install the plugin in your client:

```kotlin
val client = HttpClient {
    install(KotlinspectPlugin)
}
```

That's all. On Android, the library's manifest picks up the app context automatically. On iOS and desktop, the bubble appears with the first call.

## OkHttp & Retrofit

On Android and desktop, Kotlinspect also records calls made with OkHttp, and so with Retrofit,
Coil, or anything else built on an `OkHttpClient`. It's in the same dependency; OkHttp itself is
not added to your app, so apps without OkHttp download nothing extra. OkHttp 4.9 or newer works,
including 5.x.

```kotlin
import io.github.asterx5.kotlinspect.okhttp.kotlinspect

val client = OkHttpClient.Builder()
    .kotlinspect()                       // same as .addInterceptor(KotlinspectInterceptor())
    .build()

val retrofit = Retrofit.Builder()
    .baseUrl("https://api.example.com/")
    .client(client)
    .build()
```

- Add it with `addInterceptor` (an *application* interceptor), not `addNetworkInterceptor`: network
  interceptors see compressed bodies and one call per redirect. It still works there, and logs one
  Kotlog warning suggesting the change.
- Sessions work like Ktor's: `.kotlinspect("payments")` pins a whole client to a session, and
  `Request.Builder().kotlinspectSession("checkout")` routes one request (it wins over the client's).
- Response bodies are read ahead with `peekBody`, up to `maxBodyBytes`, before your code reads
  them, as other inspectors do. Your app still gets the complete response. Event streams
  (`text/event-stream`, NDJSON) are never read ahead, and one-shot or duplex request bodies are
  never read.
- For DNS, connect, TLS, send, wait and receive times, also install the event listener factory
  (OkHttp allows one; pass yours in and it is still called):

  ```kotlin
  OkHttpClient.Builder()
      .kotlinspect()
      .eventListenerFactory(KotlinspectEventListenerFactory(yourFactory))   // or KotlinspectEventListenerFactory()
  ```

  Callbacks OkHttp added after 4.9 are not forwarded to your factory.
- Using Ktor's OkHttp engine on a client that also has the interceptor? The call is recorded once,
  as a Ktor call, with OkHttp's details (timings, server address) added to it. The same goes for
  Ktor WebSockets.
- WebSockets: open them through `kotlinspectWebSockets()` to record their messages; see
  [WebSockets](#websockets).
- In release builds the interceptor and the listener do nothing.

## WebSockets

WebSocket connections are recorded with every message, live. While a socket is open it is listed
as **OPEN** (green) and moves back to the top of the list each time a message arrives or is sent;
it does not count as *in flight*. Opening it shows its messages (newest first, with Sent/Received
filters and search), its handshake, and how it ended (close code and reason). Opening a message
shows it in full, pretty-printed when it is JSON.

- **Ktor** (every platform): nothing to add. With `KotlinspectPlugin` installed, sessions opened
  through Ktor's `WebSockets` plugin (`client.webSocket(...)`, `client.webSocketSession(...)`) are
  recorded. Your session is not changed: Kotlinspect only notes frames as your code sends them and
  takes them from `incoming` (with `receive`, `for` loops, `consumeEach` or the flow adapters).
  Frames read with `select` (`onReceive`) are not recorded; raw sessions (`webSocketRaw`) are
  listed without their messages.
- **OkHttp** (Android, desktop): open sockets through `kotlinspectWebSockets()`. It works on any
  `WebSocket.Factory`, so libraries that take one can use it too.

  ```kotlin
  import io.github.asterx5.kotlinspect.okhttp.kotlinspectWebSockets

  val sockets = okHttpClient.kotlinspectWebSockets()      // .kotlinspectWebSockets("chat") pins a session
  val ws = sockets.newWebSocket(request, listener)        // use ws as usual
  ```

  Your listener receives the same socket that `newWebSocket` returned. Sockets opened with plain
  `newWebSocket` on a client with the interceptor appear as their handshake only.
- **Swift** (the Swift package): see [WebSocket tasks](#ios-swift).
- **Anything else**: report messages through `KotlinspectIngest.beginWebSocket(...)`
  (`@ExperimentalKotlinspectApi`), as the OkHttp and Swift adapters do.

Text messages are stored like bodies: redacted by your body redactors (with a `null` content type)
and truncated at 32 KB or `maxBodyBytes`, whichever is lower. Binary messages are listed with their
size. Each connection keeps its newest 1,000 messages; older ones are removed and counted. Sockets
still open when the app stops are marked *Interrupted* on the next launch. HAR exports include
WebSockets (open ones too) with Chrome's `_webSocketMessages`, which Chrome DevTools shows when you
import the file.

## GraphQL

GraphQL calls are recognized whatever made them (Ktor, OkHttp/Retrofit, Apollo, URLSession,
Alamofire): a POST with a JSON body holding a GraphQL document, an `application/graphql` body, a
GET with a `query` parameter, an automatic persisted query, or a batch. Nothing to configure.

- The list shows the **operation name** (`operationName`, or the name in the document) instead of
  the path, with a *GraphQL* tag; the details show the type (query, mutation, subscription).
- A response with an `errors` array is shown and counted as an error, even with status 200.
- Only real GraphQL documents count: a JSON body with an ordinary `query` field (a search term,
  for example) is left alone.

## Export as HAR

Any session, or a single call, can be exported as a standard **HAR 1.2** file that opens in Chrome
DevTools (drop it on the Network panel), Charles, Proxyman and Insomnia.

- **In the inspector:** the sessions panel has *Export as HAR*, and every call has *Share as HAR*.
  A sheet first asks whether to include bodies. Android and iOS then open the share sheet;
  desktop asks where to save the file.
- **From code:**

  ```kotlin
  @OptIn(ExperimentalKotlinspectApi::class)
  suspend fun share(sessionId: String) {
      when (val result = Kotlinspect.exportHar(sessionId, HarExportOptions(includeBodies = true))) {
          is HarExportResult.Success -> println("${result.entryCount} calls in ${result.filePath}")
          is HarExportResult.Failure -> println(result.reason)
      }
  }
  ```

  `Kotlinspect.exportHar(listOf(callId))` exports chosen calls. Options: `includeBodies` (default
  true), `includeFailed` (true), `includePending` (false). Exports run off the main thread and never
  throw.
- WebSockets are exported with their messages (Chrome's `_webSocketMessages`), even while open.
- A HAR file holds exactly what the inspector shows: redacted headers and query parameters stay
  redacted, and binary bodies are described, not included. To keep secrets out of URLs, add them
  with `redactQueryParameters(...)`.
- Files go to the app's cache (Android), the temporary folder (iOS) or the system temp folder
  (desktop), under `kotlinspect/exports`, and are deleted after 24 hours.

## Logging with Kotlog

**Kotlog** is a tiny logging API that ships with Kotlinspect. Every `Kotlog` entry prints the usual
way for its platform (Android `Log`/Logcat, `NSLog` on iOS, the console on desktop) and also shows
up in the inspector's **Logs** tab, next to the network calls of the same session. Only what you log
with `Kotlog` is captured, not the rest of the console.

It's included in both `kotlinspect` and `kotlinspect-core`. Modules that only log (data, domain)
can depend on `io.github.asterx5:kotlog` alone, which has no dependencies.

### Kotlin

```kotlin
import io.github.asterx5.kotlog.Kotlog
import io.github.asterx5.kotlog.LogLayer
import io.github.asterx5.kotlog.LogLevel

private const val TAG = "FeedRepository"

Kotlog.d(TAG, "Loaded ${items.size} items", LogLayer.Datasource.value)
Kotlog.i(TAG, "Cache hit", "repository")                      // any string works as a layer
Kotlog.w(TAG, "Slow response")                                 // the layer is optional
Kotlog.e(TAG, "Request failed", LogLayer.Repository.value, e)  // w, e and wtf take a Throwable
Kotlog.log(LogLevel.Warn, TAG, "Retrying", "datasource")       // generic: pass the level
```

| Field | Values |
|---|---|
| Level | `v` Verbose, `d` Debug, `i` Info, `w` Warn, `e` Error, `wtf` Assert, like Android. `LogLevel` for `log(...)` |
| Tag | Any string, usually the class name |
| Message | Any string |
| Layer | Any string, or `LogLayer.Datasource`, `Repository`, `Usecase`, `ViewModel`, `UI` via `.value` |

### Swift

Export `kotlog` from your framework (see [iOS without Compose](#ios-without-compose-swiftui-or-uikit)), then:

```swift
import Shared

Kotlog.shared.d(tag: "Feed", message: "Loaded \(items.count) items", layer: LogLayer.datasource.value)
Kotlog.shared.e(tag: "Feed", message: "Failed: \(error)", layer: "repository", throwable: nil)
Kotlog.shared.log(level: .warn, tag: "Feed", message: "Retrying", layer: nil, throwable: nil)
```

### In the inspector

- **Logs tab** in both the Compose inspector and the native iOS (UIKit) inspector: newest first,
  level letter, tag, layer and time, with the first lines of the message.
- **Search** by message, and **multi-select filters** for levels, tags and layers. Filters only list
  values that appear in the session, with counts.
- **Tap an entry** for the full message and stack trace, and copy it.
- **Bubble**: a small log count under the call count, on every platform.

### Options

```kotlin
Kotlinspect.configure {
    logs {
        enabled = true      // store Kotlog entries for the inspector
        maxCount = 5_000    // oldest entries are dropped past this
    }
    bubble { showLogCount = false }   // hide the log count on the bubble
}
Kotlog.consoleEnabled = false          // stop printing to the console; the inspector still gets entries
```

Logs follow their session: clearing or deleting a session removes its logs too. In release builds
(Kotlinspect inactive) `Kotlog` still prints but stores nothing. `Kotlinspect.logCount` is a
`Flow<Int>` for your own indicators.

## Placing the bubble yourself

By default the bubble floats over every screen. You can instead place it in your own UI, for
example only on a debug screen, or scoped to one session. While a placed overlay is on screen,
the automatic bubble hides. Pass a `sessionId` to count, toast and open only that session; leave it
out for the current session.

**Compose** (Android, desktop and Compose Multiplatform iOS):

```kotlin
Box(Modifier.fillMaxSize()) {
    AppContent()
    KotlinspectOverlay()                       // current session
    // KotlinspectOverlay(sessionId = checkoutId) // only one session
}
```

To never show the automatic bubble, only placed ones:

```kotlin
Kotlinspect.configure { bubble { automatic = false } }
```

## iOS (Swift)

Pure iOS apps, with no Kotlin at all, get Kotlinspect as a **Swift package**: automatic URLSession
capture, an optional Alamofire adapter, and the same native inspector, bubble and toast. Under the
hood it is the same engine KMP apps use (sessions, retention, redaction, HAR export), prebuilt.

**Install:** Xcode > File > Add Package Dependencies > `https://github.com/asterx5/kotlinspect`,
the same version as the Maven artifacts, product **Kotlinspect**. Apps using Alamofire or Moya also
add `https://github.com/asterx5/kotlinspect-alamofire`, the **same version**, product
**KotlinspectAlamofire**. The adapter is a package of its own so that apps using only Kotlinspect
never download Alamofire.
For a beta (such as `1.0.0-beta13`) choose the dependency rule **Exact Version**: Swift Package
Manager's "Up to Next Major" never picks a prerelease. Betas may ship without the Alamofire
adapter; its repository then has no tag for that version.

**Zero setup in Debug builds.** Nothing to call: the package starts itself when the app has
finished launching, and records `URLSession.shared` and every session built from `.default` or
`.ephemeral` configurations. Call `Kotlinspect.start` early to configure it:

```swift
import Kotlinspect

@main
struct MyApp: App {
    init() {
        var configuration = Configuration()
        configuration.redactedHeaders = ["X-Api-Key"]
        configuration.excludedHosts = ["pinned.example.com"]
        Kotlinspect.start(configuration)
    }
    var body: some Scene { WindowGroup { ContentView() } }
}
```

If the bubble doesn't appear with no code at all (for example when your linker settings strip
unused code), that one `Kotlinspect.start()` line is all that's needed.

**Alamofire and Moya** (package `kotlinspect-alamofire`):

```swift
import KotlinspectAlamofire

let session = KotlinspectAlamofire.session()              // your configuration, interceptor and monitors can be passed in
let provider = MoyaProvider<API>(session: KotlinspectAlamofire.session())
```

Each call is recorded once, with Alamofire's own view of it. (Adding only
`KotlinspectAlamofire.eventMonitor` to an existing session also works.)

**WebSocket tasks:** URLSession's WebSocket tasks can't be captured automatically, so open them
through `KotlinspectWebSocket`, which records every message and forwards everything to the task:

```swift
let socket = URLSession.shared.kotlinspectWebSocket(with: URL(string: "wss://example.com/live")!)
socket.resume()
try await socket.send(.string("hello"))
let reply = try await socket.receive()
socket.cancel(with: .normalClosure, reason: nil)
```

`KotlinspectWebSocket(existingTask)` wraps a task you already have (`socket.task` is the task).
Send and receive through the wrapper: calls made on the task directly are not recorded.

**Sessions, export and logs:**

```swift
let checkout = Kotlinspect.startSession("Checkout", tags: ["cart"])
var request = URLRequest(url: url)
request.kotlinspectSession(checkout)                       // record this request in that session

let file = try await Kotlinspect.exportHAR()               // HAR 1.2 of the active session

Kotlog.d("Feed", "Loaded \(items.count) items", layer: "datasource")
Kotlog.e("Feed", "Request failed", layer: "repository", error: error)

for await count in Kotlinspect.callCount() { print(count) } // also inFlightCount, latestCall, sessions
```

**UI:** the bubble shows over the app automatically. Set
`configuration.showOverlayAutomatically = false` and use `.kotlinspectOverlay()` on a SwiftUI view
to place it yourself, or embed `KotlinspectInspectorView()` in a debug screen.
`Kotlinspect.openInspector()` opens it from anywhere.

**Release builds:** Kotlinspect does nothing in Release: no capture, no database, no bubble. To
use it in a release build, call `Kotlinspect.start(Configuration(enabled: true))` with
`allowInRelease = true`; capture then starts at that call, so requests made before it are not
recorded.

**Limitations of the automatic capture:** requests are re-issued on Kotlinspect's own session,
which doesn't inherit your session's configuration (custom URLCache, cookie storage, timeouts,
`waitsForConnectivity`). Certificate pinning done in your session delegate is forwarded through the
authentication challenge; if a pinned host misbehaves, add it to `excludedHosts` or use the
Alamofire adapter, which observes without re-issuing. Not captured automatically: WebSocket tasks
(use `KotlinspectWebSocket`), background sessions, stream tasks, `file:` and `data:` URLs, and
sessions whose configuration was built without `.default` or `.ephemeral`.

**Simulators:** the package runs on Apple Silicon simulators and on devices. Intel (x86_64)
simulators are not supported; a Release build for the simulator needs `ONLY_ACTIVE_ARCH = YES`
(Debug builds already use it).

**Kotlin Multiplatform apps must not add this package.** They already get Kotlinspect through
Gradle; the package would add a second Kotlin runtime and a second Kotlinspect. See the next
section for SwiftUI and UIKit in KMP apps.

## iOS without Compose in KMP apps (SwiftUI or UIKit)

Use `kotlinspect-core`: the bubble, toast and inspector are native UIKit, so no Compose is
linked into your app. Swift can only see Kotlin classes your framework exports, so export it once
in the shared module that builds your iOS framework:

```kotlin
kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            export("io.github.asterx5:kotlinspect-core:1.0.0-beta13")
            export("io.github.asterx5:kotlog:1.0.0-beta13")   // Kotlog from Swift
        }
    }
    sourceSets {
        commonMain.dependencies {
            api("io.github.asterx5:kotlinspect-core:1.0.0-beta13")
            api("io.github.asterx5:kotlog:1.0.0-beta13")
        }
    }
}
```

Without any Swift code the bubble already appears automatically. To place it yourself:

**SwiftUI** (through your own shared framework; KMP apps don't use the Swift package):

```swift
import Shared   // your framework

struct KotlinspectOverlay: UIViewRepresentable {
    var sessionId: String? = nil
    func makeUIView(context: Context) -> UIView {
        KotlinspectUIKit.shared.makeOverlayView(sessionId: sessionId)
    }
    func updateUIView(_ uiView: UIView, context: Context) {}
}

ContentView()
    .overlay(KotlinspectOverlay())               // current session
    // .overlay(KotlinspectOverlay(sessionId: id)) // only one session
```

**UIKit**:

```swift
let overlay = KotlinspectUIKit.shared.makeOverlayView(sessionId: nil)
overlay.frame = view.bounds
overlay.autoresizingMask = [.flexibleWidth, .flexibleHeight]
view.addSubview(overlay)
```

Open the inspector from anywhere with `KotlinspectUIKit.shared.openInspector(sessionId: nil)`.
The native inspector has the same Network and Logs tabs as the Compose one, and the native bubble
shows the log count too. It needs iOS 14 or newer.

## Requirements

Kotlinspect asks for the oldest versions it works with, so it never forces your app to upgrade.
If your app uses newer versions, Gradle keeps yours.

| | Minimum |
|---|---|
| Kotlin | 2.1.20 on Android and desktop; **2.2.0 on iOS and web** (see below) |
| Ktor client | 3.0.0 |
| Compose Multiplatform / Jetpack Compose | 1.7.0 |
| kotlinx-coroutines | 1.9.0 |
| kotlinx-serialization | 1.6.3 |
| Room / SQLite (bundled) | 2.7.0 / 2.5.0 |
| Android | minSdk 24, compileSdk 34, AndroidX Activity 1.8.2 |
| iOS | Native inspector on iOS 14+, Compose inspector below |

**iOS and web need Kotlin 2.2:** Kotlin/Native and Kotlin/JS only read libraries built by the same
or an older compiler line, and Kotlinspect's are built with Kotlin 2.2. Android and desktop apps
keep the 2.1.20 floor. (Up to 1.0.0-beta12, iOS needed Kotlin 2.4.)

**Web (JS and Wasm):** every module also publishes `js` and `wasmJs`, so a Kotlin Multiplatform
project with web targets keeps Kotlinspect in `commonMain`. On web Kotlinspect does nothing in
this version: everything compiles and runs, `isEnabled` is false, the Ktor plugin passes calls
through untouched, the overlay draws nothing, HAR export fails with "not supported on web", and
`Kotlog` prints to the browser console. The first use prints one console notice saying so.

## Configuration

Call `configure` early: in `Application.onCreate`, `main`, or your iOS app's init. Every option has a default.

```kotlin
Kotlinspect.configure {
    sessionPolicy = SessionPolicy.NewPerLaunch            // or Fixed("qa"), Manual
    retention = RetentionPolicy.MaxCount(1_000)          // MaxAge(3.days), MaxSize(5_000_000), Forever, InMemoryOnly
    retentionFor("checkout", RetentionPolicy.Forever)    // per-session override
    maxBodyBytes = 256L * 1024

    redactHeaders("X-Api-Key")
    redactQueryParameters("token")
    bodyRedactor { contentType, body, isRequest -> body.replace(Regex("\"password\":\"[^\"]*\""), "\"password\":\"***\"") }

    bubble { enabled = true }
    toast {
        filter = ToastFilter.ErrorsOnly
        durationMillis = 2_500
        batchWindowMillis = 400
    }
}
```

## Sessions

```kotlin
// One request
client.get("https://api.example.com/cart") { kotlinspectSession("checkout") }

// Everything in a coroutine
withKotlinspectSession("onboarding") {
    api.register()
    api.fetchProfile()
}

// A whole client
HttpClient { install(KotlinspectPlugin) { session = "payments-sdk" } }

// At runtime
Kotlinspect.startSession(name = "Bug 123", tags = setOf("repro"), metadata = mapOf("build" to "1.4.2"))
Kotlinspect.switchSession(id)
Kotlinspect.clearSession(id)
Kotlinspect.clearAll()
```

## Observing calls

```kotlin
Kotlinspect.callCount       // Flow<Int>, current session
Kotlinspect.inFlightCount   // Flow<Int>
Kotlinspect.errorCount      // Flow<Int>
Kotlinspect.latestCall      // Flow<KotlinspectCall?>
Kotlinspect.calls           // Flow<List<KotlinspectCall>>
Kotlinspect.sessions        // Flow<List<KotlinspectSession>>

Kotlinspect.openInspector()
Kotlinspect.setBubbleVisible(false)
```

## Release builds

Kotlinspect is **off in release builds** unless you set `allowInRelease = true`. When it is off, the plugin does nothing, no database file is created, no UI is shown, and every API call is a safe no-op.

| Platform | Counts as release |
|---|---|
| Android | APK without `android:debuggable` |
| iOS | Release framework (`Platform.isDebugBinary == false`) |
| Desktop | Packaged app (jpackage / `packageDistribution`). Override with `-Dkotlinspect.debug=true\|false` |

Use `enabled = false` as a master switch in any build.

## Where data is stored

| Platform | Location |
|---|---|
| Android | The app's `databases/kotlinspect.db` |
| iOS | `Application Support/Kotlinspect/kotlinspect.db` |
| Desktop | `~/.kotlinspect/<desktopAppName or main class>/kotlinspect.db` |

## Project layout

- `kotlinspect-core/`: capture, storage, sessions, the public API and the native iOS UI.
- `kotlinspect/`: the Compose UI on top of core.
- `kotlog/`: the `Kotlog` logging API, with no dependencies.
- `Package.swift`, `swift/`: the Swift package for pure iOS apps (`Kotlinspect`).
  `swift/KotlinspectAlamofire/` is the Alamofire adapter's package, published to
  `asterx5/kotlinspect-alamofire` by the release workflow; change it here, not there.
- `samples/swift-ios/`: the SwiftUI sample for the Swift package (XcodeGen project).
- `shared/`, `androidApp/`, `desktopApp/`, `iosApp/`: a sample app with a playground and a Postman-style request builder. It consumes the library from Maven Local, the same way other apps do.
- `webApp/`: the web sample (JS and Wasm), where Kotlinspect is a no-op (`./gradlew :webApp:wasmJsBrowserDevelopmentRun`).
- `compat/`: standalone apps on the oldest supported Kotlin (2.2.0 with every platform, 2.1.20 with Android and desktop), run by CI.

```bash
./gradlew :kotlinspect-core:jvmTest     # tests
./gradlew checkLegacyAbi                # public API check for all modules (updateLegacyAbi after deliberate changes)
./gradlew :kotlog:publishToMavenLocal :kotlinspect-core:publishToMavenLocal :kotlinspect:publishToMavenLocal
./gradlew :androidApp:assembleDebug
./gradlew :desktopApp:run
```

iOS: open `iosApp/` in Xcode on a Mac and run it.
