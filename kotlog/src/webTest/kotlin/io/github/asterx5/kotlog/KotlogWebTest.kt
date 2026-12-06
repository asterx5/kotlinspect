package io.github.asterx5.kotlog

import kotlin.test.Test
import kotlin.test.assertTrue

/** On web Kotlog prints to the browser or Node console, as it prints to logcat or stdout elsewhere. */
class KotlogWebTest {
    @Test
    fun everyLevelPrintsWithoutThrowing() {
        Kotlog.v("Web", "verbose")
        Kotlog.d("Web", "debug", layer = "datasource")
        Kotlog.i("Web", "info")
        Kotlog.w("Web", "warn", throwable = IllegalStateException("w"))
        Kotlog.e("Web", "error", layer = LogLayer.Repository.value, throwable = RuntimeException("e"))
        Kotlog.wtf("Web", "wtf")
        Kotlog.log(LogLevel.Info, "Web", "log")
    }

    @Test
    fun clockIsTheWallClock() {
        // Any time after 2020-01-01: the web actual reads the real clock.
        assertTrue(currentTimeMillis() > 1_577_836_800_000L)
    }
}
