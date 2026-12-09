# Kotlinspect: Project State

*Snapshot as of 2026-10-23, release `1.0.0-beta12`. Written to bring a new collaborator (human or
agent) fully up to speed: what exists, how it is built, why it is built that way, what is
verified, and what comes next.*

---

## 1. In one minute

**Kotlinspect** is a network inspector for **Kotlin Multiplatform** apps that use the **Ktor**
HTTP client, on **Android, iOS and desktop (JVM)**. An app adds one dependency and one line
(`install(KotlinspectPlugin)`); every HTTP call then appears in a draggable **bubble**, a
**toast** per call, and a full **inspector** (search, filters, headers, pretty JSON, copy as cURL).
It is **off in release builds** by default, so it is safe to ship in production code.
It also ships **Kotlog** (`Kotlog.d(TAG, "msg", "datasource")`), a tiny logger whose entries print
the platform way and appear in the inspector's **Logs** tab.

- **Repo:** https://github.com/asterx5/kotlinspect (public, Apache 2.0)
- **Maven Central:** `io.github.asterx5:kotlinspect`, `io.github.asterx5:kotlinspect-core` and `io.github.asterx5:kotlog`
- **Latest:** `1.0.0-beta12` (published on Central, GitHub release marked Latest). The owner reports it
  **stable** in their own Compose Multiplatform app on Android, iPhone and desktop.
- **Owner:** Ahmed (GitHub `asterx5`). Built with Claude Code on Windows.

The goal set by the owner: **become the go-to network inspector for KMP**, usable whether or not
the app uses Compose, with zero setup and zero risk in release builds.

---

## 2. Status at a glance

| Area | State |
|---|---|
| Capture (Ktor plugin) | Done, tested |
| Storage (Room), sessions, retention | Done, tested |
| Compose UI: bubble, toast, inspector (Android, desktop, CMP iOS) | Done. Verified on the Android emulator and an Android phone (English and Arabic/RTL); owner reports stable on Android, desktop and iPhone at beta12 |
| Native iOS inspector (UIKit) | Done. Used in the owner's CMP app on iPhone (beta09–12, run from a friend's Mac); not checked feature by feature |
| Native iOS automatic overlay window (bubble, toast) | Done. Ran on iPhone; beta10 fixed the app taking no taps |
| Placeable overlays + session scoping | Done, verified on Android |
| Kotlog + Logs tab + bubble log count, Compose | Done, tested, verified on Android emulator (beta07) |
| Logs tab + bubble log count, native iOS (UIKit) | Done (beta07). In the owner's iPhone app since beta09; not checked feature by feature |
| **Unreleased, on branch `vnext`** (see [`ARCHITECTURE.md`](ARCHITECTURE.md)) | |
| `KtLog` renamed `Kotlog` | Done (breaking, announced in README and changelog) |
| Ingestion API, nested-capture dedupe, database v3 | Done, tested on the JVM |
| OkHttp interceptor and event listener (Android, desktop) | Done, tested on OkHttp 4.9.3, 4.12.1, 5.5.1; Retrofit sample checked on the Android emulator |
| HAR export (Compose, UIKit, API) | Done, tested (golden file); Android share checked on the emulator |
| Kotlin floors: 2.1.20 (Android, desktop), 2.2.0 (iOS, web) | Done: the library builds with Kotlin 2.2.20 (was 2.4.20, which made iOS need 2.4). Verified by the `compat/` apps (2.2.0: desktop, JS and Wasm run, Android builds, Compose overlay in browser apps; 2.1.20: desktop runs, Android builds) and the CI `compat` job (iOS simulator tests and framework links on Kotlin 2.2.0) |
| Web (js, wasmJs) targets, no-op | Done, tested (Node, JS and Wasm); `webApp` sample checked in a browser |
| WebSockets (Ktor plugin on every platform, OkHttp `kotlinspectWebSockets()`, Swift `KotlinspectWebSocket`, ingest API), database v4 | Done (2026-12-08). JVM tests on the OkHttp, CIO and Java engines with and without Kotlinspect (same frames either way), OkHttp 4.9.3/4.12.1/5.5.1, Ktor 3.0.0/3.3.1/3.5.2; Darwin engine and the Swift wrapper tested on the simulator in CI against a local echo server; Compose screens checked on the Android emulator; native UIKit screens UI-tested in CI |
| GraphQL recognition (all sources) | Done (2026-12-08). Detector tests on every platform; capture tests on the JVM; checked on the Android emulator |
| Swift package for pure iOS apps (`Kotlinspect`; Alamofire adapter in its own package, `swift/KotlinspectAlamofire`, published to `kotlinspect-alamofire`) | Done. Verified by the macOS CI workflow (`ios.yml`): Kotlin tests on the simulator, both packages' tests, interface check, sample UI tests in Debug and Release (inert, no database), Kotlinspect-only apps never fetch Alamofire, the adapter's published form, Alamofire 5.4.0 floor. **Not yet run on a real iPhone** |
| Old `KotlinspectSwiftUI` package | Removed on `vnext` |
| Minimum-version dependency floors | Done, verified with an old-toolchain Android app |
| Publishing to Maven Central | Working (manual). Free tier limit of about 1,000 files a month (see section 10) |
| GitHub releases | Automated by a workflow on tag push |
| AI agent skill | Published as `kotlinspect-skill.zip` on every release |
| Binary compatibility with newer Compose | Checked by hand before releases since beta09/beta11 (section 9); not automated |
| CI for tests | iOS/Swift only (`ios.yml` on every push); JVM tests and ABI checks still run by hand |

---

## 3. Releases so far

| Version | Highlights | On Maven Central |
|---|---|---|
| beta01 | First release: capture, sessions, retention, Compose UI everywhere | yes |
| beta02 | iOS: inspector in its own window, bubble drag fix | **no** (Publish was never clicked; superseded) |
| beta03 | Custom design (no Material 3), big speed fix, first native UIKit inspector | yes |
| beta04 | iOS inspector as a sheet (fixed "opens then vanishes"), method filter row | yes |
| beta05 | Split into `kotlinspect-core` + `kotlinspect`, native iOS bubble/toast, placeable overlays with session scoping, Swift package, oldest-compatible dependency floors | yes |
| beta06 | Kotlog (logger, new `kotlog` artifact), Compose Logs tab with tag/layer/level filters, bubble log count, database v2 migration | yes |
| beta07 | Native iOS Logs tab and bubble log count (parity with Compose), sample Kotlog demo, Kotlog docs and skill | yes |
| beta08 | iOS crash on the first `Kotlog` call (`NSLog` vararg) | **no** (dropped; folded into beta09) |
| beta09 | `IrLinkageError` on Compose iOS with newer Compose (`$stable` fields); includes the beta08 fix | yes |
| beta10 | iPhone apps took no taps (overlay window); no automatic window with `automatic = false` | yes |
| beta11 | Desktop `NoSuchMethodError` on newer Compose (`safeDrawing`); bubble anchored to an edge from the first frame; RTL mirroring; Compose log filters as dropdowns | yes |
| beta12 | RTL: Compose bubble was off screen since beta11 | yes |

Detailed notes per version live in [`CHANGELOG.md`](../CHANGELOG.md).

---

## 4. Mindset and principles

These shaped almost every decision. Keep them when extending the library.

1. **Zero setup.** One dependency, one `install(...)` line. No `init` call. Android picks up its
   context through a manifest-merged `ContentProvider`; UI modules register themselves through
   `ServiceLoader`. Anything that needs a setup step is a regression.
2. **Zero risk in release.** Off unless it is a debug build (or `allowInRelease = true`). When off:
   the plugin is a no-op, no database file is created, no UI appears, every API call is safe.
3. **Never break the host app.** All capture code is wrapped (`inspectorSafe { }` in the plugin):
   if Kotlinspect fails, the call goes unrecorded and the app's request proceeds untouched.
   Streaming bodies are teed, never buffered whole.
4. **Don't force upgrades.** Depend on the **oldest** versions that work, not the newest. Gradle
   picks the highest requested version, so a library that asks for "latest" drags every app up.
   Tests run against the floors; the sample app runs against the latest.
5. **Native where it matters.** iOS UI is UIKit (no Compose needed); Android/desktop use Compose.
   One shared data model and palette keep both looking and behaving the same.
   **Parity rule:** every UI feature lands in Compose *and* native iOS in the same release, along
   with the README and the agent skill. beta06 shipped logs without the iOS side and the owner
   asked that this never happen again.
6. **Deliberate public API.** `explicitApi()` and ABI validation in both modules. Cross-module
   internals are public only behind the opt-in `@InternalKotlinspectApi` and live in the
   `internal` package, which ABI dumps exclude.
7. **Verify, then claim.** Things are checked on a real emulator/consumer project where possible,
   and anything unverified is stated as such (see section 12).
8. **Readable, low-jargon communication** with the owner; plain explanations, exact steps when the
   owner has to act (Central Portal, Xcode, Git Bash).

---

## 5. Repository layout

```
kotlinspect/                        repo root
├── kotlinspect-core/               core artifact: capture, storage, sessions, API, native iOS UI
├── kotlinspect/                    Compose artifact: Compose UI on top of core
├── kotlog/                         Kotlog logging API, no dependencies
├── shared/ androidApp/ desktopApp/ iosApp/   sample app (Compose Multiplatform)
├── Package.swift  swift/           optional KotlinspectSwiftUI Swift package
├── skills/kotlinspect/             AI agent skill (SKILL.md + references/)
├── scripts/setup-maven-central.sh  saves Central + signing credentials to ~/.gradle
├── .github/workflows/release.yml   creates GitHub releases on v* tags
├── docs/PROJECT_STATE.md           this file
├── CHANGELOG.md  README.md  LICENSE (Apache 2.0)
└── gradle/libs.versions.toml       versions: ks-* = library floors, the rest = sample (latest)
```

---

## 6. Architecture

### 6.1 Modules

```
            app code
               │  install(KotlinspectPlugin)
               ▼
┌──────────────────────────────────────────────┐
│ kotlinspect-core                              │
│  Ktor plugin → Runtime (write queue) → Room   │
│  Sessions · Retention · Redaction · API       │
│  KotlinspectHost (facade for UI modules)      │
│  iOS: native UIKit bubble/toast/inspector     │
└──────────────────────────────────────────────┘
               ▲ ServiceLoader (Android, JVM)
┌──────────────────────────────────────────────┐
│ kotlinspect (Compose)                         │
│  Bubble · Toast · Inspector · KotlinspectOverlay │
│  Android: overlay per Activity + inspector Activity │
│  Desktop: owned dialogs + inspector window    │
└──────────────────────────────────────────────┘
```

- **`kotlinspect-core`** has no Compose dependency. SwiftUI/UIKit iOS apps use it alone.
- **`kotlinspect`** depends on core (`api`), adds Compose UI. It is what most apps add.
- **`kotlog`** (package `io.github.asterx5.kotlog`) has no dependencies. Core depends on it (`api`)
  and registers a `KotlogSink` (ServiceLoader on Android/JVM, `@EagerInitialization` on iOS), so
  `Kotlog` entries reach the database with no setup.
- Both share package `io.github.asterx5.kotlinspect`; internals under `...kotlinspect.internal`.

### 6.2 Capture pipeline (`KotlinspectPlugin`, `HttpCapture`)

The plugin hooks Ktor's pipelines:

| Hook | Where | Does |
|---|---|---|
| `SetupRequest` | request pipeline | Picks up the session from the coroutine context (`withKotlinspectSession`) |
| `MonitoringHook` | `sendPipeline` Monitoring phase | Wraps the **whole** exchange (engine + receive pipeline). Creates the record (Pending), catches failures (Failed) and cancellation (Cancelled) |
| `AfterReceiveHook` | `receivePipeline` After phase | Saved bodies (normal calls) are read from Ktor's in-memory copy; streaming bodies get a **tee** channel that passes bytes through and keeps the first N. WebSocket handshakes (ws/wss) are recorded without touching the body |
| `WebSocketSessionHook` | `responsePipeline` After phase | Hands the app a `DefaultClientWebSocketSession` over `RecordingWebSocketSession`, which delegates everything to the original session and only wraps `incoming`, `outgoing` and `send` (by interface delegation, so close, cancel and `invokeOnClose` are the original channels'). The record ends with the session's `closeReason`, or with the call's job for raw sessions |
| `Send` | `HttpSend` | A rule chain (empty in v1), reserved for mocking/error injection later |

Each redirect hop or retry is recorded separately (each runs the send pipeline).

Body handling: truncated to `maxBodyBytes` (256 KB default) with the full size kept; binary
skipped by content type or by sniffing; a multi-byte character cut by truncation is dropped;
redaction (headers, query params, custom body redactors) is applied before storing.

The streaming tee uses Ktor's `wrapWithContent` (deprecated in favor of `replaceResponse`, which
only exists from Ktor 3.2). It is kept on purpose to support Ktor 3.0/3.1.

### 6.3 Runtime (`KotlinspectRuntime`)

- Created lazily on first use, only when enabled. One per process.
- **All writes go through a single sequential queue** (a coroutine draining a channel). Capture
  submits "begin / update / finish" snapshots without waiting; ordering is guaranteed.
- On start: marks calls left Pending by a killed process as Cancelled ("Interrupted"), drops
  in-memory-only sessions, resolves the current session, applies retention.
- Retention runs again ~1.5 s after calls finish (debounced).
- Computes columns no capture source provides (GraphQL type, name and error count; WebSocket
  counters) and puts them back on every write, since sources write whole record snapshots.
- WebSocket messages are queued on the loop and written every 100 ms with the record's counters,
  so a busy socket costs at most ten writes a second. Each socket keeps its newest 1,000 messages.
  If its record was cleared while open, the socket is recorded again from the next message; if its
  session was deleted, it is no longer recorded.

### 6.4 Sessions

- **Policies:** `NewPerLaunch` (default), `Fixed(name)`, `Manual` (last active, across launches).
- **Tagging:** per request `kotlinspectSession("x")`, per coroutine `withKotlinspectSession("x")`
  or `KotlinspectSessionContext`, per client `install(KotlinspectPlugin) { session = "x" }`.
- Sessions carry tags and key-value metadata. Named sessions are created on demand.

### 6.5 Storage (Room, `kotlinspect.db`)

- Tables: `records` (one row per call or WebSocket: generic columns + HTTP columns + HAR-style
  timing + WebSocket counters + GraphQL details), `ws_messages` (WebSocket messages; foreign key to
  `records` with `ON DELETE CASCADE`, which Room turns on with `PRAGMA foreign_keys`), `sessions`,
  `kv` (active session), `logs`.
- Lists sort by `COALESCE(lastActivityAt, startedAt)`: a WebSocket rises with each message; calls
  never set `lastActivityAt`.
- Driver: Android framework SQLite; bundled SQLite on JVM and iOS.
- Location: Android app `databases/`; iOS `Application Support/Kotlinspect/`; desktop
  `~/.kotlinspect/<desktopAppName or main class>/`. `InMemoryOnly` retention uses no file.
- The inspector list reads a **summary projection** (no headers/bodies); the bubble uses **one
  aggregate query**. This was the main fix for an earlier sluggish inspector.
- Schema exported to `kotlinspect-core/schemas/`. Migrations: auto-migrations 1→2→3→4, each tested
  from a database built from the exported schema (`MigrationTest`, `MigrationV3Test`, `MigrationV4Test`).

### 6.6 Retention

`Forever`, `MaxAge(duration)`, `MaxCount(n)` (default 1000), `MaxSize(bytes)`, `InMemoryOnly`.
Global policy plus per-session overrides (`retentionFor(name, policy)` or on `startSession`).
Pending calls are never deleted.

### 6.7 UI layer

**Core ↔ UI contract.** UI modules never touch the database or runtime directly. They use
`KotlinspectHost` (flows of sessions, call summaries, a record, counts; session actions; toast
streams) and implement `KotlinspectUiProvider` (`install`, `onStarted`, `openInspector`).
Both are `@InternalKotlinspectApi`. Core discovers providers with `ServiceLoader` on Android and
JVM (file `META-INF/services/io.github.asterx5.kotlinspect.internal.KotlinspectUiProvider` in the
Compose module). On iOS, core uses its own native UI directly.

**Shared UI model (core, `internal/uimodel`).** Status/method filters, toast batching
(`ToastController`), bubble counts, cURL builder, JSON tokenizer and the `KsPalette` colors are
written once and used by both the Compose and the UIKit UIs.

**Automatic vs placed overlay.**
- Automatic: Android adds a pass-through `ComposeView` to each started Activity's decor view;
  desktop uses transparent dialogs owned by the app's main window; iOS uses a pass-through
  `UIWindow` holding the native `OverlayView`.
- Placed: `KotlinspectOverlay(sessionId)` (Compose) or `KotlinspectUIKit.makeOverlayView(sessionId)`
  (UIKit, also used by the Swift package). A placed overlay registers itself with the host; while
  any is on screen, the automatic one hides. `bubble { automatic = false }` disables it entirely.
- A `sessionId` scopes bubble counts, toasts and which session the inspector opens on.
- iOS automatic window (`PassthroughWindow`): it claims touches only inside the bubble, in
  `pointInside` (a `hitTest` returning null was not enough; iPhone apps took no taps, beta10). It is
  not created at all with `bubble { automatic = false }`; the internal `Platform.onConfigChanged`
  hook installs or removes it when `configure` changes that setting at runtime.

**Compose bubble placement.** The resting place is an **anchor** (left or right edge plus a fraction
of the height, default right edge at 70%), not pixels, so it follows any size change: a desktop
window laid out before its final size, rotation, split screen. Pixels are tracked only while
dragging, then it snaps to the nearest edge. It is placed with `absoluteOffset` inside a Box
aligned to `AbsoluteAlignment.TopLeft`, so right-to-left apps (Arabic, Hebrew) neither mirror the
drag (beta11) nor push the bubble off screen (beta12).

**Safe area.** expect/actual `Modifier.safeAreaPadding()` (`SafeArea.kt`): Android and iOS use
`WindowInsets.safeDrawing`; desktop pads nothing. Desktop must not touch `safeDrawing`, whose JVM
file class moved in newer Compose (beta11).

**Inspector.**
- Compose: list screen (session header, stats strip, search, status chips on one row, method chips
  for methods present, per-row timing bars) → detail (status hero, URL + query table, send/wait/receive
  timing, header tables, JSON highlighting with line numbers rendered lazily). Navigation is a
  small internal two-screen back stack (Navigation 3 was removed; see decisions). Android runs it in
  `KotlinspectActivity`, desktop in its own window.
- Logs tab (Compose, `LogsScreen.kt`): search plus Level, Tags and Layers **dropdown pills**
  ("Tags ▾", "Tags · 2 ▾") opening a menu of values present with counts, check marks and Clear. The
  menu is a plain `Popup` in the inspector's style (no Material 3), stays open for multi-select, and
  closes on outside tap or back. `FilterMenuPanel` renders the contents. Filters with a single value
  are hidden. Same model as the native iOS menus.
- iOS: native UIKit (`NativeInspector`): navigation controller, Network/Logs switch, searchable
  tables, status and method segmented controls, Level/Tags/Layers menus, sessions menu, copy menu,
  attributed-text detail. Presented as a page sheet
  on a transparent host in its own window (avoids depending on the app's view controllers, which
  broke in SwiftUI apps). iOS 14+.

**Design.** Own palette (ink-dark / paper-light, violet accent), own components on Compose
foundation (no Material 3). Bubble and toast are dark in both themes.

### 6.8 Release gating

`isEnabled = config.enabled && platform ready && (debug build || allowInRelease)`.
Debug build means: Android `FLAG_DEBUGGABLE`; iOS `Platform.isDebugBinary`; desktop "not a
jpackage app" (override with `-Dkotlinspect.debug=true|false`).

### 6.9 Logging (Kotlog)

- `Kotlog.v/d/i/w/e/wtf(tag, message, layer?, throwable?)` and `log(LogLevel, ...)`. Prints via
  `android.util.Log`, `NSLog`, or stdout/stderr (`consoleEnabled` turns this off), then hands a
  `KotlogEntry` to registered sinks. Sink failures are swallowed.
- Core's sink forwards to the runtime, which batches entries (50 ms, up to 500) into the `logs`
  table of the **current** session, caps messages at 32,000 chars and trims past `logs.maxCount`
  (5,000). Release builds: printing only, nothing stored.
- Database version 2 adds `logs` with an `AutoMigration(1 → 2)`; `MigrationTest` builds a v1 file
  from the exported schema and checks data survives.
- UI: Compose `LogsScreen.kt` and native `NativeInspector.kt` (Network/Logs switch, Level/Tags/Layers
  menus). Both use the shared `filterLogs`, `presentValues`, `presentLevels` and palette
  `levelColor`. `BubbleCounts.logs` drives the small pill on both bubbles.

### 6.10 Hooks kept for v2 (built, not exposed)

Generic record model (`source`/`kind` columns), `RecordSource`/`RecordSink` SPI, endpoint key
(`GET host/users/{id}`) and fingerprint per call, the rule chain, HAR-friendly timing fields.

---

## 7. Public API (summary)

```kotlin
// Ktor
install(KotlinspectPlugin) { session = "payments"; enabled = true }
client.get(url) { kotlinspectSession("checkout") }
withKotlinspectSession("onboarding") { ... }

// Configuration (call early)
Kotlinspect.configure {
    enabled; allowInRelease; sessionPolicy; retention; maxBodyBytes; desktopAppName
    redactHeaders(...); unredactHeaders(...); redactQueryParameters(...)
    headerRedactor { name, value -> ... }; bodyRedactor { type, body, isRequest -> ... }
    retentionFor("name", policy)
    bubble { enabled; automatic; showLogCount }
    logs { enabled; maxCount }
    toast { enabled; filter; durationMillis; batchWindowMillis }
}

// Sessions and observation
Kotlinspect.startSession(name, tags, metadata, retention); switchSession; clearSession; deleteSession; clearAll
Kotlinspect.addSessionTags(...); putSessionMetadata(k, v)
Kotlinspect.callCount / inFlightCount / errorCount / logCount / latestCall / calls / sessions / currentSession   // Flows
Kotlinspect.openInspector(sessionId); setBubbleVisible(...); isEnabled

// Logging (kotlog)
Kotlog.v/d/i(tag, message, layer?); Kotlog.w/e/wtf(tag, message, layer?, throwable?)
Kotlog.log(LogLevel, tag, message, layer?, throwable?); Kotlog.consoleEnabled; LogLayer.X.value

// UI
KotlinspectOverlay(modifier, sessionId)                    // Compose
KotlinspectUIKit.shared.makeOverlayView(sessionId:)        // Swift / UIKit
KotlinspectUIKit.shared.openInspector(sessionId:)
KotlinspectOverlay(sessionId:) / KotlinspectInspector.open() // KotlinspectSwiftUI package
```

Exact signatures are tracked in `kotlinspect-core/api/`, `kotlinspect/api/` and `kotlog/api/`.

---

## 8. Dependency floors

Declared by the library (`ks-*` entries in `libs.versions.toml`). Built with Kotlin 2.2.20 with
`languageVersion`/`apiVersion` 2.1 and `coreLibrariesVersion = 2.1.20` (web targets: 2.2, as
Kotlin/JS and Wasm accept only their compiler's standard library). **Keep the build compiler on
2.2.20:** iOS and web klibs carry the compiler's ABI version (2.2.0), which older compilers refuse
when newer, and iOS klibs also depend on the compiler's Apple SDK bindings (2.2.21's are newer and
broke iOS apps on 2.2.0-2.2.20). AGP 9.1.1 needs at least 2.2.10. The sample's libraries are pinned
to the newest built with Kotlin 2.2.20 or older (Compose 1.10.3, Ktor 3.3.1).

| Dependency | Minimum | Why this floor |
|---|---|---|
| Kotlin (stdlib) | 2.1.20 | uses `kotlin.concurrent.atomics`, `Uuid` |
| Ktor client | 3.0.0 | 3.x plugin and IO APIs |
| Compose (CMP / Jetpack) | 1.7.0 | foundation APIs used by the UI |
| kotlinx-coroutines | 1.9.0 | required by Ktor 3.0 |
| kotlinx-serialization-json | 1.6.3 | JSON element parsing only |
| Room / SQLite bundled | 2.7.0 / 2.5.0 | first stable KMP releases |
| AndroidX Activity (Compose module) | 1.8.2 | `enableEdgeToEdge`, `BackHandler` |
| Android | minSdk 24, compileSdk 34 | dependencies need 34 |
| iOS native UI | iOS 14 | UIKit menus/actions APIs |

Removed on purpose: **Navigation 3** (forced Compose 1.10 + Kotlin 2.2.20 for two screens),
**kotlinx-datetime** (0.7 moved `Instant`, would break apps on 0.6; replaced by platform calendars),
**Material 3**.

---

## 9. Testing and verification

**Automated** (`./gradlew :kotlinspect-core:jvmTest :kotlog:jvmTest`): **55 + 6 tests**, run against the floor versions.
The Compose module has no automated tests.

| Suite | Covers |
|---|---|
| CaptureTest | success, request body/headers, network failure, 4xx with `expectSuccess`, pending→cancelled, streaming tee, abandoned stream, binary, disabled plugin |
| RedactionAndTruncationTest | default and custom header/query/body redaction, truncation, multi-byte cut, binary sniffing |
| SessionTest | all three policies, per-request/coroutine/client sessions, start/switch/clear/delete, interrupted calls |
| RetentionTest | max count/age/size, per-session overrides, in-memory sessions, pending never removed |
| DisabledStateTest | release gating, `allowInRelease`, master switch, **no database file created**, safe no-op API |
| OverlayModelTest | session-scoped counts and toasts, embedded overlay hides automatic, `automatic = false` |
| PureLogicTest | endpoint keys, fingerprints, content types, buffers, retention codec, JSON, cURL, toasts, filters |
| LogTest | log storage order, Kotlog end to end, clear/delete with the session, trimming, disabled, bubble counts |
| MigrationTest | a version-1 database (built from the exported schema) opens as version 2 with its data |
| MigrationV4Test | a version-3 database opens as version 4: data kept, new columns defaulted, messages cascade |
| KtorWebSocketTest | Ktor WebSockets on OkHttp, CIO and Java engines against a real server, with and without the plugin: same frames, recorded messages in order, close codes (client, server), session form with iteration and flows, refused handshake, cancellation, Ktor on OkHttp with the interceptor or the WebSocket factory recorded once, disabled plugin untouched |
| OkHttpWebSocketTest | `kotlinspectWebSockets()`: conversation, the listener gets the returned socket, interceptor + factory recorded once, interceptor alone, server close, refused handshake, cancel, session tag, disabled |
| WebSocketStorageTest | list order by activity, counts (not in flight, not in the average), redaction and truncation, nothing after the end, the 1,000-message cap, clearing or deleting the session while open, retention and cascade, interrupted on relaunch, HAR `_webSocketMessages` |
| GraphQlTest (common) / GraphQlCaptureTest | detection (documents, names, types, fragments, strings, comments, GET, persisted, batches, look-alikes), error counts, Ktor and ingest records |
| DarwinWebSocketTest (iOS, CI) | Ktor's Darwin engine against the CI echo server, with and without the plugin |
| KotlogTest (kotlog) | levels, layers, console text, sinks, sink failures swallowed |

**ABI:** `./gradlew checkLegacyAbi` for all three modules (the Kotlin 2.2 task name).

**Binary compatibility with newer dependencies** (by hand, before each release). The library is
compiled against old floors but runs on whatever newer versions the app uses; a mismatch only shows
at run time, and the sample app (which builds the library from Maven Local against the latest
versions) does not catch it.
- iOS: `klib dump-ir-signatures` on the kotlinspect iOS klib. `$stable` entries must all be
  `io.github.asterx5`; every imported `androidx.compose` signature must exist in the current
  Compose klibs (inherited members excepted). kotlinspect-core was checked the same way against
  the newest Ktor, coroutines, serialization and Room.
- Desktop: scan the jvm jar's references to `androidx/compose` methods and fields against a current
  Compose desktop classpath (done for 1.12 in beta11).

**Manual, on the Android emulator:** every call type in the sample, bubble/toast/inspector, filters,
redaction, sessions, release build disabled, scrolling at ~60 fps in a debug build, the old-toolchain
consumer app (Kotlin 2.1.20 / AGP 8.7 / Compose 1.7 / Ktor 3.0) building, resolving to its own
versions and running, and all overlay modes (automatic, in layout, session-scoped, back to automatic).

**Owner-tested on real devices:** at beta12 the owner reports Kotlinspect stable in their own Compose
Multiplatform app (Koin, Material 3, a recent Compose, Arabic and English) on Android, iPhone (built on a
friend's Mac) and desktop. The beta08–beta12 fixes all came from that testing. An Android phone was
also checked in Arabic and English for beta12 (bubble rests on the right edge, drags to the left).

---

## 10. How to build, release and publish

Environment used: Windows, Android Studio JBR as `JAVA_HOME`, Git Bash. Common commands:

```bash
./gradlew :kotlinspect-core:jvmTest
./gradlew checkLegacyAbi                       # updateLegacyAbi after deliberate API changes
./gradlew :kotlinspect-core:publishToMavenLocal :kotlinspect:publishToMavenLocal
./gradlew :androidApp:assembleDebug            # sample consumes the library from Maven Local
./gradlew :desktopApp:run
```

iOS klibs cross-compile on Windows (`compileKotlinIos*`), which type-checks iOS code; linking a
framework or running iOS needs a Mac.

**Release checklist**
1. Bump `kotlinspect.version` in `gradle.properties` and the sample entry in `libs.versions.toml`;
   update README version mentions and add a `CHANGELOG.md` section with the exact version heading.
2. Run tests, ABI check, publish to Maven Local, build the sample.
3. Upload: `./gradlew :kotlog:publishToMavenCentral :kotlinspect-core:publishToMavenCentral :kotlinspect:publishToMavenCentral --no-configuration-cache`.
   All three modules land in **one** deployment (`io.github.asterx5-<version>`).
4. Owner signs in to https://central.sonatype.com **with GitHub** (that account owns the uploads)
   → Publish → Deployments → Publish. Versions are permanent.
5. Commit, then `git tag -a vX.Y.Z` and push the tag. The release workflow creates the GitHub
   release (notes from the changelog, install lines, skill zip) and marks it Latest.

**Publishing limits.** Maven Central counts files per calendar month per organization; the free
threshold shown to the owner is about **1,000 files a month**. One Kotlinspect release is roughly
**330 files** (3 artifacts × 5 targets, each with jars/klibs, sources, javadoc, pom, module,
signatures and checksums), so about **2–3 releases a month** fit. October 2026 used 2,320, which
started a 30-day grace period ending **2026-11-21**; after it, uploads that would keep a month over
the limit are refused until the next month. Group changes into fewer releases, test with
`publishToMavenLocal`, and drop (don't publish) deployments that are not wanted. Community
projects can ask Sonatype for a higher limit.

**Credentials** (never in the repo): Central user token and the GPG signing key live in
`C:\Users\11\.gradle\gradle.properties`, written by `scripts/setup-maven-central.sh`. Signing key
ID `302A4FC3732B5A8A` (public key on keyserver.ubuntu.com). The `io.github.asterx5` namespace is
verified on the GitHub-login Central account.

---

## 11. Decisions log (why things are the way they are)

| Decision | Reason |
|---|---|
| Single sequential write queue | Ordering of begin/update/finish without locks; capture never waits on the database |
| Monitoring phase for lifecycle | Wraps engine and body saving, so failures while reading the body are caught |
| Tee only streaming bodies | Normal responses are already saved in memory by Ktor; streaming must not be buffered or stalled |
| Own design, no Material 3 | Owner wanted a distinctive UI; also fewer dependencies and faster rendering |
| Summary projection + one aggregate query | The list loaded every body on each update; this was the sluggishness |
| Native UIKit on iOS | Compose iOS UI felt non-native; also needed for apps without Compose |
| Inspector in its own window, as a sheet | Presenting on the app's view controllers failed in SwiftUI apps; animating a window's transform left it off screen |
| Split core / Compose artifacts | SwiftUI apps must not pull Compose |
| `KotlinspectHost` facade + `@InternalKotlinspectApi` | UI modules need data, but Room DAOs and the runtime stay internal |
| ServiceLoader for UI providers | Keeps zero setup after the split |
| Oldest dependency floors | Gradle's "highest wins" would otherwise force apps to upgrade; found and fixed real bugs (Ktor 3.0 `Url.segments` crash, compileSdk 37 requirement) |
| Removed Navigation 3 | Two screens did not justify Compose 1.10 + Kotlin 2.2.20 minimums (owner approved) |
| Swift package uses the Objective-C runtime | The package cannot know the app's framework name; `KotlinspectUIKit` has a fixed `@ObjCName(exact = true)` |

---

## 12. Known gaps, risks and gotchas

**Not verified yet (needs a Mac / iPhone):**
- A SwiftUI or UIKit app using only `kotlinspect-core` (the owner's iPhone app is Compose
  Multiplatform), including `KotlinspectUIKit.makeOverlayView`.
- The native iOS screens checked feature by feature (Logs menus, log detail, copy actions); they
  run in the owner's app but nobody has gone through them systematically.
- Calling `Kotlog` from Swift (`Kotlog.shared.d(tag:message:layer:)`) with `kotlog` exported.
- The Swift package (`vnext`) on a real iPhone: CI runs it only on simulators.

**Limitations:**
- iOS and web apps need Kotlin 2.2.0+ (klibs built by Kotlin 2.2.20, `abi_version=2.2.0`); Android
  and desktop need 2.1.20+. Going lower for iOS would mean building with Kotlin 2.1 and AGP 8.
- On web Kotlinspect is a no-op (no capture, storage or UI).
- Released versions (beta12) capture Ktor only. `vnext` adds OkHttp/Retrofit (Android, desktop),
  URLSession/Alamofire (Swift package), WebSockets and GraphQL labels.
- WebSockets: Ktor messages are recorded when the app sends them and takes them from `incoming`
  (not on arrival, and not when read with `select`); raw sessions are listed without messages.
  OkHttp sockets need `kotlinspectWebSockets()`, URLSession tasks `KotlinspectWebSocket` (not
  automatic). Binary messages are stored as a size only. Pings and pongs are not listed.
- `kotlinspect-core/api/android/kotlinspect-core.api` is no longer checked: KGP 2.2's
  `checkLegacyAbi` covers the JVM and klib dumps only, so that file is stale since the move to 2.2.
- The Swift package's simulator slice is arm64 only (no Intel Mac simulators).
- Swift needs the app framework to `export` `kotlinspect-core` (and `kotlog` to call `Kotlog`).
- Native iOS log filter menus close after each pick (keeping them open needs iOS 16).
- Native iOS UI needs iOS 14.
- CI covers iOS and Swift only (`ios.yml`); JVM tests, ABI checks and the binary-compatibility
  scans still run locally, by hand.
- Maven Central file limit: about 2–3 releases a month (section 10).

**Gotchas met during development:**
- **Set the JVM target on every jvm() target.** Without it the desktop jar is compiled for the JDK
  running the build (Java 21 here): beta04-beta12 shipped Java 21 bytecode, which apps on Java 11/17
  cannot load. All modules now use `JvmTarget.JVM_11`; check with
  `unzip -p <jar> <some>.class | od -An -tu1 -j6 -N2` (55 = Java 11).
- Python on this Windows machine defaults to cp1252; always pass `encoding='utf-8'` in scripts
  that edit sources (it corrupted `·` characters once). Bash heredocs passed through tools can also
  turn `'\n'` literals into real newlines; prefer the editor for such lines.
- The Android emulator (`Medium_Phone_API_36.1`) has ~300 MB free; installs need
  `settings put global sys_storage_threshold_percentage 1` (reset when started with
  `-no-snapshot-save`).
- `jsonplaceholder.typicode.com` often resets connections from the emulator; failures there are the
  network, not the library.
- **Compose stability fields break iOS linking.** When a composable receives a value whose type
  comes from another library (e.g. `ProvidedValue` via `CompositionLocalProvider`,
  `InfiniteTransition`), the Compose compiler reads that type's `$stable` field. Compiled against
  the 1.7 floor it reads the field directly; newer Compose made it private (with a getter), so iOS
  apps on new Compose crash with `IrLinkageError` (beta09 fix). Android/JVM are unaffected. Check
  after UI changes: `klib dump-ir-signatures <kotlinspect iOS klib> | grep '\$stable'` must list only
  `io.github.asterx5` entries.
- **Desktop links Compose by JVM class, not by name.** A top-level Compose API is reached through
  its file's JVM class (`WindowInsets.safeDrawing` lives in `WindowInsets_notMobileKt`), and newer
  Compose moves such declarations between files. Built against the 1.7 floor, the desktop jar then
  throws `NoSuchMethodError` in apps on new Compose (beta11 fix). The library's own desktop sample
  compiles from source, so it cannot catch this. Before a release, scan the published-shape jvm jar
  against a current Compose desktop classpath for every `androidx/compose` method and field it
  references, and keep platform-specific Compose APIs (insets, window, AWT) behind expect/actual.
- **iOS overlay windows must refuse touches in `pointInside`.** A `hitTest` that returns null for
  everything but the bubble still left iPhone apps taking no taps (beta10 fix). The automatic
  window claims only the bubble's area, and is not created at all with `bubble { automatic = false }`.
- Kotlin/Native does not bridge a Kotlin `String` passed as a C vararg (`NSLog("%@", s)` crashed,
  beta08 fix). Pass strings only through typed parameters.
- The Compose Gradle plugin is intentionally **not** applied to the library modules (it warns when
  the library compiles against an older Compose than the plugin version).

---

## 13. Roadmap / next steps

Suggested order:

0. **1.0.0-beta13 (December 2026)** is the device-test beta of `vnext`: version set, `main`
   updated, `release-ios.yml` run for the Swift package (prereleases skip the device gate and may
   ship without the Alamofire adapter; they are GitHub prereleases, never "Latest"). Maven Central
   is the owner's call (one of the month's two uploads). If the owner's device tests pass, 1.0.0
   follows the full steps below.
   **Release `vnext` (November 2026, after the Maven Central file limit resets):** check the
   Swift sample on a real iPhone, open an exported HAR in Chrome DevTools, try the desktop save
   dialog; replace `1.0.0-SNAPSHOT` (`gradle.properties`, `libs.versions.toml`) and the changelog's
   "Unreleased" heading with the version; merge `vnext` into `main`;
   (owner decision 2026-12-09: the Alamofire adapter stays in the repository but is not published;
   Alamofire and Moya are captured automatically. Publishing it later only needs the empty public
   repository `asterx5/kotlinspect-alamofire` and the secret `ALAMOFIRE_REPO_TOKEN`); run `release-ios.yml` (it tags both repositories, so do not push tags by
   hand); publish to Maven Central.
1. **Verify on iPhone** what the owner's Compose app does not exercise: a SwiftUI/UIKit app on `kotlinspect-core`, the Swift package, `Kotlog` from Swift, and a pass through the native screens.
2. **iOS for older Kotlin:** done for 2.2 (`vnext`). Kotlin 2.1 on iOS would need the library built
   with Kotlin 2.1 and AGP 8; not planned.
3. **CI workflow:** run `jvmTest` and `checkKotlinAbi` on pushes; automate the two binary-compatibility
   scans (iOS klib against current Compose klibs, desktop jar against the current Compose classpath).
   The macOS workflow (`ios.yml`, `vnext`) already builds and UI-tests the Swift sample; a Compose
   iOS sample smoke run there would have caught beta08–beta10.
3. **Android-only reach:**
   - OkHttp/Retrofit interceptor: done on `vnext`.
   - `kotlinspect-no-op` artifact for `releaseImplementation`, so the code is not shipped in release APKs.
   - An Android-only test app.
4. **v2 features** (hooks already exist): mocking and error injection (rule chain), HAR import
   (export is done on `vnext`), duplicate-call warnings and session diff (endpoint key + fingerprint).
   WebSockets and GraphQL: done on `vnext`. Possible follow-ups: SSE events as messages, GraphQL
   operations inside graphql-ws messages, binary message previews, Alamofire's WebSocketRequest.
5. **Web targets:** done as a no-op (`vnext`). Real capture on web (fetch/XHR, in-memory store and
   the Compose UI) is a possible later step.
6. Out-of-scope items from the original v1 scope, still open: Android system notifications,
   shake-to-open, a desktop viewer pulling sessions from devices.

---

## 14. Original v1 scope vs. today

| v1 scope item | Status |
|---|---|
| Ktor plugin on Android/iOS/desktop with details, timing, failures | Done |
| Lifecycle (pending/complete/failed/cancelled) | Done |
| Truncation, binary skipping, safe streaming | Done |
| Default + custom redaction | Done |
| Session policies, runtime start/switch/clear, per-request + coroutine tagging, metadata | Done |
| Isolated Room DB, retention (global + per-session) | Done |
| Bubble (count, in-flight, error tint, draggable) | Done |
| Toast with batching and filter | Done |
| Inspector (session picker, search, status/method filters, tabs, pretty JSON, cURL) | Done |
| "Navigation 3 used internally" | **Changed:** replaced by an internal back stack (dependency floor) |
| Public API with Flows | Done |
| One dependency, runtime gating, Maven Central | Done (now two artifacts: Compose and core) |
| v2 hooks (record model, source SPI, endpoint key, rule chain, HAR timing) | Done, not exposed |
| `explicitApi()`, ABI validation, tests, sample on 3 platforms, README | Done |
| Tag 1.0.0 | **Pending:** still in beta until iOS is verified |

Beyond the original scope: native UIKit iOS UI, `kotlinspect-core` without Compose, placeable and
session-scoped overlays, Swift package, Postman-style request builder in the sample, AI agent
skill, automated GitHub releases.
