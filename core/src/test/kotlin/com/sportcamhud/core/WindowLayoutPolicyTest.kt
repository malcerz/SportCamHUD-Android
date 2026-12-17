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
