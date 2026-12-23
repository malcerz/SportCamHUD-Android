package com.sportcamhud.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sportcamhud.app.HudViewModel
import com.sportcamhud.app.export.DeviceVideoCodecs
import com.sportcamhud.app.export.VideoCodec
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportTab(vm: HudViewModel, onOpenProject: () -> Unit = {}) {
    val context = LocalContext.current
    val v = vm.video
    val askStorage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startExport() else vm.status = "Bez zgody na zapis nie można zapisać filmu w galerii."
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (v == null) {
            Text("Najpierw wybierz film w zakładce Projekt.")
            Button(onClick = onOpenProject) { Text("Przejdź do projektu") }
            return@Column
        }
        if (vm.exporting) {
            ExportStatsPanel(vm)
            return@Column
        }

        Text(vm.cameraStatus, style = MaterialTheme.typography.bodySmall)
        if (vm.dataset == null && vm.camera == null) {
            Text(
                "Brak telemetrii — film zostanie wyrenderowany tylko z datą i godziną. Wczytaj plik FIT lub pobierz go z Garmin Connect.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Text("Projekt: ${vm.videos.size} MP4 → jeden film · ${formatMs(vm.projectExportDurationMs)}")
        Text("Wycinanie: znaczniki A/B i przycisk Wytnij na osi czasu pod podglądem.", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Podgląd eksportu: 1 klatka/s", Modifier.weight(1f))
            androidx.compose.material3.Switch(checked = vm.exportPreviewEnabled,
                onCheckedChange = vm::changeExportPreview, enabled = !vm.exporting)
        }
        Text("Próbka po nałożeniu HUD raz na sekundę. Benchmark zawsze działa bez podglądu.", style = MaterialTheme.typography.bodySmall)
        Text("Rozdzielczość filmu wynikowego")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Oryginalna", 1080 to "1080p", 720 to "720p").forEach { (px, label) ->
                FilterChip(
                    selected = vm.exportShortSide == px,
                    onClick = { vm.changeExportShortSide(px) },
                    label = { Text(label) },
                    enabled = !vm.exporting,
                )
            }
        }
        val (outW, outH) = vm.exportSize(vm.projectOutputVideo ?: v)
        val encoders = remember(outW, outH) { DeviceVideoCodecs.availability(outW, outH) }
        val selected = encoders.first { it.codec == vm.selectedCodec }
        Text("Bitrate wideo: ${vm.exportBitrateMbps} Mbps")
        Slider(
            value = vm.exportBitrateMbps.toFloat(),
            onValueChange = { vm.changeExportBitrate(it.toInt()) },
            valueRange = 5f..120f,
            steps = 22,
            enabled = !vm.exporting,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("5–120 Mbps, krok 5 · docelowy bitrate VBR", style = MaterialTheme.typography.bodySmall)
        Text("Nazwa filmu: ${vm.projectExportFilename}", style = MaterialTheme.typography.bodySmall)
        Text("Kodek wideo (MP4)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (cap in encoders) {
                FilterChip(
                    selected = vm.selectedCodec == cap.codec,
                    onClick = { vm.changeVideoCodec(cap.codec) },
                    label = {
                        Text(if (cap.enabled) cap.codec.label
                            else "${cap.codec.label} (brak HW)")
                    },
                    enabled = !vm.exporting && cap.enabled,
                )
            }
        }
        Text(
            if (selected.hardwareEncoder != null)
                "Koder sprzętowy: ${selected.hardwareEncoder}" +
                    (selected.estimatedMaxFps?.let {
                        " · API zgłasza do ${"%.0f".format(Locale.getDefault(), it)} FPS dla tej rozdzielczości (orientacyjnie)"
                    } ?: "")
            else if (vm.selectedCodec == VideoCodec.AVC)
                "H.264: zgodność zachowana; API nie wykryło sprzętowego kodera Surface w tym rozmiarze."
            else "Ten kodek nie ma dostępnego sprzętowego enkodera Surface w tej rozdzielczości.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Wynik: ${outW}×${outH}, z dźwiękiem, zapis do Filmy/SportCamHUD." +
                if (minOf(v.displayWidth, v.displayHeight) > 1080 && vm.exportShortSide == 0) {
                    " Eksport w 4K jest wolny i nie każdy telefon go udźwignie."
                } else "",
            style = MaterialTheme.typography.bodySmall,
        )

            Button(onClick = {
                val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                if (needsPermission) askStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) else vm.startExport()
            }, enabled = selected.enabled && !vm.busy && vm.projectExportDurationMs > 0L) { Text(if (vm.videos.size > 1) "Połącz i renderuj jeden film z HUD" else "Renderuj film z nakładką") }
            OutlinedButton(onClick = vm::startBenchmark, enabled = !vm.busy) {
                Text("Benchmark aktywnego klipu: 3 × 12 s")
            }
            Text(
                "Trzy identyczne fragmenty: sam kodek (bez HUD), pusta nakładka GL, " +
                    "pełny HUD. Wyniki w FPS i sekundach. Bez zapisywania filmów w galerii; " +
                    "w benchmarku audio jest wyłączone. Etap niewykonujący faktycznego transkodowania będzie oznaczony jako nieważny.",
                style = MaterialTheme.typography.bodySmall,
            )

        if (vm.benchmarkResults.isNotEmpty()) {
            Text("Wyniki benchmarku — ${vm.benchmarkProfile}",
                style = MaterialTheme.typography.titleMedium)
            for (result in vm.benchmarkResults) {
                Text(result.mode.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    if (result.valid)
                        "${"%.1f".format(Locale.getDefault(), result.fps)} FPS · " +
                            "${"%.2f".format(Locale.getDefault(), result.elapsedMs / 1000.0)} s · " +
                            "${result.frames} klatek"
                    else "Nieudany / niemiarodajny: ${result.detail}",
                )
                if (result.valid) {
                    Text(result.detail, style = MaterialTheme.typography.bodySmall)
                    EnergySummary(result.energy)
                }
            }
        }

        if (!vm.exporting && !vm.benchmarkRunning && vm.exportResult != null && vm.exportStats.frames > 0) {
            Text("Ostatni eksport: ${vm.exportStats.frames} klatek HUD, " +
                "średnio ${"%.1f".format(Locale.getDefault(), vm.exportStats.averageFps)} FPS",
                style = MaterialTheme.typography.bodySmall)
            EnergySummary(vm.exportStats.energy)
        }

        vm.exportResult?.let { uri ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    )
                }) { Text("Otwórz") }
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, "Udostępnij film"))
                }) { Text("Udostępnij") }
            }
        }
    }
}

/** Only an estimate: based on Media3 total export progress, not the HUD frame count. */
private fun formatExportSeconds(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
        else "%02d:%02d".format(s / 60, s % 60)
}


// Kept separate from the preview so both portrait and landscape can place it on the right.
@Composable
internal fun ExportStatsPanel(vm: HudViewModel) {
    val stats = vm.exportStats
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        LinearProgressIndicator(progress = { vm.exportProgress / 100f }, modifier = Modifier.fillMaxWidth())
        Text(if (vm.benchmarkRunning) vm.benchmarkPhase else "Eksport: ${vm.exportProgress}%")
        Text("FPS: ${"%.1f".format(Locale.getDefault(), stats.fps)}")
        Text("Śr.: ${"%.1f".format(Locale.getDefault(), stats.averageFps)} FPS",
            style = MaterialTheme.typography.bodySmall)
        Text("Od startu: ${formatExportSeconds(stats.elapsedSeconds)}")
        Text("Do końca: ${stats.remainingSeconds?.let(::formatExportSeconds) ?: "…"}")
        EnergySummary(stats.energy)
        OutlinedButton(onClick = vm::cancelExport) { Text("Przerwij") }
    }
}

@Composable
private fun EnergySummary(energy: com.sportcamhud.app.export.EnergyStats) {
    Text("Energia telefonu", style = MaterialTheme.typography.titleSmall)
    fun fmt(value: Double?, unit: String) = value?.let { "%.2f %s".format(Locale.getDefault(), it, unit) } ?: "—"
    if (energy.plugged) Text("Podłączony do zasilania — pomiar niedostępny", style = MaterialTheme.typography.bodySmall)
    else {
        Text("Moc: ${fmt(energy.powerW, "W")}", style = MaterialTheme.typography.bodySmall)
        Text("Śr. moc: ${fmt(energy.averageW, "W")}", style = MaterialTheme.typography.bodySmall)
        Text("Zużycie: ${fmt(energy.energyWh?.times(1000), "mWh")}", style = MaterialTheme.typography.bodySmall)
        Text("Ładunek: ${fmt(energy.chargeMah, "mAh")}", style = MaterialTheme.typography.bodySmall)
    }
    Text("Temp. bat.: ${fmt(energy.temperatureC, "°C")}", style = MaterialTheme.typography.bodySmall)
}
