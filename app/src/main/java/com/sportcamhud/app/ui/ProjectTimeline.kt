package com.sportcamhud.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sportcamhud.app.HudViewModel
import kotlin.math.abs
import kotlin.math.roundToLong

/** One source-clock scrub bar with Windows-style A/B cut markers. */
@Composable
fun ProjectTimeline(vm: HudViewModel, position: Long, playing: Boolean) {
    val total = vm.projectDurationMs
    val enabled = total > 0 && !vm.busy && !vm.exporting
    val cuts = vm.projectCutRanges
    val a = vm.markA
    val b = vm.markB
    val chapters = vm.videos.runningFold(0L) { acc,v -> acc+v.durationMs }
    var dragPosition by remember { mutableStateOf<Long?>(null) }
    val current = dragPosition ?: position
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = enabled, onClick = {
                if (vm.player.isPlaying) vm.player.pause() else vm.player.play()
            }) { Text(if (playing) "⏸" else "▶") }
            Text(formatMs(current) + " / " + formatMs(total), color = Color.LightGray,
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Text("Wynik: " + formatMs(vm.projectExportDurationMs), color = Color.LightGray,
                style = MaterialTheme.typography.bodySmall)
        }
        Canvas(Modifier.fillMaxWidth().height(36.dp)
            .semantics { contentDescription = "Oś czasu filmu. Przesuń pozycję lub znaczniki A i B." }
            .pointerInput(total, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val pad = 8.dp.toPx()
                    val width = (size.width - 2*pad).coerceAtLeast(1f)
                    fun pos(x: Float) = (((x-pad)/width).coerceIn(0f,1f)*total.toDouble()).roundToLong()
                    fun px(t:Long) = pad + t.toFloat()/total*width
                    val da = vm.markA?.let { abs(px(it)-down.position.x) } ?: Float.MAX_VALUE
                    val db = vm.markB?.let { abs(px(it)-down.position.x) } ?: Float.MAX_VALUE
                    val target = when {
                        da <= db && da < 12.dp.toPx() -> "A"
                        db < 12.dp.toPx() -> "B"
                        else -> ""
                    }
                    vm.player.pause()
                    fun move(x:Float) {
                        val t = pos(x)
                        dragPosition = t
                        if (target.isNotEmpty()) vm.markCut(target == "A",t)
                        vm.seekProject(t)
                    }
                    try {
                        move(down.position.x)
                        down.consume()
                        do {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            move(change.position.x)
                            change.consume()
                        } while (change.pressed)
                    } finally { dragPosition = null }
                }
            }) {
            if (total <= 0) return@Canvas
            val pad = 8.dp.toPx()
            val w = (size.width-2*pad).coerceAtLeast(1f)
            fun x(t:Long) = pad + t.coerceIn(0L,total).toFloat()/total*w
            val top = size.height*0.25f
            val h = size.height*0.55f
            drawRect(Color(0xFF495057), Offset(pad,top), Size(w,h))
            drawRect(Color(0xFF159FA5), Offset(pad,top), Size((x(current)-pad).coerceAtLeast(0f),h))
            for ((start,end) in cuts) {
                val l=x(start); val r=x(end)
                drawRect(Color(0xFF391F23), Offset(l,top), Size((r-l).coerceAtLeast(0f),h))
                var stripe=l
                while (stripe < r) {
                    drawLine(Color(0xFFB05A60),Offset(stripe,top+h),Offset(minOf(r,stripe+6.dp.toPx()),top),1.dp.toPx())
                    stripe += 7.dp.toPx()
                }
            }
            if (a != null && b != null) {
                val l=x(minOf(a,b)); val r=x(maxOf(a,b))
                drawRect(Color(0x88FF5252),Offset(l,top),Size(r-l,h))
            }
            for (chapter in chapters.drop(1).dropLast(1))
                drawLine(Color.LightGray,Offset(x(chapter),top),Offset(x(chapter),top+h),1.dp.toPx())
            val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 11.dp.toPx()
                color = android.graphics.Color.WHITE
                textAlign = android.graphics.Paint.Align.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            for ((mark,color,label) in listOf(Triple(a,Color(0xFFFFC107),"A"), Triple(b,Color(0xFFFF9E40),"B"))) {
                if (mark != null) {
                    val mx=x(mark)
                    drawLine(color,Offset(mx,0f),Offset(mx,size.height),2.dp.toPx())
                    drawCircle(color,4.dp.toPx(),Offset(mx,top))
                    drawIntoCanvas { c ->
                        c.nativeCanvas.drawText(label,mx.coerceIn(pad,size.width-pad),
                            12.dp.toPx(),labelPaint)
                    }
                }
            }
            drawLine(Color.White, Offset(x(current),top), Offset(x(current),size.height),2.dp.toPx())
            drawCircle(Color.White,4.dp.toPx(),Offset(x(current),top+h))
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = enabled, onClick = { vm.markCut(true,position) }) {
                Text("A " + (a?.let(::formatMs) ?: ""))
            }
            TextButton(enabled = enabled, onClick = { vm.markCut(false,position) }) {
                Text("B " + (b?.let(::formatMs) ?: ""))
            }
            TextButton(enabled = enabled && vm.canCut, onClick = vm::cutSelected) { Text("✂ Wytnij") }
            TextButton(enabled = enabled && vm.canUndoCut, onClick = vm::undoCut) { Text("Cofnij") }
            TextButton(enabled = enabled && (a != null || b != null), onClick = vm::clearMarks) { Text("Wyczyść A/B") }
            TextButton(enabled = enabled && cuts.isNotEmpty(), onClick = vm::resetCuts) { Text("Przywróć całość") }
        }
    }
}
