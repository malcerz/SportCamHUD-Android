package com.sportcamhud.core.render

import com.sportcamhud.core.layout.IndicatorConfig
import com.sportcamhud.core.telemetry.Fields
import com.sportcamhud.core.telemetry.FrameData
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/** Moving map with the GPS track (`indicators/moving_map.py`), Web-Mercator tiles. */
object MapRenderer {
    const val TILE = 256

    private const val CARTO = "https://a.basemaps.cartocdn.com/"
    private const val ESRI = "https://ibasemaps-api.arcgis.com/arcgis/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    val STYLES = linkedMapOf(
        "osm" to "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
        "light_all" to CARTO + "light_all/{z}/{x}/{y}.png",
        "light_nolabels" to CARTO + "light_nolabels/{z}/{x}/{y}.png",
        "dark_all" to CARTO + "dark_all/{z}/{x}/{y}.png",
        "dark_nolabels" to CARTO + "dark_nolabels/{z}/{x}/{y}.png",
        "voyager_all" to CARTO + "voyager_all/{z}/{x}/{y}.png",
        "voyager_nolabels" to CARTO + "voyager_nolabels/{z}/{x}/{y}.png",
        "satellite" to ESRI,
    )
    val STYLE_NAMES = linkedMapOf(
        "osm" to "OpenStreetMap (bez klucza)",
        "light_all" to "CARTO Positron",
        "light_nolabels" to "CARTO jasna bez etykiet",
        "dark_all" to "CARTO Dark Matter",
        "dark_nolabels" to "CARTO ciemna bez etykiet",
        "voyager_all" to "CARTO Voyager",
        "voyager_nolabels" to "CARTO Voyager bez etykiet",
        "satellite" to "Esri World Imagery",
    )
    fun canonicalStyle(style: String): String {
        val raw = style.lowercase()
        val key = when (raw) {
            "esri_satellite", "arcgis_satellite" -> "satellite"
            else -> raw.removePrefix("carto_")
        }
        return if (key in STYLES) key else "osm"
    }
    fun maxZoom(style: String): Int = 19
    fun keyProvider(style: String): String? = when (canonicalStyle(style)) {
        "osm" -> null
        "satellite" -> "esri"
        else -> "carto"
    }
    fun attributionLines(style: String): List<String> = when (canonicalStyle(style)) {
        "satellite" -> listOf("Powered by Esri. Source: Esri, Vantor,", "Earthstar Geographics, and the GIS User Community")
        "osm" -> listOf("© OpenStreetMap contributors")
        else -> listOf("© OpenStreetMap contributors", "© CARTO")
    }
    /** Credential-free template; the Android transport adds the provider's key. */
    fun tileUrl(style: String, z: Int, x: Int, y: Int): String =
        STYLES.getValue(canonicalStyle(style)).replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")

    fun worldX(lon: Double, z: Int): Double = (lon + 180.0) / 360.0 * TILE * 2.0.pow(z)
    fun worldY(lat: Double, z: Int): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * TILE * 2.0.pow(z)
    }

    /** All tiles touched by the track at [z] within the map radius, for export prefetching. */
    fun tilesForTrack(points: List<Pair<Double, Double>>, z: Int, radiusPx: Double): Set<Triple<Int, Int, Int>> {
        val out = HashSet<Triple<Int, Int, Int>>()
        val n = 1 shl z
        for ((lat, lon) in points) {
            val wx = worldX(lon, z)
            val wy = worldY(lat, z)
            val x0 = floor((wx - radiusPx) / TILE).toInt()
            val x1 = floor((wx + radiusPx) / TILE).toInt()
            val y0 = floor((wy - radiusPx) / TILE).toInt()
            val y1 = floor((wy + radiusPx) / TILE).toInt()
            for (tx in x0..x1) for (ty in y0..y1) if (ty in 0 until n) out += Triple(z, ((tx % n) + n) % n, ty)
        }
        return out
    }

    fun draw(ctx: RenderContext, cfg: IndicatorConfig, frame: FrameData?) {
        val ds = frame?.dataset ?: return
        if (ds.track.size < 2) return
        val c = ctx.canvas
        // Windows map_anchor=topleft positions the MAP'S TOP-LEFT, not its centre.
        // Resolve legacy map geometries in the same way as the Windows compositor.
        val rect = IndicatorPlacement.mapBounds(cfg, ctx.width, ctx.height)
        val size = rect.width
        val half = size / 2
        val cx = rect.centerX
        val cy = rect.centerY
        val z = cfg.int("zoom", 16).coerceIn(1, maxZoom(cfg.string("map_style", "light_all")))
        val ts = max(0.5f, ctx.scale1080)
        val style = canonicalStyle(cfg.string("map_style", "light_all"))
        val circle = cfg.string("map_shape", "square") == "circle"
        val trackUp = cfg.string("map_orientation", "north_up") == "track_up"

        val pos = ds.positionAt(frame.time) ?: ds.track[ds.trackIndexAt(frame.time).coerceAtLeast(0)].let { it.lat to it.lon }
        val wx = worldX(pos.second, z)
        val wy = worldY(pos.first, z)
        val heading = if (trackUp) ds.valueAt(Fields.HEADING, frame.time) ?: 0.0 else 0.0

        c.save()
        if (cfg.rotation % 360 != 0) c.rotate(-cfg.rotation.toFloat(), cx, cy)
        c.save()
        if (circle) c.clipCircle(cx, cy, half) else c.clipRect(cx - half, cy - half, cx + half, cy + half)
        c.fillRect(cx - half, cy - half, cx + half, cy + half, Colors.argb(220, 32, 32, 32))
        if (trackUp) c.rotate(-heading.toFloat(), cx, cy)

        // Tiles.
        var drewTile = false
        val reach = half * 1.45 / ts
        val n = 1 shl z
        val tiles = ctx.tiles
        if (tiles != null) {
            for (tx in floor((wx - reach) / TILE).toInt()..floor((wx + reach) / TILE).toInt()) {
                for (ty in floor((wy - reach) / TILE).toInt()..floor((wy + reach) / TILE).toInt()) {
                    if (ty !in 0 until n) continue
                    val img = tiles.tile(style, z, ((tx % n) + n) % n, ty) ?: continue
                    val l = cx + ((tx * TILE - wx) * ts).toFloat()
                    val t = cy + ((ty * TILE - wy) * ts).toFloat()
                    c.image(img, l, t, l + TILE * ts + 0.5f, t + TILE * ts + 0.5f)
                    drewTile = true
                }
            }
        }

        // Track: full route dimmed, travelled part highlighted.
        val pts = ds.track
        val xs = FloatArray(pts.size)
        val ys = FloatArray(pts.size)
        for (i in pts.indices) {
            xs[i] = cx + ((worldX(pts[i].lon, z) - wx) * ts).toFloat()
            ys[i] = cy + ((worldY(pts[i].lat, z) - wy) * ts).toFloat()
        }
        val lw = max(2f, cfg.float("track_width", 3f) * ts)
        val routeColor = Colors.parse(cfg.string("track_color", "#FF5A1E")) ?: Colors.argb(255, 255, 90, 30)
        c.polyline(xs, ys, xs.size, Colors.argb(160, 0, 0, 0), lw + 2 * ts)
        c.polyline(xs, ys, xs.size, Colors.withAlpha(routeColor, 140), lw)
        val done = (ds.trackIndexAt(frame.time) + 1).coerceIn(0, xs.size)
        if (done >= 2) c.polyline(xs, ys, done, routeColor, lw)
        c.restore()

        // Frame and position marker (always in the centre).
        if (circle) c.strokeCircle(cx, cy, half, Colors.argb(200, 255, 255, 255), max(1f, 2 * ts))
        else c.strokeRect(cx - half, cy - half, cx + half, cy + half, Colors.argb(200, 255, 255, 255), max(1f, 2 * ts))
        val mr = max(3f, cfg.float("marker_size", 7f) * ts)
        c.fillCircle(cx, cy, mr + 2 * ts, Colors.argb(255, 30, 30, 30))
        c.fillCircle(cx, cy, mr, Colors.parse(cfg.string("marker_color", "#FFFFFF")) ?: Colors.WHITE)
        // Draw the same mandatory attribution in preview and export. Do not let
        // an old Windows show_attribution=false preset hide the credits.
        if (drewTile) {
            val lines = attributionLines(style)
            val pad = max(1f, size * 0.009f)
            val available = size * if (circle) 0.72f else 0.97f
            val baseFs = max(6f, size * 0.037f)
            val widest = lines.maxOf { c.textWidth(it, baseFs) }.coerceAtLeast(1f)
            val fs = baseFs * minOf(1f, (available - 2 * pad).coerceAtLeast(1f) / widest)
            val lineHeight = fs * 1.28f
            val w = lines.maxOf { c.textWidth(it, fs) } + 2 * pad
            val h = lines.size * lineHeight + 2 * pad
            val l = if (circle) cx - w / 2 else rect.left + pad
            val bottom = if (circle) cy + half * 0.62f else rect.bottom - pad
            val top = bottom - h
            c.fillRect(l, top, l + w, bottom, Colors.argb(200, 0, 0, 0), pad)
            lines.forEachIndexed { index, credit ->
                c.text(credit, l + pad, top + pad + index * lineHeight,
                    TextStyle(fs, Colors.WHITE), HAlign.LEFT, VAlign.TOP)
            }
        } else {
            val message = tiles?.message(style)
            if (!message.isNullOrBlank()) {
                val fs = minOf(max(8f,size * 0.05f), size * 0.85f / c.textWidth(message,1f).coerceAtLeast(1f))
                c.fillRect(rect.left, cy + half * 0.36f, rect.right, cy + half * 0.36f + fs * 2, Colors.argb(220,0,0,0))
                c.text(message, cx, cy + half * 0.36f + fs, TextStyle(fs, Colors.WHITE), HAlign.CENTER, VAlign.MIDDLE)
            }
        }
        c.restore()
    }
}
