# Compatibility apps

Small standalone Gradle builds that use Kotlinspect the way apps do: from Maven (Local), with
Kotlinspect in `commonMain`, on the **oldest Kotlin each platform supports**. They are not part of
the library build and are never published. CI runs both (`compat` job in
`.github/workflows/ios.yml`).

| App | Kotlin | Platforms | Checks |
|---|---|---|---|
| `kotlin-2.2` | 2.2.0 | Android, desktop, iOS, JS, Wasm | `core`: Ktor call through the plugin, Kotlog and the observation API at run time (recorded on desktop and iOS, a no-op on JS and Wasm). `ui`: the Compose overlay in common code, built for every platform; browser apps for JS and Wasm |
| `kotlin-2.1` | 2.1.20 | Android, desktop | The same run-time check on desktop, the Compose overlay in common code, Android build |

Everything else is at Kotlinspect's own minimum versions (Compose 1.7, Ktor 3.0, coroutines 1.9).

Run them after publishing the library:

```bash
./gradlew :kotlog:publishToMavenLocal :kotlinspect-core:publishToMavenLocal :kotlinspect:publishToMavenLocal
cd compat/kotlin-2.2 && ./gradlew :core:allTests :core:assembleDebug :ui:assembleDebug :ui:wasmJsBrowserDistribution
cd ../kotlin-2.1 && ./gradlew :app:jvmTest :app:assembleDebug
```

Both need an Android SDK (`local.properties` or `ANDROID_HOME`). iOS tasks run on macOS only.
