package com.sportcamhud.core

import com.sportcamhud.core.layout.WindowLayoutPolicy
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WindowLayoutPolicyTest {
    @Test fun readyForDesktopAndResizableWindows() {
        for ((w,h) in listOf(1600f to 800f, 1200f to 650f, 800f to 500f, 900f to 1100f)) {
            val mode = WindowLayoutPolicy.resolve(w,h)
            assertTrue(mode.sideBySide)
            assertFalse(mode.hideNavigation)
            val preview = WindowLayoutPolicy.previewWidth(w,h,16f/9f)
            assertTrue(w - preview - 1 >= 230f)
        }
    }

    @Test fun desktopSplitterClampsAndResizesBothPanes() {
        val w = 1200f
        val initial = WindowLayoutPolicy.DEFAULT_PANEL_FRACTION
        val before = WindowLayoutPolicy.desktopPanelWidth(w, initial)
        assertTrue(before >= 320f)
        val wider = WindowLayoutPolicy.resizePanel(w, initial, -100f)
        assertEquals(before + 100f, WindowLayoutPolicy.desktopPanelWidth(w, wider), 0.01f)
        val narrow = WindowLayoutPolicy.resizePanel(w, wider, 10000f)
        assertEquals(320f, WindowLayoutPolicy.desktopPanelWidth(w, narrow), 0.01f)
        val wide = WindowLayoutPolicy.resizePanel(w, narrow, -10000f)
        assertTrue(WindowLayoutPolicy.desktopPanelWidth(w, wide) <= (w - WindowLayoutPolicy.SPLITTER_WIDTH) * 0.65f + 0.01f)
        for (width in listOf(600f, 800f, 1600f)) {
            val available = width - WindowLayoutPolicy.SPLITTER_WIDTH
            val panel = WindowLayoutPolicy.desktopPanelWidth(width, initial)
            assertTrue(panel >= minOf(320f, available * 0.40f))
            assertTrue(available - panel >= available * 0.35f - 0.01f)
        }
    }

    @Test fun phoneLandscapeKeepsGestureAndPortraitKeepsControls() {
        val landscape = WindowLayoutPolicy.resolve(800f,360f)
        assertTrue(landscape.sideBySide)
        assertTrue(landscape.hideNavigation)
        assertFalse(WindowLayoutPolicy.resolve(800f,360f,preferVisibleNavigation = true).hideNavigation)
        val portrait = WindowLayoutPolicy.resolve(390f,800f)
        assertFalse(portrait.sideBySide)
        assertFalse(portrait.hideNavigation)
        for (height in listOf(180f, 300f, 700f, 1000f)) {
            assertTrue(WindowLayoutPolicy.stackedPreviewHeight(height) <= height * 0.40f)
        }
    }
}
