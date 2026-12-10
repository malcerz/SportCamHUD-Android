package com.sportcamhud.core

import com.sportcamhud.core.render.MapRenderer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MapProviderTest {
    @Test fun providersAndCredits() {
        assertNull(MapRenderer.keyProvider("osm"))
        assertEquals("carto", MapRenderer.keyProvider("carto_light_all"))
        assertEquals("esri", MapRenderer.keyProvider("arcgis_satellite"))
        assertEquals("https://ibasemaps-api.arcgis.com/arcgis/rest/services/World_Imagery/MapServer/tile/13/4/2", MapRenderer.tileUrl("satellite",13,2,4))
        assertTrue(MapRenderer.tileUrl("light_all",13,2,4).contains("cartocdn.com"))
        assertEquals(2, MapRenderer.attributionLines("satellite").size)
        assertTrue(MapRenderer.attributionLines("satellite").joinToString(" ").contains("Earthstar Geographics"))
        assertTrue(MapRenderer.attributionLines("light_all").contains("© CARTO"))
    }
}
