package com.sportcamhud.core

import com.sportcamhud.core.layout.IndicatorConfig
import com.sportcamhud.core.render.PresentationPrecision
import com.sportcamhud.core.render.SegmentBarRenderer
import com.sportcamhud.core.telemetry.BatteryPresentation
import com.sportcamhud.core.telemetry.Series
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class IndicatorPresentationTest {
    private fun config(vararg pairs: Pair<String,Any?>) = IndicatorConfig("custom", JsonObject(emptyMap())).withAll(mapOf(*pairs))

    @Test fun segmentAliasesAndFill() {
        val cfg=config("form" to "bar", "bar_style" to "segments", "segments" to 20, "segment_count" to 30)
        assertTrue(SegmentBarRenderer.isSegment(cfg))
        assertEquals(30,SegmentBarRenderer.count(cfg))
        assertEquals(1,SegmentBarRenderer.fillAt(0.01,20,false).first)
        assertEquals(0,SegmentBarRenderer.fillAt(0.0,20,false).first)
        assertEquals(20,SegmentBarRenderer.fillAt(1.0,20,false).first)
        val p=SegmentBarRenderer.fillAt(0.125,20,true)
        assertEquals(2,p.first); assertEquals(0.5f,p.second,0.0001f)
        assertFalse(SegmentBarRenderer.isSegment(cfg.with("form","text")))
    }
    @Test fun precisionContract() {
        val chart=config("form" to "chart","decimal_places" to 2,"decimals" to 1)
        assertEquals(2,PresentationPrecision.resolve(chart,"speed"))
        assertEquals(1,PresentationPrecision.resolve(chart.with("form","gauge"),"speed"))
        assertEquals(0,PresentationPrecision.resolve(chart,"fit_dev_curvpower"))
        assertEquals(0,PresentationPrecision.resolve(chart,"heart_rate"))
        assertEquals(2,PresentationPrecision.resolve(config("form" to "segment_bar"),"garmin_battery_percent"))
    }
    @Test fun batteryTrendAndSparseFallback() {
        val plan=BatteryPresentation.build(Series.of(listOf(0L to 95.0,100000L to 94.0,120000L to 96.0,200000L to 93.0)))!!
        assertNull(plan.valueAt(-1))
        assertEquals(94.5,plan.valueAt(50000)!!,0.000001)
        assertEquals(93.5,plan.valueAt(150000)!!,0.000001)
        val single=BatteryPresentation.build(Series.of(listOf(100L to 87.0)))!!
        assertEquals(87.0,single.valueAt(100000)!!,0.000001)
    }
}
