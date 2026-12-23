package com.sportcamhud.app.ui

import android.content.Intent
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowInsets
import android.content.res.Configuration
import android.view.Display
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.sportcamhud.app.HudViewModel
import com.sportcamhud.app.update.AvailableUpdate
import com.sportcamhud.app.garmin.GarminLoginScreen
import com.sportcamhud.core.garmin.ActivityMatcher
import com.sportcamhud.core.layout.WindowLayoutPolicy
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HudColors = darkColorScheme(
    primary = Color(0xFF159FA5),
    secondary = Color(0xFFDC3232),
    background = Color(0xFF101418),
    surface = Color(0xFF161C22),
    onSurface = Color(0xFFE7EDF3),
    onBackground = Color(0xFFE7EDF3),
    onSurfaceVariant = Color(0xFFBBC7D0),
    onPrimary = Color(0xFF001F22),
)

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        val base = current.baseContext
        if (base === current) break
        current = base
    }
    return current as? Activity
}

@Composable
fun SportCamHudApp(vm: HudViewModel) {
    MaterialTheme(colorScheme = HudColors) {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var showGarminLogin by rememberSaveable { mutableStateOf(false) }
        var fullscreenEdit by rememberSaveable { mutableStateOf(false) }
        var landscapeNav by rememberSaveable { mutableStateOf(false) }

        androidx.compose.runtime.LaunchedEffect(vm.exporting) {
            if (vm.exporting) {
                tab = 2
                fullscreenEdit = false
                showGarminLogin = false
            }
        }

        if (showGarminLogin) {
            Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                GarminLoginScreen(vm.garminAuth) { ok, msg ->
                    showGarminLogin = false
                    vm.onGarminLoginFinished(ok, msg)
                }
            }
            return@MaterialTheme
        }

        if (fullscreenEdit) {
            BackHandler { fullscreenEdit = false }
            Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                PreviewPane(vm, editMode = true, fullscreen = true)
                TextButton(
                    onClick = { fullscreenEdit = false },
                    modifier = Modifier.align(Alignment.TopEnd),
                ) { Text("Zakończ edycję", color = Color.White) }
            }
            return@MaterialTheme
        }

        // Ready For/Smart Connect may report the handset orientation instead of
        // the actual freeform window. Measure the Compose viewport on every resize.
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val context = LocalContext.current
                val view = LocalView.current
                val desktopMode = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_DESK
                val externalDisplay = view.display?.displayId?.let { it != Display.DEFAULT_DISPLAY } == true
                val multiWindow = context.findActivity()?.isInMultiWindowMode == true
                val captionBar = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    (view.rootWindowInsets?.getInsets(WindowInsets.Type.captionBar())?.top ?: 0) > 0
                // Capture BoxWithConstraints values before entering nested layout scopes.
                val windowWidth = maxWidth.value
                val windowHeight = maxHeight.value
                val preferDesktop = when (vm.interfaceMode) {
                    WindowLayoutPolicy.InterfaceMode.DESKTOP -> true
                    WindowLayoutPolicy.InterfaceMode.MOBILE -> false
                    WindowLayoutPolicy.InterfaceMode.AUTO -> desktopMode || externalDisplay || multiWindow || captionBar
                }
                val window = WindowLayoutPolicy.resolve(windowWidth, windowHeight, preferDesktop)
                val hideNav = window.hideNavigation
                val density = LocalDensity.current.density
                BackHandler(enabled = hideNav && landscapeNav) { landscapeNav = false }

                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (vm.exporting && !window.sideBySide) {
                            Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f).fillMaxHeight()) { ExportPreviewPane(vm) }
                                Surface(Modifier.width((windowWidth * 0.43f).coerceIn(136f, 230f).dp).fillMaxHeight()) {
                                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp)) {
                                        ExportStatsPanel(vm)
                                    }
                                }
                            }
                        } else if (window.sideBySide) {
                            val aspect = vm.video?.let {
                                it.displayWidth.toFloat() / it.displayHeight.coerceAtLeast(1)
                            } ?: 16f / 9f
                            val adjustable = !hideNav
                            val dividerWidth = if (adjustable) WindowLayoutPolicy.SPLITTER_WIDTH else 1f
                            val pictureWidth = if (adjustable) {
                                (windowWidth - dividerWidth -
                                    WindowLayoutPolicy.desktopPanelWidth(windowWidth, vm.desktopPanelFraction)).coerceAtLeast(1f).dp
                            } else WindowLayoutPolicy.previewWidth(windowWidth, windowHeight, aspect).dp
                            Row(Modifier.fillMaxSize().padding(bottom = if (hideNav) 14.dp else 0.dp)) {
                                Box(Modifier.width(pictureWidth).fillMaxHeight().background(Color.Black)) {
                                    PreviewPane(vm, editMode = tab == 1, splitPane = true,
                                        onFullScreenEdit = { fullscreenEdit = true })
                                }
                                if (adjustable) {
                                    val dragState = rememberDraggableState { delta ->
                                        vm.resizeDesktopPanel(windowWidth, delta / density)
                                    }
                                    Box(
                                        Modifier.width(dividerWidth.dp).fillMaxHeight()
                                            .background(MaterialTheme.colorScheme.surface)
                                            .pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW))
                                            .draggable(dragState, Orientation.Horizontal,
                                                onDragStopped = { vm.persistDesktopPanel() }),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(Modifier.width(2.dp).fillMaxHeight()
                                            .background(MaterialTheme.colorScheme.outline))
                                        Box(Modifier.width(6.dp).height(44.dp)
                                            .background(MaterialTheme.colorScheme.primary))
                                    }
                                } else {
                                    Box(Modifier.width(1.dp).fillMaxHeight()
                                        .background(MaterialTheme.colorScheme.outlineVariant))
                                }
                                Surface(Modifier.weight(1f).fillMaxHeight(),
                                    color = MaterialTheme.colorScheme.surface,
                                    contentColor = MaterialTheme.colorScheme.onSurface) {
                                    Column(Modifier.fillMaxSize()) {
                                        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                                        if (tab != 1) StatusBar(vm)
                                        Box(Modifier.weight(1f).fillMaxWidth()) {
                                            if (vm.exporting) {
                                                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                                                    ExportStatsPanel(vm)
                                                }
                                            } else {
                                                TabContent(vm, tab, true,
                                                    onFullScreenEdit = { fullscreenEdit = true },
                                                    onConnectGarmin = { showGarminLogin = true },
                                                    onOpenProject = { tab = 0 })
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // Reserve space for controls FIRST. An aspect-ratio
                            // placeholder or very tall video must not consume
                            // the whole window, including on narrow desktop windows.
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val previewHeight = if (vm.video == null) 0.dp else
                                    WindowLayoutPolicy.stackedPreviewHeight(maxHeight.value).dp
                                Column(Modifier.fillMaxSize()) {
                                    if (previewHeight > 0.dp) {
                                        Box(Modifier.fillMaxWidth().height(previewHeight)) {
                                            PreviewPane(vm, editMode = tab == 1, splitPane = true,
                                                onFullScreenEdit = { fullscreenEdit = true })
                                        }
                                    }
                                    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    StatusBar(vm)
                                    HorizontalDivider()
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        TabContent(vm, tab, false,
                                            onFullScreenEdit = { fullscreenEdit = true },
                                            onConnectGarmin = { showGarminLogin = true },
                                            onOpenProject = { tab = 0 })
                                    }
                                }
                            }
                        }
                    }
                    // Desktop/mouse users always have visible navigation. Only
                    // compact landscape windows retain the touch-edge gesture.
                    if (!hideNav) HudNavigation(tab) { tab = it; landscapeNav = false }
                }

                if (hideNav) {
                    if (landscapeNav) {
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .pointerInput(Unit) {
                                var dy = 0f
                                detectVerticalDragGestures(
                                    onDragStart = { dy = 0f },
                                    onDragEnd = { if (dy > 24.dp.toPx()) landscapeNav = false },
                                ) { change, amount -> change.consume(); dy += amount }
                            }) {
                            HudNavigation(tab) { tab = it; landscapeNav = false }
                        }
                    } else {
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(14.dp)
                            .pointerInput(Unit) {
                                var dy = 0f
                                detectVerticalDragGestures(
                                    onDragStart = { dy = 0f },
                                    onDragEnd = { if (dy < -12.dp.toPx()) landscapeNav = true },
                                ) { change, amount -> change.consume(); dy += amount }
                            }, contentAlignment = Alignment.Center) {
                            Box(Modifier.width(72.dp).height(14.dp)
                                .clickable { landscapeNav = true }, contentAlignment = Alignment.Center) {
                                Box(Modifier.width(44.dp).height(4.dp).background(Color.Gray))
                            }
                        }
                    }
                }
            }
        }

        vm.activityChoices?.let { ActivityChoiceDialog(it, onChoose = vm::chooseActivity) }
        vm.crashReport?.let { CrashReportDialog(it, onClose = { vm.crashReport = null }) }
        if (!vm.exporting && vm.crashReport == null && vm.activityChoices == null) {
            vm.updateAvailable?.let { update -> GitHubUpdateDialog(vm, update) }
        }
    }
}

@Composable
private fun TabContent(
    vm: HudViewModel, tab: Int, inline: Boolean,
    onFullScreenEdit: () -> Unit, onConnectGarmin: () -> Unit, onOpenProject: () -> Unit,
) {
    when (tab) {
        0 -> ProjectTab(vm)
        1 -> IndicatorsTab(vm, onFullScreenEdit = onFullScreenEdit, inline = inline)
        2 -> ExportTab(vm, onOpenProject = onOpenProject)
        else -> SettingsTab(vm, onConnectGarmin = onConnectGarmin)
    }
}

@Composable
private fun HudNavigation(tab: Int, onTab: (Int) -> Unit) {
    NavigationBar {
        listOf("🎬" to "Projekt", "📊" to "Wskaźniki", "💾" to "Eksport", "⚙️" to "Ustawienia").forEachIndexed { i, (icon, label) ->
            NavigationBarItem(selected = tab == i, onClick = { onTab(i) },
                icon = { Text(icon) }, label = { Text(label) })
        }
    }
}

@Composable
private fun StatusBar(vm: HudViewModel) {
    val msg = vm.status ?: return
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(msg, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { vm.status = null }) { Text("OK") }
    }
}

/** Shown when several Garmin activities match the video (NEEDS_SELECTION). */
@Composable
fun ActivityChoiceDialog(ranked: List<ActivityMatcher.Ranked>, onChoose: (com.sportcamhud.core.garmin.ActivityCandidate?) -> Unit) {
    val fmt = DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(ZoneId.systemDefault())
    AlertDialog(
        onDismissRequest = { onChoose(null) },
        title = { Text("Wybierz aktywność Garmin") },
        text = {
            LazyColumn {
                items(ranked) { r ->
                    val c = r.candidate
                    val mins = (c.durationS / 60).toInt()
                    val secs = (c.durationS % 60).toInt()
                    TextButton(onClick = { onChoose(c) }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "${fmt.format(Instant.ofEpochMilli(c.start))} ${c.sportType} (${c.name}) — " +
                                "%02d:%02d — %d%%".format(mins, secs, (r.score * 100).toInt()),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { onChoose(null) }) { Text("Pomiń") } },
    )
}

/** Shown once after the app died: the saved cause, to copy or share with the developer. */
@Composable
fun CrashReportDialog(report: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Aplikacja została ostatnio zamknięta z błędem") },
        text = {
            Column {
                Text("Wyślij ten raport, żeby można było znaleźć przyczynę.", style = MaterialTheme.typography.bodySmall)
                Text(
                    report,
                    Modifier.padding(top = 8.dp).heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "SportCamHUD: raport błędu")
                    .putExtra(Intent.EXTRA_TEXT, report)
                context.startActivity(Intent.createChooser(send, "Wyślij raport"))
            }) { Text("Udostępnij") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { clipboard.setText(AnnotatedString(report)) }) { Text("Kopiuj") }
                TextButton(onClick = onClose) { Text("Zamknij") }
            }
        },
    )
}

/** Requires a deliberate tap to download and a separate Android system confirmation to install. */
@Composable
private fun GitHubUpdateDialog(vm: HudViewModel, update: AvailableUpdate) {
    AlertDialog(
        onDismissRequest = vm::dismissUpdate,
        title = { Text("Nowa wersja SportCamHUD") },
        text = {
            Column {
                Text("Dostępna v${update.versionName} (build ${update.versionCode}).")
                Text("Zainstalowana v${vm.currentVersionName} (build ${vm.currentVersionCode}).")
                Text(
                    "Aktualizacja pochodzi z GitHub Releases. Przed instalacją " +
                        "sprawdzimy SHA-256 oraz zgodność podpisu z obecną aplikacją.",
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (vm.downloadingUpdate) {
                    LinearProgressIndicator(
                        progress = { vm.updateDownloadProgress / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    )
                    Text("Pobieranie: ${vm.updateDownloadProgress}%")
                }
                vm.updateMessage?.let { message ->
                    Text(message, modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (vm.downloadedUpdate != null) vm.installGitHubUpdate()
                    else vm.downloadGitHubUpdate()
                },
                enabled = !vm.downloadingUpdate && !vm.checkingUpdate,
            ) {
                Text(
                    when {
                        vm.downloadingUpdate -> "Pobieranie…"
                        vm.downloadedUpdate != null -> "Zainstaluj"
                        else -> "Pobierz aktualizację"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = vm::dismissUpdate) { Text("Później") }
        },
    )
}
