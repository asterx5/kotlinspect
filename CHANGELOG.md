# Changelog

All versions are on Maven Central as `io.github.asterx5:kotlinspect:<version>`.

## 1.0.0-beta13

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

- New experimental ingestion API (`KotlinspectIngest`, `CaptureSource`, `CaptureHandle`) so capture sources other than the Ktor plugin can record calls through the same redaction, sessions, retention and UI. Opt in with `@OptIn(ExperimentalKotlinspectApi::class)`.
- A request seen by two capture sources (Ktor on an OkHttp client with the Kotlinspect interceptor, Alamofire over the automatic URLSession capture) is stored once. `dedupeNestedCaptures = false` turns this off.
- The inspector (Compose and native iOS) shows an operation name as the call title when a source provides one, a small source badge when a session mixes sources, the source, protocol and server address in the details, and DNS, connect and TLS time when a source measures them.
- Database version 3; the migration keeps every call, session and log.
- **iOS apps can use Kotlinspect from Kotlin 2.2.0.** Up to 1.0.0-beta12 the iOS libraries were built with Kotlin 2.4, so iOS apps needed Kotlin 2.4 (older Kotlin/Native compilers cannot read them); they are now built with Kotlin 2.2. Android and desktop keep the Kotlin 2.1.20 floor.
- **Web (js, wasmJs) targets** in every module, so a Kotlin Multiplatform project with web targets keeps Kotlinspect in `commonMain` (Kotlin 2.2.0 or newer). On web Kotlinspect is a no-op: everything compiles and runs, nothing is captured or shown, the Ktor plugin passes calls through untouched, HAR export reports "not supported on web", and Kotlog prints to the console.
- **Swift package for pure iOS apps** (`https://github.com/asterx5/kotlinspect`, product `Kotlinspect`; the Alamofire adapter is the separate package `https://github.com/asterx5/kotlinspect-alamofire`, same version, so apps without Alamofire never download it): zero setup in Debug builds, automatic URLSession capture, an Alamofire (and Moya) adapter, sessions, HAR export, Kotlog and the native inspector, with a Swift API (`Kotlinspect.start`, `AsyncStream` observers, `kotlinspectOverlay()`, `KotlinspectInspectorView`). It ships the engine as a prebuilt XCFramework attached to each release.
- **Breaking for Swift package users:** the old `KotlinspectSwiftUI` product is gone. KMP apps place the overlay through their own framework (see the README); pure Swift apps use the new `Kotlinspect` product.
- **HAR export:** any session or a single call becomes a HAR 1.2 file for Chrome DevTools, Charles, Proxyman or Insomnia. *Export as HAR* in the sessions panel and *Share as HAR* on a call, in the Compose and native iOS inspectors; Android and iOS open the share sheet, desktop asks where to save. `Kotlinspect.exportHar(sessionId)` and `exportHar(callIds)` (experimental) with `HarExportOptions`. Exports contain only what the inspector shows, so redaction applies, and are cleaned up after 24 hours.
- **OkHttp and Retrofit** on Android and desktop: `OkHttpClient.Builder().kotlinspect()` (or `KotlinspectInterceptor`) records every call on that client, in the same dependency and without adding OkHttp to apps that don't use it. Works with OkHttp 4.9 and newer, including 5.x. Per-client and per-request sessions, `peekBody` read-ahead up to `maxBodyBytes`, gzip bodies decoded, event streams and one-shot or duplex bodies left untouched. Optional `KotlinspectEventListenerFactory` adds DNS, connect, TLS, send, wait and receive times.
- **WebSockets:** connections are recorded with every message sent and received, live. Ktor WebSockets are recorded by the plugin with nothing to add (the session is not changed); OkHttp sockets through `okHttpClient.kotlinspectWebSockets()`; URLSession WebSocket tasks in the Swift package through `KotlinspectWebSocket`; anything else through `KotlinspectIngest.beginWebSocket` (experimental). An open socket is listed as OPEN, rises to the top of the list with each message and is not counted as in flight. A new screen (Compose and native iOS) shows its messages with Sent/Received filters and search, its handshake and its close code; each message opens in full, pretty-printed when JSON. Text messages are redacted and truncated like bodies, binary messages listed by size, and each connection keeps its newest 1,000 messages. HAR exports include WebSockets with Chrome's `_webSocketMessages`.
- **GraphQL:** operations are recognized in calls from any source (JSON and `application/graphql` bodies, GET, persisted queries, batches) and listed by operation name with a GraphQL tag; the details show the type. A response with an `errors` array is shown and counted as an error even with status 200 (so `Kotlinspect.errorCount` includes it; `inFlightCount` does not count open WebSockets).
- Database version 4; the migration keeps every call, session and log.
- Fix (Swift package, before any release of it): the automatic URLSession capture took over the handshake of WebSocket tasks on `URLSession.shared`, `.default` and `.ephemeral` sessions and re-issued it as a plain request, so such WebSockets failed with "The network connection was lost". WebSocket and stream tasks are now left alone.
- Fix: with OkHttp 5, a WebSocket handshake passing through the Kotlinspect interceptor stayed "in flight" forever (reading a 101 response's body throws there). It is now recorded as finished, and a response body that can't be read no longer leaves a call unfinished.
- Fix: the desktop (JVM) jars were compiled for Java 21 (class file 65), so desktop apps running on Java 11 or 17 failed with `UnsupportedClassVersionError`. They now target Java 11, like Android.

## 1.0.0-beta12

- Fix: in right-to-left apps (Arabic, Hebrew), the Compose bubble was off screen on Android, iOS and desktop, since beta11. Beta11 placed it in absolute coordinates but still from the Box's start corner, which in a right-to-left layout is the top right, so the bubble sat a full width beyond the right edge. It is now anchored to the absolute top left as well, so it rests on the right edge and follows a drag in either layout direction. Left-to-right apps were not affected.

## 1.0.0-beta11

- Fix: on desktop, apps on a newer Compose than 1.7 (for example 1.11 or 1.12) crashed as soon as the bubble or the inspector composed, with `NoSuchMethodError: WindowInsets_notMobileKt.getSafeDrawing`. Kotlinspect is compiled against the Compose 1.7 floor, where `WindowInsets.safeDrawing` on desktop lived in a JVM class that newer Compose moved. The safe-area padding is now chosen per platform: Android and iOS still use `safeDrawing`, and desktop, which has no system insets inside its window, pads nothing. A scan of the desktop jar against Compose 1.12 finds no other missing Compose method.
- Fix: the bubble could start in the middle of the screen and only jump to the edge once touched. Its first position was taken in pixels from the first layout, which can be smaller than the final one (a desktop window is laid out while it is still being created). It is now kept as an edge and a height (right edge, 70% down by default), so it follows any size change: window resizes, rotation, split screen.
- Fix: in right-to-left apps (Arabic, Hebrew), the Compose bubble was mirrored: it started on the wrong edge and moved the opposite way from a drag. It is now placed in absolute coordinates.
- Compose Logs tab (Android, desktop, Compose iOS): the Level, Tags and Layers filters are now dropdowns, like the native iOS inspector, instead of rows of chips. Each pill reads "Tags ▾", or "Tags · 2 ▾" once something is picked, and opens a menu of the values present in the session with their counts, check marks and a Clear entry. The menu stays open while you pick several; a tap outside or back closes it.

## 1.0.0-beta10

- Fix: on iPhone, an app using Kotlinspect took no taps at all, from launch. The automatic iOS overlay is a window above the app that is meant to let touches through everywhere except the bubble; it relied on `hitTest` returning nothing, which did not pass taps on to the app. The window now claims only the bubble's own area (`pointInside`), so UIKit skips it for every other touch.
- With `bubble { automatic = false }`, iOS no longer creates the automatic overlay window at all; apps that place `KotlinspectOverlay` themselves get no window above them. Turning `automatic` back on with `configure` installs it.

## 1.0.0-beta09

- Fix: on Compose Multiplatform iOS apps using a newer Compose (for example 1.12), showing the bubble crashed with `IrLinkageError: Can not read value from backing field of property 'androidx_compose_runtime_ProvidedValue$stable'`. Code compiled against the Compose 1.7 floor read stability fields that newer Compose made private. The Compose UI no longer passes `ProvidedValue`, `InfiniteTransition` or `InfiniteRepeatableSpec` across library boundaries (theme reads the system theme directly; the spinner runs on frame callbacks), and a scan of the iOS klib confirms it reads no other library's stability fields.
- Includes the beta08 fix for the iOS crash on the first `KtLog` call.

## 1.0.0-beta08

- Fix: on iOS, the first `KtLog` call crashed the app (`EXC_BAD_ACCESS` in `NSLog`). Kotlog passed the text as a `%@` argument, which Kotlin/Native does not turn into an `NSString`. It now passes the text as the format with `%` escaped. If you set `KtLog.consoleEnabled = false` to work around this, you can remove it.

## 1.0.0-beta07

- Native iOS (UIKit) inspector gets the **Logs** tab: a Network/Logs switch at the top, message
  search, multi-select Level, Tags and Layers filter menus listing only values present, with
  counts, and a detail screen with the full message, stack trace and copy actions.
- Native iOS bubble shows the log count under the call count, like the Compose bubble
  (`bubble { showLogCount }` applies to both).
- Compose Logs tab: the time now always sits at the end of the row.
- The sample app logs every call with `KtLog` and has buttons for one entry per level and a burst.
- Docs: a full Kotlog section in the README (Kotlin, Swift, options) and Kotlog in the agent skill.

## 1.0.0-beta06

- New **Kotlog** artifact (`io.github.asterx5:kotlog`): a tiny logging API with no dependencies. `KtLog.d(TAG, "message", "datasource")`, also `v`, `i`, `w`, `e`, `wtf` and `log(LogLevel, ...)`; layers via `LogLayer.Datasource.value` (Repository, Usecase, ViewModel, UI) or any string. Entries print the platform way (Android Log, NSLog, console) and, with Kotlinspect in the app, are stored for the inspector with no setup. `kotlinspect` and `kotlinspect-core` include it.
- Inspector **Logs** tab (Compose UI: Android, desktop, Compose Multiplatform iOS): search by message, multi-select filters for tags, layers and levels, showing only values present in the session; tap an entry to expand it with its stack trace and copy it.
- Bubble shows a small log count under the call count (`bubble { showLogCount = false }` to hide). `Kotlinspect.logCount` flow.
- `logs { enabled; maxCount }` options; logs are capped at 5,000 by default and cleared with their session.
- Database version 2 with a migration that keeps existing calls and sessions.
- The native iOS UI got the Logs tab and bubble log count in 1.0.0-beta07.

## 1.0.0-beta05

- New `kotlinspect-core` artifact: capture, storage, sessions, the API and a native UIKit bubble, toast and inspector, with no Compose dependency. SwiftUI and UIKit apps can use Kotlinspect without Compose. `kotlinspect` now adds the Compose UI on top of it; existing users change nothing.
- Place the bubble yourself: `KotlinspectOverlay(sessionId)` in Compose, `KotlinspectUIKit.shared.makeOverlayView(sessionId:)` in UIKit, and the `KotlinspectSwiftUI` Swift package for SwiftUI. A placed overlay hides the automatic bubble while shown; with a session id it counts, toasts and opens only that session.
- `bubble { automatic = false }` to show only placed overlays.
- `Kotlinspect.openInspector(sessionId)` opens on a given session.
- Depends on the oldest compatible versions instead of the newest: Kotlin 2.1.20, Ktor 3.0, Compose 1.7, coroutines 1.9, serialization 1.6.3, Room 2.7, compileSdk 34. Navigation 3 and kotlinx-datetime are no longer dependencies.
- Fixed a crash on Ktor 3.0 for URLs with a "/" path, and an inspector failure can no longer fail the app's request.

## 1.0.0-beta04

- iOS: the inspector opens as a standard sheet (swipe down to close). Fixes the inspector appearing and then vanishing until the app was sent to the background.
- iOS: if the inspector cannot be shown, the bubble comes back instead of staying hidden.
- Both inspectors: status filters on one row, with a method filter row underneath that lists only the methods present in the session.

## 1.0.0-beta03

- New inspector design: custom theme instead of stock Material 3, call list with live stats, filter chips with counts, method badges and per-row timing bars.
- Detail screen with status header, highlighted URL and query table, send/wait/receive timing, header tables and JSON syntax highlighting with line numbers (including newline-delimited JSON).
- Much faster inspector: the list no longer loads request and response bodies, the bubble uses a single query, and bodies are formatted off the main thread and rendered lazily.
- iOS 14+: native UIKit inspector (navigation bar, search, status filter, sessions menu, copy menu). Older iOS versions use the Compose inspector.
- The library no longer depends on Material 3.

## 1.0.0-beta02

- iOS: the inspector opens in its own window, so tapping the bubble works reliably in SwiftUI apps and after closing the inspector.
- iOS: the bubble follows the finger, stays inside the safe area and snaps to the nearest edge.

## 1.0.0-beta01

- First release: Ktor plugin capturing calls on Android, iOS and desktop; sessions; retention; redaction; bubble, toast and inspector; public Flow API; off in release builds by default.
