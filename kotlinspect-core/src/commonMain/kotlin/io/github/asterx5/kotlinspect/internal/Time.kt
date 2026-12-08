package io.github.asterx5.kotlinspect.internal

/** Wall-clock fields in the device time zone. */
internal class LocalTime(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
    val millisecond: Int,
)

/** Uses the platform's calendar, so Kotlinspect needs no date-time library. */
internal expect fun localTime(epochMillis: Long): LocalTime

private fun Int.pad(n: Int = 2) = toString().padStart(n, '0')

/** "2026-10-06 19:20:05" in the device time zone. */
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public fun formatTimestamp(millis: Long): String {
    val t = localTime(millis)
    return "${t.year}-${t.month.pad()}-${t.day.pad()} ${t.hour.pad()}:${t.minute.pad()}:${t.second.pad()}"
}

/** "19:20:05.123" in the device time zone. */
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public fun formatTime(millis: Long): String {
    val t = localTime(millis)
    return "${t.hour.pad()}:${t.minute.pad()}:${t.second.pad()}.${t.millisecond.pad(3)}"
}

@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public fun formatDuration(ms: Long?): String = when {
    ms == null -> "…"
    ms < 1_000 -> "${ms}ms"
    else -> "${ms / 1000}.${((ms % 1000) / 100)}s"
}

/** A connection's age: "850ms", "42.1s", "3m 05s", "2h 07m". */
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public fun formatElapsed(ms: Long?): String = when {
    ms == null -> "…"
    ms < 60_000 -> formatDuration(ms)
    ms < 3_600_000 -> "${ms / 60_000}m ${(ms / 1_000 % 60).pad()}s"
    else -> "${ms / 3_600_000}h ${(ms / 60_000 % 60).pad()}m"
}

private fun Long.pad(): String = toString().padStart(2, '0')

@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public fun formatBytes(bytes: Long?): String = when {
    bytes == null -> "?"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024}.${(bytes % 1024) * 10 / 1024} KB"
    else -> "${bytes / (1024 * 1024)}.${(bytes % (1024 * 1024)) * 10 / (1024 * 1024)} MB"
}
