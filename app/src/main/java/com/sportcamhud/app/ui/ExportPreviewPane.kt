package com.sportcamhud.app.ui

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.sportcamhud.app.HudViewModel

/** GPU output of the running Transformer, without a second player/decoder. */
@Composable
fun ExportPreviewPane(vm: HudViewModel) {
    val source = vm.projectOutputVideo
    val aspect = source?.let { it.displayWidth.toFloat()/it.displayHeight.coerceAtLeast(1) } ?: 16f/9f
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (vm.exportPreviewEnabled && !vm.benchmarkRunning && vm.exportPreviewNotice.isEmpty()) {
                AndroidView(
                    factory = { context -> SurfaceView(context).also(vm::attachExportPreview) },
                    modifier = Modifier.aspectRatio(aspect),
                    onRelease = { vm.detachExportPreview(it) },
                    update = {},
                )
            } else {
                Text(vm.exportPreviewNotice.ifBlank {
                    if (vm.benchmarkRunning) "Benchmark bez podglądu" else "Eksport bez podglądu GPU"
                }, color = Color.LightGray, modifier = Modifier.padding(12.dp))
            }
        }
        LinearProgressIndicator(progress = { vm.exportProgress / 100f }, modifier = Modifier.fillMaxWidth())
        Text("Eksport: ${vm.exportProgress}% · ${"%.1f".format(vm.exportStats.fps)} FPS",
            color = Color.White, modifier = Modifier.padding(8.dp))
    }
}
