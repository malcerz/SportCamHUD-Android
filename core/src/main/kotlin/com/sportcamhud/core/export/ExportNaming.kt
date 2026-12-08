package com.sportcamhud.core.export

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

object ExportNaming {
    fun normalizeMbps(value: Int): Int = (value.coerceIn(5, 120) / 5.0).roundToInt() * 5

    /** Windows generate_auto_export_filename: local recording start rounded to 5 min. */
    fun recordingFilename(startMs: Long, zone: ZoneId): String {
        val local = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDateTime()
        val seconds = local.minute * 60 + local.second + local.nano / 1e9
        val rounded = Math.rint(seconds / 300.0).toLong() * 300L
        val time = local.withMinute(0).withSecond(0).withNano(0).plusSeconds(rounded)
        return time.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.US)) + ".mp4"
    }

    fun uniqueFilename(baseName: String, exists: (String) -> Boolean): String {
        if (!exists(baseName)) return baseName
        val stem = baseName.removeSuffix(".mp4")
        var index = 1
        while (true) {
            val candidate = "%s-%02d.mp4".format(Locale.US, stem, index++)
            if (!exists(candidate)) return candidate
        }
    }
}
