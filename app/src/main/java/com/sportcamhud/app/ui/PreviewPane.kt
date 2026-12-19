package com.sportcamhud.app.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import android.view.LayoutInflater
import com.sportcamhud.app.R
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sportcamhud.app.HudViewModel
import com.sportcamhud.app.render.AndroidHudCanvas
import com.sportcamhud.core.render.IndicatorPlacement

/**
 * Video with the live HUD on top. The HUD is drawn at the video's own resolution and
 * scaled into the view, so the preview matches the exported film exactly.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@OptIn(UnstableApi::class)
@Composable
fun PreviewPane(
    vm: HudViewModel,
    editMode: Boolean = false,
    fullscreen: Boolean = false,
    splitPane: Boolean = false,
    onFullScreenEdit: (() -> Unit)? = null,
) {
    val v = vm.video
    if (v == null) {
        Box(
            (if (splitPane || fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().heightIn(max = 160.dp).aspectRatio(16f / 9f)).background(Color.Black),
            contentAlignment = Alignment.Center,
        ) { Text("Wybierz film w zakładce Projekt", color = Color.LightGray) }
        return
    }
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var projectPosition by remember { mutableLongStateOf(0L) }
    val tilesVersion by vm.tiles.version.collectAsState()

    LaunchedEffect(vm.player) {
        while (true) {
            withFrameMillis { }
            position = vm.player.currentPosition
            projectPosition = vm.projectPositionMs
            playing = vm.player.isPlaying
        }
    }
    val frame = remember(position, vm.timeline, vm.clipStartMs, vm.clipEndMs) { vm.frameAt(position) }
    val vw = v.displayWidth
    val vh = v.displayHeight
    val holder = remember(vw, vh, vm.assetRevision) { arrayOfNulls<AndroidHudCanvas>(1) }

    var zoom by remember(v.uri, editMode, fullscreen) { mutableStateOf(1f) }
    var pan by remember(v.uri, editMode, fullscreen) { mutableStateOf(Offset.Zero) }
    // Gesture coordinates stay in the unscaled viewport. Inverse-transform touches
    // before hit testing; both the actual video and HUD share the same visual transform.
    val editGestures = if (editMode) Modifier.pointerInput(v.uri, vw, vh, fullscreen) {
        fun clampPan(value: Offset, z: Float) = Offset(
            value.x.coerceIn(size.width * (1f - z), 0f),
            value.y.coerceIn(size.height * (1f - z), 0f),
        )
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val pos = (down.position - pan) / zoom
            val hit = IndicatorPlacement.hitTest(vm.layout, vw, vh,
                pos.x * vw / size.width, pos.y * vh / size.height,
                24f * vw / size.width / zoom)
            var pinching = false
            var moved = false
            var changedWidget = false
            var accumulated = Offset.Zero
            down.consume()
            do {
                val event = awaitPointerEvent()
                val active = event.changes.count { it.pressed }
                if (active >= 2) {
                    pinching = true
                    val old = zoom
                    val next = (old * event.calculateZoom()).coerceIn(1f, 4f)
                    val center = event.calculateCentroid(useCurrent = false)
                    if (center.x.isFinite() && center.y.isFinite()) {
                        pan = clampPan(center + event.calculatePan() - (center - pan) * (next / old), next)
                        zoom = next
                    }
                    event.changes.forEach { it.consume() }
                } else if (!pinching && active == 1) {
                    val change = event.changes.first { it.pressed }
                    val delta = change.positionChange()
                    accumulated += delta
                    val motion = if (!moved && accumulated.getDistance() >= viewConfiguration.touchSlop) {
                        moved = true
                        accumulated
                    } else if (moved) delta else Offset.Zero
                    if (moved) {
                        val cfg = hit?.let { vm.layout.indicators[it] }
                        if (cfg != null) {
                            vm.selectedKey = hit
                            vm.player.pause()
                            val (x, y) = IndicatorPlacement.clampPosition(cfg, vw, vh,
                                cfg.x + motion.x / zoom / size.width * 100.0,
                                cfg.y + motion.y / zoom / size.height * 100.0)
                            vm.updateIndicator(cfg.withAll(mapOf("x" to x, "y" to y)), persist = false)
                            changedWidget = true
                        } else if (zoom > 1f) {
                            pan = clampPan(pan + motion, zoom)
                        }
                    }
                    change.consume()
                }
            } while (event.changes.any { it.pressed })
            if (!pinching && !moved) vm.selectedKey = hit
            if (changedWidget) vm.persistNow()
        }
    } else Modifier

    Column(if (fullscreen || splitPane) Modifier.fillMaxSize() else Modifier) {
        Box(
            (if (fullscreen) Modifier.fillMaxSize() else if (splitPane) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth())
                .background(Color.Black),
            contentAlignment = if (splitPane) Alignment.TopStart else Alignment.Center,
        ) {
        // Landscape fullscreen must fit video height; ordinary inline preview
        // uses width as before. Gesture positions remain video-relative.
        val videoModifier = if (fullscreen || splitPane)
            Modifier.aspectRatio(vw.toFloat() / vh, matchHeightConstraintsFirst = true)
        else Modifier.heightIn(max = 420.dp).aspectRatio(vw.toFloat() / vh)
        Box(videoModifier.clipToBounds().then(editGestures)) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = pan.x
                translationY = pan.y
                transformOrigin = TransformOrigin(0f, 0f)
            }) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.hud_preview_player, null) as PlayerView).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        player = vm.player
                    }
                },
            )
            val selected = vm.selectedKey
            Canvas(Modifier.fillMaxSize()) {
                if (tilesVersion < 0) return@Canvas // reading it redraws when map tiles arrive
                val layout = vm.layout
                drawIntoCanvas { c ->
                    val nc = c.nativeCanvas
                    nc.save()
                    nc.scale(size.width / vw, size.height / vh)
                    val hud = holder[0]?.also { it.reset(nc) } ?: AndroidHudCanvas(nc, vw, vh, vm.hudAssets).also { holder[0] = it }
                    vm.previewCompositor.render(hud, vw, vh, layout, frame, vm.tiles)
                    nc.restore()
                }
                // Draw selection bounds and a handle at the true Windows widget
                // anchor. For topleft maps, x/y are NOT their centre.
                if (editMode) selected?.let { layout.indicators[it] }?.let { cfg ->
                    val rect = IndicatorPlacement.touchBounds(cfg, vw, vh)
                    val sx = size.width / vw
                    val sy = size.height / vh
                    val l = rect.left * sx
                    val t = rect.top * sy
                    val r = rect.right * sx
                    val b = rect.bottom * sy
                    drawRect(
                        Color(0xFF159FA5), topLeft = Offset(l, t),
                        size = Size((r - l).coerceAtLeast(1f), (b - t).coerceAtLeast(1f)),
                        style = Stroke(width = 2f),
                    )
                    val p = Offset(rect.centerX * sx, rect.centerY * sy)
                    drawCircle(Color(0xFF159FA5), radius = 13f, center = p, style = Stroke(width = 3f))
                    drawCircle(Color(0xFF159FA5), radius = 3f, center = p)
                }
            }
            }
        }
        if (editMode && zoom > 1f) {
            TextButton(onClick = { zoom = 1f; pan = Offset.Zero },
                modifier = Modifier.align(Alignment.BottomEnd)) {
                Text("1×  Reset zoom", color = Color.White)
            }
        }
        if (editMode && !fullscreen && onFullScreenEdit != null) {
            TextButton(
                onClick = onFullScreenEdit,
                modifier = Modifier.align(Alignment.TopEnd),
            ) { Text("⛶ Edytuj", color = Color.White) }
        }
        }
        if (!fullscreen) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { if (vm.player.isPlaying) vm.player.pause() else vm.player.play() }) {
                Text(if (playing) "⏸" else "▶")
            }
            val sliderInteraction = remember { MutableInteractionSource() }
            val total = vm.projectDurationMs
            val ranges = if (vm.hasTrimmedRange && total > 0) vm.projectTrimRanges else emptyList()
            Slider(
                value = if (total > 0) (projectPosition.toFloat() / total).coerceIn(0f, 1f) else 0f,
                onValueChange = { vm.seekProject((it * total).toLong()) },
                enabled = !vm.busy && !vm.exporting,
                modifier = Modifier.weight(1f),
                interactionSource = sliderInteraction,
                track = { state ->
                    // Drawn in the track slot so fractions line up exactly with the thumb.
                    Box {
                        SliderDefaults.Track(sliderState = state, enabled = !vm.busy && !vm.exporting)
                        if (ranges.isNotEmpty()) Canvas(Modifier.matchParentSize()) {
                            val w = size.width
                            val h = size.height
                            val dim = Color.Black.copy(alpha = 0.55f)
                            val mark = Color(0xFFFFC107)
                            val stroke = 2.dp.toPx()
                            // Darken everything outside the export ranges.
                            var cursor = 0f
                            for ((a, b) in ranges) {
                                val x0 = a.toFloat() / total * w
                                val x1 = b.toFloat() / total * w
                                if (x0 > cursor) drawRect(dim, Offset(cursor, 0f), Size(x0 - cursor, h))
                                cursor = maxOf(cursor, x1)
                            }
                            if (cursor < w) drawRect(dim, Offset(cursor, 0f), Size(w - cursor, h))
                            // Amber bar below the track plus start/end ticks for each range.
                            for ((a, b) in ranges) {
                                if (b <= a) continue
                                val x0 = a.toFloat() / total * w
                                val x1 = b.toFloat() / total * w
                                val y = h + 3.dp.toPx()
                                drawLine(mark, Offset(x0, y), Offset(x1, y), strokeWidth = stroke)
                                drawLine(mark, Offset(x0, -2.dp.toPx()), Offset(x0, y), strokeWidth = stroke)
                                drawLine(mark, Offset(x1, -2.dp.toPx()), Offset(x1, y), strokeWidth = stroke)
                            }
                        }
                    }
                },
            )
            Text(formatMs(projectPosition) + " / " + formatMs(vm.projectDurationMs), color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
        }
    }
}

fun formatMs(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
