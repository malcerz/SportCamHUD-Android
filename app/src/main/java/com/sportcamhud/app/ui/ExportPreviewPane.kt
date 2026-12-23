package com.sportcamhud.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.sportcamhud.app.HudViewModel

/** A single sampled post-HUD frame, never a real-time debug video surface. */
@Composable
fun ExportPreviewPane(vm: HudViewModel) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val bitmap = vm.exportPreviewBitmap
        if (bitmap != null && vm.exportPreviewEnabled && !vm.benchmarkRunning && vm.exportPreviewNotice.isEmpty()) {
            Image(bitmap.asImageBitmap(), contentDescription = "Podgląd eksportu (1 klatka/s)",
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Text(vm.exportPreviewNotice.ifBlank {
                when {
                    vm.benchmarkRunning -> "Benchmark bez podglądu"
                    vm.exportPreviewEnabled -> "Oczekiwanie na klatkę podglądu…"
                    else -> "Eksport bez podglądu"
                }
            }, color = Color.LightGray, modifier = Modifier.padding(8.dp))
        }
    }
}
