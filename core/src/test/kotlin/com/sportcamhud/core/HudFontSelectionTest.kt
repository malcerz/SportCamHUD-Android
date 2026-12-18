package com.sportcamhud.core

import com.sportcamhud.core.layout.HudLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HudFontSelectionTest {
    @Test fun windowsFontInheritanceAndRoundTrip() {
        val layout = HudLayout.fromJson("""{"global":{"font":"Digital-7"},"indicators":{"a":{"font":""},"b":{"font":"IONA-U1"}}}""")
        assertEquals("Digital-7", layout.fontFor(layout.indicators.getValue("a")))
        assertEquals("IONA-U1", layout.fontFor(layout.indicators.getValue("b")))
        val roundtrip = HudLayout.fromJson(layout.toJson())
        assertEquals("Digital-7", roundtrip.font)
        assertEquals("IONA-U1", roundtrip.fontFor(roundtrip.indicators.getValue("b")))
    }
}
