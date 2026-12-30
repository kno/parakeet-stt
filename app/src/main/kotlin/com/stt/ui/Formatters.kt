package com.stt.ui

import com.stt.data.download.ParakeetModelCatalog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Display formatting helpers for the spike UI (task T5). Pure functions over
 * the app's display conventions; durations/percentages shown to the user
 * come from here so the artboard-style formatting stays in one place.
 */
object Formatters {
    private const val MILLIS_PER_SECOND = 1_000L
    private const val BYTES_PER_MEBIBYTE = 1_048_576L

    /** `mm:ss` (or `h:mm:ss` beyond an hour) — the recording timer. */
    fun formatTimer(millis: Long): String {
        val totalSeconds = millis / MILLIS_PER_SECOND
        val hours = totalSeconds / 3_600
        val minutes = (totalSeconds % 3_600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, seconds)
        } else {
            "%02d:%02d".format(minutes, seconds)
        }
    }

    /** `m:ss` — compact duration for history tags (`4:31`). */
    fun formatDurationCompact(millis: Long): String {
        val totalSeconds = millis / MILLIS_PER_SECOND
        return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
    }

    /** `3.1 s` — wall-clock durations shown in the metrics card. */
    fun formatSeconds(millis: Long): String = "%.1f s".format(millis / MILLIS_PER_SECOND.toFloat())

    /** MiB string for a byte count (`641 MB`), matching the artboard's MB convention. */
    fun formatMebibytes(bytes: Long): String = (bytes / BYTES_PER_MEBIBYTE).toString()

    /** `45 s` / `1 m 20 s` — download ETA. */
    fun formatEta(seconds: Long): String =
        if (seconds < 60) {
            "%d s".format(seconds)
        } else {
            "%d m %02d s".format(seconds / 60, seconds % 60)
        }

    /** `0.07` — real-time factor with two decimals. */
    fun formatRealTimeFactor(realTimeFactor: Double): String = "%.2f".format(realTimeFactor)

    /**
     * Signed MB string for the RSS delta (`+12.3 MB` / `-0.4 MB`), from a
     * KB delta.
     */
    fun formatMemoryDeltaKb(deltaKb: Long): String {
        val megabytes = deltaKb / 1_024f
        val sign = if (megabytes >= 0) "+" else ""
        return "%s%.1f".format(sign, megabytes)
    }

    /**
     * `Today 09:12` / `Yesterday` / `Mon 22` — the artboard's recency
     * convention for history rows.
     */
    fun formatRecency(
        millis: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
        val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
        val calendarNow = java.util.Calendar.getInstance()
        calendarNow.timeInMillis = nowMillis
        val calendarItem = java.util.Calendar.getInstance()
        calendarItem.timeInMillis = millis
        val sameDay =
            calendarNow.get(java.util.Calendar.YEAR) == calendarItem.get(java.util.Calendar.YEAR) &&
                calendarNow.get(java.util.Calendar.DAY_OF_YEAR) == calendarItem.get(java.util.Calendar.DAY_OF_YEAR)
        calendarNow.add(java.util.Calendar.DAY_OF_YEAR, -1)
        val isYesterday =
            calendarNow.get(java.util.Calendar.YEAR) == calendarItem.get(java.util.Calendar.YEAR) &&
                calendarNow.get(java.util.Calendar.DAY_OF_YEAR) == calendarItem.get(java.util.Calendar.DAY_OF_YEAR)
        return when {
            sameDay -> "Today ${formatter.format(Date(millis))}"
            isYesterday -> "Yesterday"
            else -> SimpleDateFormat("EEE d", Locale.getDefault()).format(Date(millis))
        }
    }

    /** Short display form of the pinned model revision (`b8f49bcc…`). */
    fun formatModelVersion(): String {
        val revision = ParakeetModelCatalog.REVISION
        return if (revision.length > SHORT_REVISION_LENGTH) revision.take(SHORT_REVISION_LENGTH) + "…" else revision
    }

    /** Total pinned model size in bytes (all catalog files). */
    fun modelTotalBytes(): Long =
        ParakeetModelCatalog.ASSET.files.sumOf { entry ->
            ParakeetModelCatalog.pinnedSizeBytes(entry.name) ?: 0L
        }

    private const val SHORT_REVISION_LENGTH = 8
}
