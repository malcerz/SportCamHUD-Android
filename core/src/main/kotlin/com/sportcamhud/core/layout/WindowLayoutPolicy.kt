package com.sportcamhud.core.layout

import kotlin.math.min
import kotlin.math.max

/** Responsive policy in dp, based on the actual available window, not device orientation. */
object WindowLayoutPolicy {
    data class Mode(val sideBySide: Boolean, val hideNavigation: Boolean)

    fun resolve(width: Float, height: Float, preferVisibleNavigation: Boolean = false): Mode {
        val sideBySide = width >= 600f && (width >= height * 1.15f || width >= 840f)
        // Tall/wide desktop and tablet windows retain visible mouse-clickable tabs.
        return Mode(sideBySide, !preferVisibleNavigation && sideBySide && height < 480f && width < 1000f)
    }

    fun previewWidth(width: Float, height: Float, aspect: Float): Float {
        val panelMin = min(320f, max(230f, width * 0.30f))
        val maxPreview = (width - panelMin - 1f).coerceAtLeast(1f)
        return min(maxPreview, max(width * 0.40f, (height - 72f).coerceAtLeast(1f) * aspect.coerceIn(0.25f, 4f)))
    }

    /** Bounded preview leaves at least 60% of the content height for controls. */
    fun stackedPreviewHeight(contentHeight: Float): Float =
        (contentHeight * 0.40f).coerceIn(0f, 320f)
}
