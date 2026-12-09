package com.sportcamhud.core

import com.sportcamhud.core.export.ExportNaming
import java.time.Instant
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ExportNamingTest {
    @Test fun windowsFilenameAndRollover() {
        val zone = ZoneId.of("Europe/Warsaw")
        fun name(iso: String) = ExportNaming.recordingFilename(Instant.parse(iso).toEpochMilli(), zone)
        assertEquals("20261207-1535.mp4", name("2026-12-07T14:36:07Z"))
        assertEquals("20261208-0000.mp4", name("2026-12-07T22:58:00Z"))
        assertEquals("20260707-1535.mp4", name("2026-07-07T13:36:07Z"))
    }
    @Test fun collisionsAndBitrateSteps() {
        val used = setOf("20261207-1535.mp4", "20261207-1535-01.mp4")
        assertEquals("20261207-1535-02.mp4", ExportNaming.uniqueFilename("20261207-1535.mp4") { it in used })
        assertEquals(5, ExportNaming.normalizeMbps(0))
        assertEquals(35, ExportNaming.normalizeMbps(34))
        assertEquals(120, ExportNaming.normalizeMbps(200))
    }
}
