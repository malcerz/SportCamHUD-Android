package com.sportcamhud.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import com.sportcamhud.core.layout.WindowLayoutPolicy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sportcamhud.app.HudViewModel

@Composable
fun SettingsTab(vm: HudViewModel, onConnectGarmin: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Aktualizacje z GitHub", style = MaterialTheme.typography.titleMedium)
                Text("Zainstalowana: v${vm.currentVersionName} (build ${vm.currentVersionCode})")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sprawdzaj automatycznie przy uruchomieniu",
                        modifier = Modifier.weight(1f))
                    Switch(
                        checked = vm.autoUpdateChecks,
                        onCheckedChange = vm::changeAutoUpdateChecks,
                    )
                }
                OutlinedButton(
                    onClick = { vm.checkGitHubUpdate(manual = true) },
                    enabled = !vm.checkingUpdate && !vm.downloadingUpdate,
                ) {
                    Text(if (vm.checkingUpdate) "Sprawdzanie…" else "Sprawdź aktualizacje")
                }
                vm.updateMessage?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    "Nowe wersje pobierane są z Releases repozytorium malcerz/SportCamHUD-Android. " +
                        "Instalacja wymaga Twojej zgody w systemowym instalatorze; nie ma cichej aktualizacji.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Garmin Connect", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (vm.garminConnected) "Połączono" + (vm.garminUser?.let { " jako $it" } ?: "") + "."
                    else "Nie połączono. Logowanie odbywa się na stronie Garmin; aplikacja zapisuje tylko zaszyfrowane tokeny sesji, nigdy hasła.",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (vm.garminConnected) {
                        OutlinedButton(onClick = vm::testGarmin) { Text("Sprawdź połączenie") }
                        OutlinedButton(onClick = vm::garminLogout) { Text("Wyloguj") }
                    } else {
                        Button(onClick = onConnectGarmin) { Text("Połącz z Garmin Connect") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Automatycznie szukaj aktywności po wybraniu filmu", Modifier.weight(1f))
                    Switch(checked = vm.autoGarmin, onCheckedChange = vm::changeAutoGarmin)
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("Wygląd", style = MaterialTheme.typography.titleMedium)
                Text("Tryb interfejsu")
                WindowLayoutPolicy.InterfaceMode.entries.forEach { mode ->
                    FilterChip(selected = vm.interfaceMode == mode,
                        onClick = { vm.changeInterfaceMode(mode) },
                        label = { Text(mode.label) })
                }
                Text("Desktop: stałe menu i regulowana szerokość prawego panelu.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = vm::resetDesktopPanel) { Text("Reset szerokości panelu") }
                Text("Czcionka globalna HUD")
                HudFontPicker(vm.layout.font, vm.fontNames, onChange = vm::changeHudFont)
                var fontAlias by remember { mutableStateOf("Digital-7") }
                val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
                    it?.let { uri -> vm.importHudAsset(uri, fontAlias, font = true) }
                }
                OutlinedTextField(fontAlias, { fontAlias = it }, singleLine = true,
                    label = { Text("Nazwa rodziny z Windows") }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { fontPicker.launch(arrayOf("*/*")) }, enabled = fontAlias.isNotBlank() && !vm.exporting) {
                    Text("Importuj font TTF / OTF")
                }
                var iconAlias by remember { mutableStateOf("rower2.png") }
                val iconPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
                    it?.let { uri -> vm.importHudAsset(uri, iconAlias, font = false) }
                }
                OutlinedTextField(iconAlias, { iconAlias = it }, singleLine = true,
                    label = { Text("Nazwa pliku ikony Lean") }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { iconPicker.launch(arrayOf("image/png")) }, enabled = iconAlias.isNotBlank() && !vm.exporting) {
                    Text("Importuj ikonę PNG")
                }
                if (vm.assetMessage.isNotBlank()) Text(vm.assetMessage)
                Text("Obrys tekstu: ${vm.layout.textOutline}")
                Slider(
                    value = vm.layout.textOutline.toFloat(),
                    onValueChange = { vm.setTextOutline(it.toInt()) },
                    valueRange = 0f..8f,
                    steps = 7,
                )
                OutlinedButton(onClick = { vm.tiles.clear() }) { Text("Wyczyść pamięć podręczną mapy") }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mapy i klucze API", style = MaterialTheme.typography.titleMedium)
                var esri by remember(vm.esriMapKey) { mutableStateOf(vm.esriMapKey) }
                var carto by remember(vm.cartoMapKey) { mutableStateOf(vm.cartoMapKey) }
                OutlinedTextField(esri, { esri = it }, label = { Text("Esri / ArcGIS API key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(), enabled = !vm.exporting)
                OutlinedTextField(carto, { carto = it }, label = { Text("CARTO API key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(), enabled = !vm.exporting)
                Button(onClick = { vm.saveMapKeys(esri, carto) }, enabled = !vm.exporting) { Text("Zapisz klucze") }
                if (vm.mapKeyStatus.isNotBlank()) Text(vm.mapKeyStatus)
                Text("Klucze są przechowywane lokalnie, zaszyfrowane, poza presetem JSON. OpenStreetMap nie wymaga klucza. Esri i CARTO wymagają właściwych uprawnień/licencji. Eksport pobiera kafelki bieżącej klatki; prawo do użycia w filmie zależy od licencji dostawcy.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
