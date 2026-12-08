package com.sportcamhud.core

import com.sportcamhud.core.layout.HudLayout
import com.sportcamhud.core.render.IndicatorPlacement
import com.sportcamhud.core.telemetry.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.File

class ClipTelemetryTest {
    @Test
    fun `clip excludes activity samples and keeps original camera time`() {
        val utc = 1_700_000_000_000L
        val times = LongArray(601) { utc + it * 1000L }
        val ds = TelemetryDataset(
            mapOf(
                Fields.DISTANCE to Series(times, DoubleArray(601) { it * 5.0 }),
                Fields.CADENCE to Series(times, DoubleArray(601) { if (it in 100..200) 70.0 else 200.0 }),
            ),
            times.mapIndexed { i, t -> GpsPoint(t, 54.0 + i * 0.00001, 18.0) },
            ActiveTimeMapper.build(emptyList(), times),
            null,
        )
        val camera = CameraTelemetry(null, 600_000L, emptyList(),
            Series.of(listOf(100_000L to 100.0, 150_000L to 250.0, 200_000L to 400.0)),
            null, null, null, null)
        val full = TelemetryTimeline(ds, utc, 600_000L, camera = camera)
        val scoped = full.forClip(100_000L, 200_000L)
        val start = scoped.frameAt(100_000L)
        val mid = scoped.frameAt(150_000L)
        val end = scoped.frameAt(200_000L)
        assertEquals(utc + 100_000L, mid.clipStart)
        assertEquals(utc + 200_000L, mid.clipEnd)
        assertEquals(utc, mid.videoStart)
        assertEquals(150_000L, mid.videoPositionMs)
        assertEquals(500.0, start.values[Fields.DISTANCE]!!, 0.001)
        assertEquals(1000.0, end.values[Fields.DISTANCE]!!, 0.001)
        assertEquals(250.0, mid.values[CameraTelemetry.ISO]!!, 0.001)
        assertEquals(150.0, mid.elapsedSeconds, 0.001)
        assertEquals(18.0, mid.avgSpeedKmh, 0.001)
        val clipped = mid.dataset!!
        assertEquals(101, clipped.track.size)
        assertEquals(3000.0, mid.activityDataset!![Fields.DISTANCE]!!.maxValue(), 0.001)
        assertEquals(70.0, clipped[Fields.CADENCE]!!.maxValue(), 0.001)
        assertEquals(601, ds.track.size)
        assertEquals(3000.0, ds[Fields.DISTANCE]!!.maxValue(), 0.001)
    }

    @Test
    fun `clip boundaries interpolate and unrelated range stays empty`() {
        val ds = TelemetryDataset(
            mapOf(Fields.DISTANCE to Series.of(listOf(0L to 10.0, 1000L to 20.0, 2000L to 30.0))),
            listOf(GpsPoint(0L, 54.0, 18.0), GpsPoint(2000L, 54.002, 18.0)),
            null, null,
        )
        val clipped = ds.forClip(500L, 1500L)
        assertEquals(25.0, clipped[Fields.DISTANCE]!!.maxValue(), 0.001)
        assertEquals(500L, clipped.track.first().time)
        assertEquals(1500L, clipped.track.last().time)
        assertEquals(54.0005, clipped.track.first().lat, 0.000001)
        val outside = ds.forClip(10000L, 20000L)
        assertNull(outside[Fields.DISTANCE])
        assertTrue(outside.track.isEmpty())
    }

    @Test
    fun `vertical ruler length is identical to Windows size convention`() {
        val layout = HudLayout.fromJson(File("../app/src/main/assets/def_layout.json").readText())
        val cfg = layout.indicators.getValue("alt_text")
        assertEquals(288f, IndicatorPlacement.verticalRulerLength(cfg, 1920, 1080), 0.01f)
        assertEquals(576f, IndicatorPlacement.verticalRulerLength(cfg, 3840, 2160), 0.01f)
        assertEquals(200f, IndicatorPlacement.verticalRulerLength(cfg.with("size", 5), 1920, 1080), 0.01f)
        assertEquals(100f, IndicatorPlacement.verticalRulerLength(cfg.with("size", 0.5), 1920, 1080), 0.01f)
    }
}
