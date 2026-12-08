# Kotlinspect architecture notes

This file records how the spec *Kotlinspect — Spec: OkHttp/Retrofit, HAR, Web Targets, iOS Swift
Package* (2026-10-25) maps onto the existing code, the decisions taken while implementing it, and
every deviation from the spec with its reason. The overall picture of the project lives in
[`PROJECT_STATE.md`](PROJECT_STATE.md).

Work happens on the `vnext` branch; the starting point is tagged `pre-vnext`. The branch builds
version `1.0.0-SNAPSHOT` so local publishing never overwrites a released version in Maven Local.

## Owner decisions (2026-10-25)

| Question | Decision |
|---|---|
| Proposed idea: Retrofit method names as call titles | **Not kept.** `operationName` still exists in core (ingestion, storage, UI), but the OkHttp interceptor does not read Retrofit's `Invocation`, and Retrofit is not a dependency. |
| Proposed idea: source badge on list rows | **Kept.** |
| Proposed idea: `_kotlinspect` HAR fields | **Not kept.** HAR export writes standard HAR 1.2 only (plus `_error`, which Chrome uses). |
| Proposed idea: web console mirror | **Not kept.** Web is a pure no-op. |
| Query-string redaction defaults | Stay opt-in (`redactQueryParameters`); no new defaults, so existing apps see no change. |
| `androidx.core` for the FileProvider | Not added. A small library-owned `ContentProvider` serves only `cache/kotlinspect/exports/`. |
| vNEXT number | Not chosen yet. The changelog section is `## Unreleased`; rename it to the version when releasing (the release workflow reads notes by exact version heading). |
| Web floor gap | None: Compose 1.7.0, Ktor 3.0.0, coroutines 1.9.0 and serialization 1.6.3 all publish `js` and `wasmJs`. |
| `iosX64` | Not published today, so it is not added (spec rule: use exactly the published iOS targets). |
| Publishing | Nothing is published to Maven Central before the Central grace period ends (November 2026). |

## Decisions log

### Pre-phase: `KtLog` renamed to `Kotlog`

- The public object `KtLog` is now `Kotlog`, with identical members (`consoleEnabled`, `v`, `d`,
  `i`, `w`, `e`, `wtf`, `log`). No deprecated alias (owner decision).
- **Deviation:** the internal SPI types `KtLogEntry`, `KtLogSink` and `KtLogSinks` were renamed to
  `KotlogEntry`, `KotlogSink` and `KotlogSinks` too, along with the `META-INF/services` files.
  The spec asks both for "ABI diff shows only KtLog → Kotlog" and for "searching the repository
  for KtLog finds it only in the README notice and the changelog"; the second is impossible
  without renaming these. They are `@InternalKotlogApi` (opt-in, not for apps), their members are
  identical, and the ABI diff is otherwise a pure rename.
- No collision: the module, artifact and package are lowercase `kotlog`; nothing was declared
  `Kotlog`.

### Phase 0: core prerequisites

**How the spec's names map onto the existing code** ("existing code wins"):

| Spec | Existing code |
|---|---|
| `source` column, default `"ktor"` | `RecordEntity.source` already existed; Ktor stored `"http"`. Database version 3 renames it to `"ktor"` in `Migration2To3.onPostMigrate`, and `RecordSources.KTOR` is the one constant the Ktor capture uses. The plugin's logic is unchanged. |
| `httpVersion` | The existing `protocol` column. It stores the client's own spelling ("HTTP/1.1" from Ktor, "h2" from OkHttp); HAR export normalizes it. |
| Timing fields | New nullable `timingBlocked`, `timingDns`, `timingConnect`, `timingSsl`, `timingSend`, `timingWait`, `timingReceive` (ms). Ktor rows leave them null and keep deriving send/wait/receive from `requestSentAt`/`responseStartedAt`/`completedAt`. All seven are columns because the timestamps cannot express DNS or connect time, and measured values map 1:1 to HAR. |
| `operationName`, `serverIpAddress` | New nullable columns. |
| `notCapturedReason` | The existing body note columns, as "Not captured: <reason>". |
| Record source SPI | The internal `RecordSink`. The ingestion path (`IngestCapture`) runs on the runtime's op loop through `beginInLoop`/`updateInLoop`/`finishInLoop`. |
| Interrupted records | Already handled: `initialize()` marks pending records from earlier runs as cancelled ("Interrupted: …"). |

**Decisions**
- `KotlinspectIngest.begin(sessionId = …)` accepts a session id *or* a session name: ids come from `startSession` (and the Swift package); names match how Ktor's `kotlinspectSession("checkout")` and the plugin's `session` work. An existing id wins, otherwise the name is found or created.
- Disabled is free: `KotlinspectIngest.isEnabled` reads the config builder without allocating, and `begin` returns the shared `IngestCapture.Noop`.
- Handle calls copy their arguments, take the call time, and queue the rest on the op loop, so they never block, apply in order, and are ignored after the first terminal call. Failures are logged once through Kotlog and swallowed.
- Nested captures: the runtime keeps an in-memory index of in-flight records from outer sources (`ktor`, `alamofire`) keyed by method and a normalized URL (default ports and an empty path don't matter). An inner capture (`okhttp`, `urlsession`) that matches an unclaimed outer record started no later than it becomes a shadow: never stored, and its protocol, server address, operation name and timings fill the outer record's empty fields when it ends, including after the outer record has finished. Ktor registers as an outer source inside the runtime, so the plugin is untouched. `dedupeNestedCaptures = false` stores both.
- UI (Compose and UIKit): rows show the operation name as the title and the path on the second line; a source badge appears only when the session mixes sources (the one proposed idea kept); the detail shows Source, Protocol, Server and per-phase timings. Shared logic lives in `uimodel` (`sourceLabel`, `hasMixedSources`, `title`, `timingPhases`, `KsPalette.phaseColor`). Ktor-only sessions look exactly as before.
- `RecordEntity` and `RecordSummary` gained fields. They are `@InternalKotlinspectApi` in the `internal` package, which the ABI dumps exclude; `RecordSummary`'s new fields have defaults so existing code that builds it keeps compiling.

**Acceptance:** 93 tests green, including 8 ingestion, 6 nested-capture, 1 v2→v3 migration and 4 UI-model tests; existing tests unedited. ABI diff: only the `@ExperimentalKotlinspectApi` ingestion types and `dedupeNestedCaptures`. Maven Local diff: none. The ingestion tests run on the JVM; running them on an iOS simulator needs the macOS CI of Phase 4.

### Phase 1: OkHttp

- **Placement:** the preferred option worked. The code lives in kotlinspect-core in a
  `jvmAndAndroidMain` source set (package `io.github.asterx5.kotlinspect.okhttp`), created by
  extending the default hierarchy template, so `iosMain`/`appleMain` are untouched. No new
  artifact, so no extra Maven Central files.
- **Dependencies:** `compileOnly(com.squareup.okhttp3:okhttp:4.9.0)` only. The Maven Local diff is
  empty: OkHttp appears in no POM or Gradle module file. Retrofit is not a dependency (the Retrofit
  method-name idea was not kept); Retrofit calls are captured because they run on OkHttp.
- **API:** `KotlinspectInterceptor(sessionId)` with `@JvmOverloads` (Java: `new
  KotlinspectInterceptor()`, `new KotlinspectInterceptor("checkout")`),
  `OkHttpClient.Builder.kotlinspect(sessionId)`, `Request.Builder.kotlinspectSession(id)`, and the
  optional `KotlinspectEventListenerFactory(delegate)` (1.4). Stable API, not experimental.
  `sessionId` accepts an id or a name, like the Ktor plugin.
- **Read-ahead:** response bodies with `peekBody(maxBodyBytes)`; the size is the declared length,
  or the read length when the body ended within the limit, else unknown. `gzip` that the app asked
  for is decoded from the peeked bytes (a body cut by the limit decodes partially); a complete body
  that fails to decode is "Not captured: gzip"; other encodings are "Not captured: encoding <name>".
- **Timings:** without the listener, wait = `receivedResponseAtMillis - sentRequestAtMillis`. The
  listener stores phase timestamps per `Call` in a weak map. Receive usually ends after the
  interceptor returns (when the app reads the body), so it is added to the stored record later
  through `IngestCapture.addLateTimings` and `KotlinspectRuntime.fillRecord`. The body is read
  ahead before the timing snapshot, since reading a small body to its end is itself a timing event.
- **Deviation:** OkHttp allows one event listener factory, so ours wraps the app's. Only callbacks
  that exist in OkHttp 4.9 (the compile floor) can be forwarded; newer ones (5.x adds a few) do not
  reach the delegate. Documented in the KDoc and README.
- **R8:** kotlinspect-core now publishes consumer rules (`-dontwarn okhttp3.**`, `-dontwarn okio.**`).
  A scratch app with no OkHttp built a minified release both with and without them (R8 drops the
  unreachable classes), so they are a safety net for apps whose own rules keep Kotlinspect's
  classes, which would make the OkHttp references reachable.
- **Tests:** `OkHttpInterceptorTest` (15, MockWebServer, JVM) covers the 1.7 list except the two
  Retrofit-name cases. The version matrix runs with `-PokhttpTestVersion=4.9.3`, `4.12.1` (default)
  and `5.5.1`; the build forces that version onto the test classpath, because Ktor's OkHttp engine
  would otherwise pull 4.12 into the 4.9 run. All 15 pass on all three, including Ktor 3.0's
  engine on 4.9.3.
- **Sample:** a Retrofit tab (Android and desktop) with GET, POST, 404 and a 2-second timeout,
  through Retrofit 3.0 on an OkHttp client with the interceptor and the listener. Checked on the
  Android emulator: the calls appear with an OkHttp badge next to a Ktor call, and the detail
  shows Blocked/DNS/Connect/TLS/Send/Wait/Receive, protocol h2 and the server address.

### Phase 2: HAR export

- **API:** `HarExportOptions(includeBodies, includeFailed, includePending)`, `HarExportResult`
  (`Success(filePath, entryCount, byteSize)` / `Failure(reason)`), `Kotlinspect.exportHar(sessionId)`
  and `exportHar(recordIds)`, all `@ExperimentalKotlinspectApi`. `includeKotlinspectFields` is not
  there, since the `_kotlinspect` idea was not kept; only Chrome's `_error` is written.
- **Writer:** a small hand-rolled streaming JSON writer (`HarJson`), compact, UTF-8 without BOM;
  quote, backslash and characters below U+0020 escaped (the latter as `\u00XX`). kotlinx
  serialization is a core dependency, but its escaping writes `\n` style escapes, and the spec asks
  for `\u00XX`, so it is not used for output. Session records are read with keyset paging
  (`startedAt, id`), 200 at a time. `pages` is written after `entries` (JSON key order is free), so
  each page's start time is known without a second pass.
- **Mapping:** as spec 2.3. HTTP versions: `h2`/`HTTP/2.0` map to `HTTP/2.0`, `h3`/`quic` to
  `HTTP/3.0`, unknown to `HTTP/1.1`. Cookies from `Cookie` headers (none when redacted), and
  best-effort `Set-Cookie` parsing with `Expires` turned into ISO 8601. Status is 0 and statusText ""
  for failed, cancelled and pending entries. `_error` is the error for failed calls, "cancelled"
  or "interrupted" for cancelled ones.
- **Timings:** as spec 2.4, shared by every entry (`HarEntries.timings`); a 2,000-case random test
  checks `time` always equals the sum of the phases and that no phase is negative.
- **Files:** `HarFiles` expect/actual: Android `cacheDir`, iOS `NSTemporaryDirectory()` (POSIX
  `fopen`/`fwrite`), desktop `java.io.tmpdir`, each under `kotlinspect/exports`. `.har` files older
  than 24 hours are deleted before every export. The library version for `creator` comes from a
  generated `BuildInfo.VERSION`.
- **Android delivery:** `KotlinspectFileProvider`, a small library-owned `ContentProvider` (owner
  decision: no androidx.core). Authority `${applicationId}.kotlinspect.fileprovider`, not exported,
  `grantUriPermissions`, read-only, and only files directly inside the export folder (canonical
  path check). The share intent carries the URI as `EXTRA_STREAM` and `ClipData` with a read grant.
  Checked on the emulator: the chooser shows the file name, which it reads through the provider.
- **iOS delivery:** `UIActivityViewController` presented over the inspector, anchored for iPad.
  **Deviation:** the UIKit sheet is an action sheet with *Include bodies* / *Without bodies*
  buttons, since `UIAlertController` cannot hold a switch; the Compose sheet has the switch.
- **Desktop delivery:** an AWT save dialog with the default file name; the export writes straight
  to the chosen path.
- **Progress:** exports with more than 200 entries show "Exporting n of total"; the result is
  confirmed with a short message (Compose) or the share sheet itself (iOS).
- **Tests:** `HarExportTest` (10): byte-identical golden file (`src/jvmTest/resources/har/golden.har`,
  creator version normalized), every required HAR 1.2 field with the right type, timing invariant,
  escaping (quotes, backslashes, control characters, emoji, RTL), options, redaction (no raw secret
  anywhere in the file), 10,000 records read in 51 pages, 24-hour cleanup and file names, single-call
  export, and failures for disabled and unknown sessions.
- **Verified manually:** Android export from the inspector on the emulator; the pulled file parses
  as HAR 1.2 with bodies and the Authorization header still redacted. **Not verified:** the desktop
  save dialog, the iOS share sheet (needs a Mac), and opening a file in Chrome DevTools (the owner's
  manual check).

### Phase 3: web targets

- **Done and kept:** the structural move (commit "Move the Room database into persistentMain").
  The Room database class, its constructor and migration spec, and the per-platform builders
  (`PlatformStorage`) live in `persistentMain` (Android, JVM, iOS); the runtime depends on the
  `KotlinspectStore` interface. **Deviation:** DAOs and entities stayed in `commonMain`, because
  they only use Room's annotations and `room-common` 2.7.0 publishes `js` and `wasmJs` variants;
  so the Compose UI and core keep sharing one record model. Maven Local diff: empty.
- **First blocked, then done:** with the library built by Kotlin 2.4.20, web would have needed
  Kotlin 2.4 in apps (JS and Wasm accept only their compiler's standard library), so web was first
  skipped and parked on `vnext-web`. The owner then accepted **Kotlin 2.2 for iOS and web**
  (2026-12-06): the library now builds with Kotlin 2.2.20 (AGP 9.1.1 needs at least 2.2.10, and
  2.2.20 is the first 2.2 release that compiles iOS klibs on Windows), and the parked work was
  finished on `vnext`. **Not 2.2.21:** its Apple SDK bindings moved to Xcode 26, and iOS klibs built
  with it reference UIKit members older compilers lack (`UIView.setNeedsUpdateProperties`); apps on
  Kotlin 2.2.0 to 2.2.20 then failed to link (found by the CI `compat` job).
- **Web no-op:** `Platform.isSupported` (false on web only) makes the Ktor plugin install nothing
  and HAR export fail with "not supported on web"; `Platform.isReady` is false, so Kotlinspect is
  never enabled and every API returns its disabled value. Both getters print the one console notice.
  **Deviation:** `startSession` returns null on web (its documented disabled value) rather than a
  made-up id. Web compiles with the 2.2 language and API (`@JsFun`) and against the compiler's
  standard library as `compileOnly`: publishing it broke Kotlin 2.2.0 apps (their compiler crashed
  on a newer Wasm/JS standard library), so web apps use their own. Room's annotations
  (`room-common`) are on web; the database and SQLite are not.
- **Verified:** `WebNoopTest` (every row of the contract, including "the plugin adds no
  interceptor") and `KotlogWebTest` on Node for JS and Wasm; breaking the no-op makes them fail.
  `compat/kotlin-2.2`, an app on Kotlin 2.2.0 using the published artifacts from `commonMain`: run
  on desktop (recorded), JS and Wasm (no-op), built for Android, and the Compose overlay rendered
  in JS and Wasm browser apps; the CI `compat` job adds the iOS simulator (tests and the Compose
  framework link, on Kotlin 2.2.0, 2.2.10 and 2.2.20). It also found that the desktop jars were Java
  21 bytecode since the first betas (`jvm()` had no JVM target); they now target Java 11. `compat/kotlin-2.1`
  re-checks Android and desktop on Kotlin 2.1.20. `webApp` (spec 3.5) builds for JS and Wasm and
  was checked in a browser.
- **Found while investigating:** the published iOS klibs (beta12 included) have
  `abi_version=2.4.0` and `compiler_version=2.4.20` in their manifest. Kotlin/Native compilers before
  2.4 refuse klibs with a newer ABI version, so iOS apps already need Kotlin 2.4+; the "2.1.20"
  floor held for Android and desktop only. Fixed by building with Kotlin 2.2.20 (see above): the
  klibs now carry `abi_version=2.2.0`. The sample pins libraries whose iOS klibs are ABI 2.2.0.

### Phase 4: Swift package

- **Kotlin bridge** (`iosMain`, `KotlinspectSwiftBridge` exported as `KSBridge`, with `KSConfig`,
  `KSCaptureHandle`, `KSCancellable`, `KSCallSummary`, `KSSession`, `KSInspector`), all
  `@ExperimentalKotlinspectApi` and documented as "for the Swift package only". It only forwards
  to existing internals. Release gating: `setHostBuildIsDebug` sets `Platform.hostBuildIsDebug`,
  which iOS's `isDebugBuild` prefers over `Platform.isDebugBinary`; KMP apps never set it. Added
  `makeInspector` so SwiftUI can embed the inspector.
- **XCFramework:** `KotlinspectCore`, static, from kotlinspect-core with Kotlog exported, for the
  two published iOS targets (no iosX64). Task `assembleKotlinspectCoreReleaseXCFramework`.
  **Deviation:** the spec's "no Ktor inside" check assumed a separate Ktor module; kotlinspect-core
  *is* the Ktor plugin's artifact (splitting it would break every existing app), so Ktor's client
  core is linked in. CI fails only if a Ktor engine is inside, and prints the framework size.
- **Package.swift** at the root: `KotlinspectCore` binary target (local path through
  `KOTLINSPECT_LOCAL_XCFRAMEWORK`, else the release URL and checksum on the two marker lines),
  `KotlinspectLoader` (Objective-C), `Kotlinspect`, `KotlinspectTests`; no dependencies. The
  Alamofire adapter (Alamofire from 5.4.0) is its own package, see the deviation below. The old `KotlinspectSwiftUI` product and its Objective-C runtime glue are
  removed (owner notifies users); the README shows KMP apps the SwiftUI wrapper through their own
  framework.
- **Swift API** as spec 4.6, with `@_implementationOnly import KotlinspectCore`. Adapter internals
  shared by the URLProtocol and the Alamofire adapter (`KotlinspectCapture`, `KotlinspectBody`,
  `kotlinspectHandled()`) are `@_spi(KotlinspectAdapters)`, so they are not part of the normal
  public interface.
- **Zero setup:** `KotlinspectLoader +load` (Debug only) registers `KotlinspectURLProtocol` and
  swizzles `URLSessionConfiguration.default`/`.ephemeral` to put it first; it never calls Kotlin.
  On `UIApplicationDidFinishLaunchingNotification` it calls `KotlinspectAutoStart.start()` found by
  name. An earlier `Kotlinspect.start(_:)` wins.
- **URLSession capture** as spec 4.9: the request is copied and marked handled, small bodies with
  a known length are read and re-attached, larger streams are left alone ("stream"), and the copy
  runs on one inner session (its configuration has Kotlinspect's protocol removed) whose serial
  delegate queue routes events to the protocol instance. Client calls go back to the thread that
  started loading. Redirects end the hop (the new request is a new record) and stop forwarding the
  rest of that task. Challenges are forwarded with a sender wrapper. The record finishes with the
  last transaction's metrics, or 0.3 s after completion without them (waiting off the queue).
- **Alamofire:** `eventMonitor` (records from URLSession-level events, one record per task, so each
  retry is its own), `requestInterceptor` (sets the handled marker) and `session(...)` composing
  both with the app's.
- **Deviation / core addition:** Alamofire delivers event-monitor callbacks asynchronously, so with
  only the monitor installed the automatic URLSession capture can begin first, and the Phase 0
  rule (the outer record must start first) would store the call twice. Core now also lets a late
  **Alamofire** record take over a matching URLSession record that started at most 2 s earlier and
  is still in flight (`adoptLateInner`; the inner capture becomes a shadow and its record is
  deleted). Ktor/OkHttp keep the strict rule (Ktor always begins first). `LateOuterCaptureTest`
  covers it.
- **UI:** accessibility identifiers `kotlinspect.bubble`, `kotlinspect.toast`,
  `kotlinspect.inspector` for UI tests, set through key-value coding (the Kotlin bindings don't
  declare UIView's `UIAccessibilityIdentification` conformance, so a cast to it silently failed).
- **Found by CI:** package tests run in a bare `xctest` process without `UIApplication`; the overlay
  code now only reads `UIApplication.sharedApplication` inside an `.app` bundle (it is declared
  non-null, and reading it elsewhere crashed). `gradlew` is now executable in git (the repo was
  created on Windows). The interface check reads the generated `.swiftinterface` without
  re-verifying it: the module and its main type are both named `Kotlinspect`, which textual
  interfaces can't express (a Swift limitation; source builds are unaffected). CI failures are
  reported as annotations by `.github/scripts/step.sh`, since Actions logs need a GitHub login.
- **Sample:** `samples/swift-ios`, an XcodeGen project (generated in CI, not committed) with the
  spec's screens and XCUITests for Debug (bubble without any start call, count, inspector lists
  URLSession and Alamofire calls, HAR export) and Release (no bubble, no `kotlinspect.db`).
- **Workflows:** `ios.yml` (on push: Kotlin tests on the simulator, XCFramework, framework
  inspection, package tests, public interface grep with library evolution, sample UI tests in
  Debug and Release, no Alamofire fetched for Kotlinspect-only apps, the adapter's published form, Alamofire 5.4.0 floor,
  artifacts). `release-ios.yml` (manual, gated on `confirm_device_tested`): builds and zips the
  XCFramework, rewrites the two Package.swift lines, commits "Release <version>" to main, tags,
  creates the release with the zip, notes and skill, then smoke-tests the tagged package and
  marks the release a draft if it fails. From now on releases are cut with this workflow, so the
  tag and the Swift package always match; pushing a tag by hand would create a release without
  the XCFramework.
- **Deviation (Alamofire adapter in its own package and repository):** the spec assumed SwiftPM
  resolves per product, so Kotlinspect-only apps would never download Alamofire. CI showed that
  Xcode and `swift package resolve` check out every dependency a package declares, also for URL
  dependencies (scratch app against a `file://` git copy of the package); only the build is per
  product. Owner chose (2026-10-26) to move the adapter out: `swift/KotlinspectAlamofire` is its
  own package (depends on the root package by path, `// kotlinspect:dependency`) with its tests,
  and the root `Package.swift` has no dependencies. `release-ios.yml` copies the folder to
  `<owner>/kotlinspect-alamofire` through `.github/scripts/prepare-alamofire-repo.sh` (dependency
  rewritten to Kotlinspect's URL, `exact:` the same version, since the adapter uses Kotlinspect's
  SPI), tags it with the same version and smoke-tests both. The adapter's tests reach the
  engine's mock hook through the new SPI `KotlinspectTesting` (`@testable` doesn't work across
  packages). CI: the scratch check fails if a Kotlinspect-only app downloads, compiles or links
  Alamofire, and the script's output is checked with `swift package dump-package`.
- **Not covered:** the Kotlin ingestion tests run on the JVM only (their helpers are JVM test
  code); CI runs the common Kotlin tests on the iOS simulator.

### Phase 5: WebSockets and GraphQL (2026-12-08, owner request after the 2.2 work)

- **Model:** a WebSocket is a record of kind `websocket` (method GET, the handshake's URL and
  headers) that stays Pending while open, plus rows in `ws_messages` (direction, type text, binary
  or close, payload, size, close code). Database v4, auto-migrated. Lists sort by last activity, so
  an open socket rises with each message (owner's requirement); open sockets are excluded from
  "in flight" and the average duration, and are exported to HAR even when pending.
- **Ktor:** no hook exists for frames, so the plugin swaps the session the app receives
  (response pipeline, After phase) for `DefaultClientWebSocketSession(call, RecordingWebSocketSession)`.
  The recording session delegates everything to the original and wraps only `incoming`, `outgoing`
  and `send`, by interface delegation rather than pumping through new channels: a pump would change
  buffering and the order of a close sent through `send` versus `outgoing`, and break
  `webSocketSession()`, which waits on `outgoing.invokeOnClose`. Consequence: received frames are
  recorded when the app takes them. Both channel interfaces were checked to have the same members
  in coroutines 1.9.0 and 1.11.0, and the session interfaces in Ktor 3.0.0 and 3.5.2. The handshake
  is no longer teed (its "body" is the session), and the record leaves the dedupe table once the
  handshake is done, so a later request to the same URL is never merged into it.
- **OkHttp:** a `WebSocket.Factory` wrapper; the app's listener gets the recording socket. The
  interceptor skips handshakes tagged by the factory. Found while testing: on OkHttp 5 a 101
  response body throws when read, which left interceptor records of WebSocket handshakes pending
  forever; fixed.
- **Swift:** URLSession WebSocket tasks bypass URLProtocol, so the package offers an explicit
  wrapper (`KotlinspectWebSocket`) rather than swizzling a private class. Its end is detected from
  receive failures, `cancel`, and KVO on the task's state.
- **GraphQL:** detected in the runtime for every source, by parsing the document's top-level
  definitions (a small scanner), so a JSON `query` that is not a document is ignored. Labels only:
  `operationName` (unless the source gave one), `graphqlType`, `graphqlErrors`.
- **Verification:** the JVM tests run each Ktor scenario on the OkHttp, CIO and Java engines with
  and without Kotlinspect and compare what the app sees; CI starts a stdlib Python echo server
  (`.github/scripts/ws-echo-server.py`) for the Darwin engine test, the Swift wrapper's tests and a
  sample UI test of the native socket screens. (A server inside the Swift tests, on the Network
  framework, never completed a handshake on the simulator; the host server is used instead.)
