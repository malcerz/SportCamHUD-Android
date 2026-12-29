package com.sportcamhud.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.sportcamhud.app.export.HudOverlay
import com.sportcamhud.app.export.ExportStats
import com.sportcamhud.app.export.VideoExporter
import com.sportcamhud.core.export.ExportNaming
import com.sportcamhud.core.export.ProjectCuts
import android.graphics.Bitmap
import java.time.ZoneId
import java.time.ZoneOffset
import com.sportcamhud.app.export.VideoCodec
import com.sportcamhud.app.export.DeviceVideoCodecs
import com.sportcamhud.app.export.BenchmarkMode
import com.sportcamhud.app.export.BenchmarkResult
import com.sportcamhud.app.garmin.KeystoreTokenStore
import com.sportcamhud.app.garmin.MapKeyStore
import com.sportcamhud.app.gopro.GoProCloud
import com.sportcamhud.app.gopro.GoProMedia
import com.sportcamhud.core.garmin.CloudActivityMatcher
import com.sportcamhud.app.render.AndroidHudCanvas
import com.sportcamhud.app.render.HudAssets
import com.sportcamhud.app.render.TileCache
import com.sportcamhud.app.video.VideoInfo
import com.sportcamhud.app.update.AvailableUpdate
import com.sportcamhud.app.update.GitHubUpdater
import com.sportcamhud.app.update.InstallLaunch
import com.sportcamhud.core.fit.FitReader
import com.sportcamhud.core.fit.FitSummary
import com.sportcamhud.core.garmin.ActivityCandidate
import com.sportcamhud.core.garmin.ActivityMatcher
import com.sportcamhud.core.garmin.FileRemoteTelemetryCache
import com.sportcamhud.core.garmin.GarminAuthClient
import com.sportcamhud.core.garmin.GarminConnectProvider
import com.sportcamhud.core.garmin.RemoteActivityResolver
import com.sportcamhud.core.layout.DefaultLayout
import com.sportcamhud.core.layout.HudLayout
import com.sportcamhud.core.layout.WindowLayoutPolicy
import com.sportcamhud.core.layout.IndicatorConfig
import com.sportcamhud.core.render.HudCompositor
import com.sportcamhud.core.render.MapRenderer
import com.sportcamhud.core.gpmf.ChannelByteSource
import com.sportcamhud.core.gpmf.GpmfParser
import com.sportcamhud.core.telemetry.CameraTelemetry
import com.sportcamhud.core.telemetry.FrameData
import com.sportcamhud.core.telemetry.TelemetryDataset
import com.sportcamhud.core.telemetry.TelemetryTimeline
import com.sportcamhud.core.telemetry.TimeSync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class HudViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val layoutFile = File(app.filesDir, "layout.json")
    private val githubUpdater = GitHubUpdater(app)

    var interfaceMode by mutableStateOf(WindowLayoutPolicy.InterfaceMode.fromPreference(prefs.getString("interface_mode", null))); private set
    var desktopPanelFraction by mutableStateOf(prefs.getFloat("desktop_panel_fraction", WindowLayoutPolicy.DEFAULT_PANEL_FRACTION).coerceIn(0.10f, 0.65f)); private set

    fun changeInterfaceMode(mode: WindowLayoutPolicy.InterfaceMode) {
        interfaceMode = mode
        prefs.edit().putString("interface_mode", mode.name).apply()
    }

    fun resizeDesktopPanel(windowWidth: Float, deltaDp: Float) {
        desktopPanelFraction = WindowLayoutPolicy.resizePanel(windowWidth, desktopPanelFraction, deltaDp)
    }

    fun persistDesktopPanel() {
        prefs.edit().putFloat("desktop_panel_fraction", desktopPanelFraction).apply()
    }

    fun resetDesktopPanel() {
        desktopPanelFraction = WindowLayoutPolicy.DEFAULT_PANEL_FRACTION
        persistDesktopPanel()
    }

    val hudAssets = HudAssets(app)
    var fontNames by mutableStateOf(hudAssets.fontNames()); private set
    var iconNames by mutableStateOf(hudAssets.iconNames()); private set
    var assetRevision by mutableIntStateOf(0); private set
    var assetMessage by mutableStateOf(""); private set

    fun importHudAsset(uri: Uri, name: String, font: Boolean) {
        if (exporting) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (font) hudAssets.importFont(uri, name) else hudAssets.importIcon(uri, name)
                }
                fontNames = hudAssets.fontNames()
                iconNames = hudAssets.iconNames()
                assetRevision++
                previewCompositor.invalidate()
                assetMessage = "Zaimportowano: $name"
            } catch (e: Exception) {
                assetMessage = "Import nieudany: ${e.message}"
            }
        }
    }

    fun changeHudFont(name: String) {
        val g = kotlinx.serialization.json.JsonObject(layout.global + ("font" to kotlinx.serialization.json.JsonPrimitive(name)))
        layout = HudLayout(LinkedHashMap(layout.indicators), g, layout.extra)
        previewCompositor.invalidate()
        persistLayout(layout)
    }

    val player: ExoPlayer = ExoPlayer.Builder(app).build()
    private val mapKeyStore = MapKeyStore(app)
    var esriMapKey by mutableStateOf(mapKeyStore.load("esri")); private set
    var cartoMapKey by mutableStateOf(mapKeyStore.load("carto")); private set
    var mapKeyStatus by mutableStateOf(""); private set
    val tiles = TileCache(File(app.cacheDir, "tiles_v3"), esriMapKey, cartoMapKey)

    fun saveMapKeys(esri: String, carto: String) {
        if (exporting) return
        val e = esri.trim()
        val c = carto.trim()
        val savedEsri = mapKeyStore.save("esri", e)
        val savedCarto = mapKeyStore.save("carto", c)
        esriMapKey = mapKeyStore.load("esri")
        cartoMapKey = mapKeyStore.load("carto")
        tiles.changeKeys(esriMapKey, cartoMapKey)
        previewCompositor.invalidate()
        mapKeyStatus = if (savedEsri && savedCarto) "Zapisano klucze lokalnie. Sprawdź mapę w podglądzie."
            else "Nie udało się zapisać wszystkich kluczy w Android Keystore."
    }
    val previewCompositor = HudCompositor()

    val tokenStore = KeystoreTokenStore(app)
    val garminAuth = GarminAuthClient(tokenStore)
    private val garmin = GarminConnectProvider(garminAuth)
    private val remoteCache = FileRemoteTelemetryCache(File(app.filesDir, "garmin"))

    // ---- state ---------------------------------------------------------------
    var video by mutableStateOf<VideoInfo?>(null); private set
    var videos by mutableStateOf<List<VideoInfo>>(emptyList()); private set
    private val cameraCache = HashMap<Uri, Pair<CameraTelemetry?, String>>()
    private var cuts by mutableStateOf<Map<Uri,List<Pair<Long,Long>>>>(emptyMap())
    private var cutHistory by mutableStateOf<List<Map<Uri,List<Pair<Long,Long>>>>>(emptyList())
    var markA by mutableStateOf<Long?>(null); private set
    var markB by mutableStateOf<Long?>(null); private set
    val canUndoCut get() = cutHistory.isNotEmpty()
    val canCut get() = markA != null && markB != null &&
        kotlin.math.abs(markA!! - markB!!) >= 100L
    fun markCut(isA: Boolean, position: Long) {
        if (busy || exporting) return
        val t = position.coerceIn(0L,projectDurationMs)
        player.pause()
        if (isA) markA = t else markB = t
    }
    fun clearMarks() { markA = null; markB = null }
    fun cutSelected() {
        if (busy || exporting || !canCut) return
        val range = markA!! to markB!!
        var offset = 0L
        val next = cuts.toMutableMap()
        for (info in videos) {
            ProjectCuts.local(range,offset,info.durationMs)?.let {
                next[info.uri] = ProjectCuts.normalize(next[info.uri].orEmpty() + listOf(it), info.durationMs)
            }
            offset += info.durationMs
        }
        if (videos.sumOf { v -> ProjectCuts.kept(next[v.uri].orEmpty(),v.durationMs).sumOf { it.second-it.first } } == 0L) {
            status = "Nie można usunąć całego filmu."
            return
        }
        if (next != cuts) {
            val sourcePosition = projectPositionMs
            cutHistory = cutHistory + listOf(cuts)
            cuts = next
            rebuildPreviewPlaylist(sourcePosition)
            exportResult = null
        }
        clearMarks()
        status = "Wycięto zakres. Źródłowe MP4 pozostają bez zmian."
    }
    fun undoCut() {
        if (busy || exporting || cutHistory.isEmpty()) return
        val sourcePosition = projectPositionMs
        cuts = cutHistory.last()
        cutHistory = cutHistory.dropLast(1)
        rebuildPreviewPlaylist(sourcePosition)
        clearMarks()
        exportResult = null
    }
    fun resetCuts() {
        if (busy || exporting) return
        val sourcePosition = projectPositionMs
        if (cuts.isNotEmpty()) cutHistory = cutHistory + listOf(cuts)
        cuts = emptyMap()
        rebuildPreviewPlaylist(sourcePosition)
        clearMarks()
        exportResult = null
    }
    private fun keptFor(info: VideoInfo) = ProjectCuts.kept(cuts[info.uri].orEmpty(),info.durationMs)
    val projectCutRanges: List<Pair<Long,Long>> get() {
        var offset = 0L
        return videos.flatMap { info ->
            cuts[info.uri].orEmpty().map { (a,b) -> (offset+a) to (offset+b) }
                .also { offset += info.durationMs }
        }
    }

    var exportPreviewEnabled by mutableStateOf(prefs.getBoolean("export_preview_enabled", true)); private set
    var exportPreviewNotice by mutableStateOf(""); private set
    var exportPreviewBitmap by mutableStateOf<Bitmap?>(null); private set
    private var previewGeneration = 0L
    fun changeExportPreview(enabled: Boolean) {
        if (exporting) return
        exportPreviewEnabled = enabled
        prefs.edit().putBoolean("export_preview_enabled",enabled).apply()
    }

    private data class PreviewSegment(val info: VideoInfo, val start: Long, val end: Long, val sourceOffset: Long)
    private var previewSegments = emptyList<PreviewSegment>()
    private var changingPlaylist = false
    val projectDurationMs: Long get() = videos.sumOf { it.durationMs }
    val sourcePositionMs: Long get() = previewSegments.getOrNull(player.currentMediaItemIndex)?.let {
        (it.start + player.currentPosition.coerceAtLeast(0L)).coerceAtMost(it.end)
    } ?: 0L
    val projectPositionMs: Long get() = previewSegments.getOrNull(player.currentMediaItemIndex)?.let {
        it.sourceOffset + sourcePositionMs
    } ?: 0L

    private fun previewTarget(positionMs: Long): Pair<Int, Long>? = ProjectCuts.locateKept(
        previewSegments.map { (it.sourceOffset + it.start) to (it.sourceOffset + it.end) },
        positionMs.coerceIn(0L, projectDurationMs),
    )

    private fun rebuildPreviewPlaylist(sourcePosition: Long) {
        var offset = 0L
        previewSegments = videos.flatMap { info ->
            keptFor(info).map { (start, end) -> PreviewSegment(info, start, end, offset) }
                .also { offset += info.durationMs }
        }
        val (index, relative) = previewTarget(sourcePosition) ?: return
        changingPlaylist = true
        try {
            player.pause()
            val active = previewSegments[index].info
            if (video?.uri != active.uri) activateVideo(active)
            val items = previewSegments.map { segment ->
                val clipping = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(segment.start).apply {
                        if (segment.end < segment.info.durationMs) setEndPositionMs(segment.end)
                    }.build()
                MediaItem.Builder().setUri(segment.info.uri).setClippingConfiguration(clipping).build()
            }
            player.setMediaItems(items, index, relative)
            player.prepare()
        } finally { changingPlaylist = false }
    }

    fun seekProject(positionMs: Long) {
        if (busy || exporting || videos.isEmpty()) return
        val (index, relative) = previewTarget(positionMs) ?: return
        player.seekTo(index, relative)
    }

    val projectExportDurationMs: Long get() = videos.sumOf { info ->
        keptFor(info).sumOf { it.second - it.first }
    }
    val projectOutputVideo: VideoInfo? get() = videos.firstOrNull { keptFor(it).isNotEmpty() } ?: video

    private var manualFit = false
    private var telemetryRevision = 0L
    private var remoteJob: Job? = null
    var dataset by mutableStateOf<TelemetryDataset?>(null); private set
    /** GoPro GPMF telemetry embedded in the video (GPS, ISO, shutter, temperature, IMU). */
    var camera by mutableStateOf<CameraTelemetry?>(null); private set
    /** Shows whether the embedded GoPro metadata stream was found and decoded. */
    var cameraStatus by mutableStateOf("GPMF: nie sprawdzono"); private set
    var fitSummary by mutableStateOf<FitSummary?>(null); private set
    var telemetryName by mutableStateOf<String?>(null); private set
    var autoSync by mutableStateOf<TimeSync.Result?>(null); private set
    var manualOffsetMs by mutableLongStateOf(prefs.getLong("manual_offset_ms", 0L)); private set
    var layout by mutableStateOf(loadLayout()); private set
    var selectedKey by mutableStateOf<String?>(null)
    var status by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false); private set

    var garminConnected by mutableStateOf(garminAuth.isConnected()); private set
    var garminUser by mutableStateOf<String?>(prefs.getString("garmin_user", null)); private set
    var autoGarmin by mutableStateOf(prefs.getBoolean("auto_garmin", true)); private set
    var activityChoices by mutableStateOf<List<ActivityMatcher.Ranked>?>(null); private set
    private var activityDecision: CompletableDeferred<ActivityCandidate?>? = null

    var exporting by mutableStateOf(false); private set
    var exportProgress by mutableIntStateOf(0); private set
    var exportStats by mutableStateOf(ExportStats()); private set
    var selectedCodec by mutableStateOf(VideoCodec.fromPreference(prefs.getString("export_video_codec", null))); private set
    var benchmarkRunning by mutableStateOf(false); private set
    var benchmarkPhase by mutableStateOf(""); private set
    var benchmarkProfile by mutableStateOf(""); private set
    var benchmarkResults by mutableStateOf<List<BenchmarkResult>>(emptyList()); private set
    var exportResult by mutableStateOf<Uri?>(null); private set
    /** Shorter side of the rendered film in px; 0 keeps the original size. */
    var exportShortSide by mutableIntStateOf(prefs.getInt("export_short_side", 1080)); private set
    var exportBitrateMbps by mutableIntStateOf(ExportNaming.normalizeMbps(prefs.getInt("export_bitrate_mbps", 40))); private set

    fun changeExportBitrate(mbps: Int) {
        if (exporting) return
        exportBitrateMbps = ExportNaming.normalizeMbps(mbps)
        prefs.edit().putInt("export_bitrate_mbps", exportBitrateMbps).apply()
    }

    val projectExportFilename: String get() {
        val first = videos.firstOrNull() ?: video
        val start = first?.let { cameraCache[it.uri]?.first?.utcStartMs ?: it.creationTime }
            ?: dataset?.start ?: System.currentTimeMillis()
        val zone = dataset?.timezoneOffsetSec?.let { ZoneOffset.ofTotalSeconds(it) } ?: ZoneId.systemDefault()
        return ExportNaming.recordingFilename(start, zone)
    }
    /** Why the previous run of the app died, shown once on launch. */
    var crashReport by mutableStateOf(CrashLog.takeReport(app))
    private var exportJob: Job? = null

    /** Signed APK releases from github.com/malcerz/SportCamHUD-Android. */
    var autoUpdateChecks by mutableStateOf(prefs.getBoolean("github_auto_updates", true)); private set
    var checkingUpdate by mutableStateOf(false); private set
    var downloadingUpdate by mutableStateOf(false); private set
    var updateDownloadProgress by mutableIntStateOf(0); private set
    var updateAvailable by mutableStateOf<AvailableUpdate?>(null); private set
    var updateMessage by mutableStateOf<String?>(null); private set
    var downloadedUpdate by mutableStateOf<File?>(null); private set
    val currentVersionName: String get() = githubUpdater.installedVersionName
    val currentVersionCode: Long get() = githubUpdater.installedVersionCode

    init {
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (changingPlaylist || exporting) return
                val next = previewSegments.getOrNull(player.currentMediaItemIndex)?.info ?: return
                if (next.uri != video?.uri) {
                    activateVideo(next)
                }
            }
        })
        checkGitHubUpdate(manual = false)
    }

    fun changeAutoUpdateChecks(enabled: Boolean) {
        autoUpdateChecks = enabled
        prefs.edit().putBoolean("github_auto_updates", enabled).apply()
        if (enabled) checkGitHubUpdate(manual = false)
    }

    /** Automatic checks occur at most once per 12 h, do not block app launch. */
    fun checkGitHubUpdate(manual: Boolean = true) {
        if (checkingUpdate || downloadingUpdate) return
        val now = System.currentTimeMillis()
        if (!manual) {
            if (!autoUpdateChecks) return
            val last = prefs.getLong("github_update_last_check_ms", 0L)
            if (now - last in 0 until 12 * 60 * 60 * 1000L) return
        }
        checkingUpdate = true
        if (manual) updateMessage = "Sprawdzam GitHub Releases…"
        viewModelScope.launch {
            try {
                val newer = githubUpdater.checkForNewVersion()
                prefs.edit().putLong("github_update_last_check_ms", System.currentTimeMillis()).apply()
                if (newer?.versionCode != updateAvailable?.versionCode) {
                    // A previously downloaded APK may belong to a different release.
                    downloadedUpdate = null
                    updateDownloadProgress = 0
                }
                updateAvailable = newer
                if (newer == null && manual) {
                    updateMessage = "Masz najnowszą wersję: v$currentVersionName (build $currentVersionCode)."
                } else if (newer != null) {
                    updateMessage = "Dostępna aktualizacja v${newer.versionName} (build ${newer.versionCode})."
                }
            } catch (e: Exception) {
                if (manual) updateMessage = "Nie udało się sprawdzić aktualizacji: ${e.message}"
                else android.util.Log.w("SportCamHUD-Update", "Sprawdzenie aktualizacji nie powiodło się", e)
            } finally {
                checkingUpdate = false
            }
        }
    }

    fun dismissUpdate() {
        updateAvailable = null
    }

    fun downloadGitHubUpdate() {
        val offer = updateAvailable ?: return
        if (downloadingUpdate || checkingUpdate || exporting) return
        downloadingUpdate = true
        downloadedUpdate = null
        updateDownloadProgress = 0
        updateMessage = "Pobieranie podpisanego APK z GitHuba…"
        viewModelScope.launch {
            try {
                val file = githubUpdater.downloadVerified(offer) { progress ->
                    withContext(Dispatchers.Main) { updateDownloadProgress = progress }
                }
                downloadedUpdate = file
                updateMessage = "APK v${offer.versionName} pobrane. SHA-256 i podpis deweloperski są zgodne."
            } catch (e: Exception) {
                updateMessage = "Aktualizacja odrzucona: ${e.message}"
            } finally {
                downloadingUpdate = false
            }
        }
    }

    fun installGitHubUpdate() {
        val apk = downloadedUpdate ?: return
        try {
            when (githubUpdater.launchInstaller(apk)) {
                InstallLaunch.PERMISSION_REQUIRED ->
                    updateMessage = "Zezwól na instalowanie z tej aplikacji, wróć i naciśnij Zainstaluj."
                InstallLaunch.INSTALLER_OPENED -> {
                    updateMessage = "Zatwierdź aktualizację w systemowym instalatorze Androida."
                    updateAvailable = null
                }
            }
        } catch (e: Exception) {
            updateMessage = "Nie udało się uruchomić instalatora: ${e.message}"
        }
    }

    /** UTC of the first video frame: from the camera's GPS when present, else the MP4 date. */
    val videoStartUtc: Long? get() = camera?.utcStartMs ?: video?.creationTime

    /** Fields an indicator can be bound to (activity file + camera). */
    val availableFields: List<String>
        get() = ((dataset ?: timeline?.dataset)?.fields?.keys.orEmpty() + camera?.fields?.keys.orEmpty()).distinct().sorted()

    fun fieldLabel(field: String): String =
        CameraTelemetry.INFO[field]?.takeIf { camera?.has(field) == true }?.label
            ?: (dataset ?: timeline?.dataset)?.info(field)?.label ?: com.sportcamhud.core.telemetry.Fields.INFO[field]?.label ?: field

    /** Telemetry on the video clock (SmartSync + manual correction). */
    var timeline by mutableStateOf<TelemetryTimeline?>(null); private set

    // ---- GoPro Cloud ----------------------------------------------------------
    var goProAutoExport by mutableStateOf(prefs.getBoolean("gopro_auto_export", false)); private set
    var goProDownloading by mutableStateOf(false); private set
    private var goProJob: Job? = null

    fun changeGoProAutoExport(enabled: Boolean) {
        goProAutoExport = enabled
        prefs.edit().putBoolean("gopro_auto_export", enabled).apply()
    }

    fun cancelGoProDownload() { goProJob?.cancel() }

    fun downloadGoPro(token: String, items: List<GoProMedia>) {
        if (busy || exporting || items.isEmpty()) return
        val auto = goProAutoExport
        if (auto && !garminConnected) { status = "Połącz Garmin Connect."; return }
        busy = true
        goProDownloading = true
        goProJob = viewModelScope.launch {
            var downloaded: List<com.sportcamhud.app.gopro.DownloadedGoPro>? = null
            try {
                status = "Pobieranie oryginałów GoPro…"
                val root = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "GoProMedia")
                downloaded = withContext(Dispatchers.IO) {
                    GoProCloud.download(token, items, root) { msg ->
                        viewModelScope.launch(Dispatchers.Main) { if(goProDownloading) status = msg }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                status = "Przerwano pobieranie GoPro."
                throw e
            } catch (e: com.sportcamhud.app.gopro.GoProSessionExpired) {
                status = e.message
            } catch (e: IllegalStateException) {
                status = e.message ?: "Pobieranie GoPro nie powiodło się."
            } catch (_: Exception) {
                status = "Błąd pobierania GoPro. Sprawdź sieć i wolne miejsce."
            } finally { busy = false; goProDownloading = false; goProJob = null }
            downloaded?.let { files ->
                openVideos(files.map { it.uri }, cloudAutoExport = auto,
                    captureTimes = files.mapNotNull { f -> f.captureMs?.let { f.uri to it } }.toMap(), cloudImport = true)
            }
        }
    }

    private suspend fun prepareCloudAutoExport(): Boolean {
        if (!garminConnected) { status = "Brak połączenia Garmin Connect. Filmy są w projekcie."; return false }
        val clips = videos.map { info ->
            val start = cameraCache[info.uri]?.first?.utcStartMs ?: info.creationTime
                ?: run { status = "Brak daty nagrania: ${info.name}. Wczytaj FIT ręcznie."; return false }
            CloudActivityMatcher.Clip(start, start+info.durationMs)
        }
        if (clips.isEmpty()) return false
        status = "Garmin Connect: dopasowywanie FIT do wszystkich filmów…"
        val revision = ++telemetryRevision
        val fit = withContext(Dispatchers.IO) {
            val candidates = garmin.listActivities(clips.minOf { it.start } - 7200000L, clips.maxOf { it.end } + 7200000L)
            val best = CloudActivityMatcher.best(candidates, clips) ?: return@withContext null
            val bytes = garmin.downloadFit(best.activityId)
            val summary = FitReader.summary(bytes)
            // Confirm actual FIT time coverage, not just the remote activity metadata.
            if (clips.any { clip ->
                val overlap = (minOf(summary.end+10000L,clip.end)-maxOf(summary.start-10000L,clip.start)).coerceAtLeast(0L)
                overlap.toDouble()/(clip.end-clip.start) < 0.9
            }) return@withContext null
            best to bytes
        }
        if (fit == null) {
            status = "Brak jednoznacznego FIT dla wszystkich filmów. Wybierz aktywność ręcznie; eksport nie został uruchomiony."
            return false
        }
        loadFitBytes(fit.second, "Garmin Connect ${fit.first.name}", revision, local = false)
        if (revision != telemetryRevision || dataset == null) return false
        // Saved startup HUD is the user's default; do not overwrite it with factory defaults.
        layout = loadLayout()
        previewCompositor.invalidate()
        status = "GoPro + Garmin FIT gotowe. Rozpoczynam automatyczny eksport."
        return true
    }

    // ---- video -----------------------------------------------------------------
    fun openVideo(uri: Uri) = openVideos(listOf(uri))

    /** A project owns multiple source MP4s, but each retains its own GPMF clock and trim. */
    fun openVideos(uris: List<Uri>, append: Boolean = false, cloudAutoExport: Boolean = false,
                   captureTimes: Map<Uri, Long> = emptyMap(), cloudImport: Boolean = false) {
        if (uris.isEmpty() || busy || exporting) return
        player.pause()
        busy = true
        viewModelScope.launch {
            var autoReady = false
            try {
                val infos = withContext(Dispatchers.IO) {
                    uris.distinct().mapNotNull { uri ->
                        try {
                            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                            VideoInfo.probe(ctx, uri).let { info ->
                                if (info.creationTime == null && captureTimes[uri] != null) info.copy(creationTime = captureTimes[uri]) else info
                            }.takeIf { it.durationMs > 0L }
                        } catch (e: Exception) {
                            Log.w("SportCamHUD", "Nie udało się otworzyć $uri", e)
                            null
                        }
                    }
                }
                if (infos.isEmpty()) { status = "Nie udało się otworzyć żadnego filmu."; return@launch }
                if (!append) {
                    cameraCache.clear()
                    cuts = emptyMap()
                    cutHistory = emptyList()
                    if (!manualFit || cloudImport) clearTelemetry()
                }
                clearMarks()
                cutHistory = emptyList()
                val newVideos = ((if (append) videos else emptyList()) + infos)
                    .distinctBy { it.uri }
                    .sortedWith(compareBy<VideoInfo> { it.creationTime ?: Long.MAX_VALUE }.thenBy { it.name })
                // Pre-read each camera stream before starting playback, so crossing a
                // file boundary never shows the previous file's camera telemetry.
                val missing = newVideos.filter { it.uri !in cameraCache }
                for ((i, info) in missing.withIndex()) {
                    status = "Odczyt GPMF ${i + 1}/${missing.size}: ${info.name}"
                    cameraCache[info.uri] = withContext(Dispatchers.IO) { readCameraTelemetry(info.uri) }
                }
                val activeUri = video?.uri
                val localPosition = sourcePositionMs
                val next = if (append) newVideos.firstOrNull { it.uri == activeUri } ?: newVideos.first() else newVideos.first()
                val resumePosition = newVideos.takeWhile { it.uri != next.uri }.sumOf { it.durationMs } +
                    if (append && activeUri == next.uri) localPosition else 0L
                videos = newVideos
                activateVideo(next)
                rebuildPreviewPlaylist(resumePosition)
                status = "Wczytano ${videos.size} filmów do jednego projektu."
                if (infos.size < uris.distinct().size) status += " Nie wszystkie pliki udało się odczytać."
                else if (cloudAutoExport) autoReady = prepareCloudAutoExport()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Nie udało się przygotować projektu: ${e.message}"
            } finally { busy = false }
            if (autoReady) startExport()
            else if (!cloudAutoExport && dataset == null && autoGarmin && garminConnected) fetchFromGarmin()
        }
    }

    private fun activateVideo(info: VideoInfo) {
        val (cameraData, diagnostic) = cameraCache[info.uri]
            ?: (null to "GPMF: brak danych")
        camera = cameraData
        cameraStatus = diagnostic
        video = info
        exportResult = null
        previewCompositor.invalidate()
        rebuildTimeline()
    }

    fun selectVideo(info: VideoInfo) {
        if (busy || exporting || info !in videos) return
        val index = previewSegments.indexOfFirst { it.info.uri == info.uri }
        if (index < 0) { status = "Ten klip został w całości wycięty."; return }
        player.seekTo(index, 0L)
    }

    /** Parse the GoPro gpmd track using seekable file descriptors; report failures explicitly. */
    private fun readCameraTelemetry(uri: Uri): Pair<CameraTelemetry?, String> = try {
        val cam = ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            java.io.FileInputStream(pfd.fileDescriptor).use { input ->
                GpmfParser.read(ChannelByteSource(input.channel))
            }
        }
        if (cam == null) {
            null to "GPMF: nie znaleziono obsługiwanej ścieżki gpmd (lub brak próbek)."
        } else {
            val streams = buildList {
                if (cam.hasGps) add("GPS ${cam.gps.size} próbek")
                if (cam.iso != null) add("ISO")
                if (cam.exposure != null) add("migawka")
                if (cam.cameraTemp != null) add("temperatura")
                if (cam.hasImu) add("ACCL/GYRO")
            }
            cam to "GPMF: odczytano ${streams.joinToString(", ")}" +
                (cam.deviceName?.let { " ($it)" } ?: "")
        }
    } catch (e: Exception) {
        Log.w("SportCamHUD-GPMF", "Nie udało się odczytać GPMF: $uri", e)
        null to "GPMF: błąd odczytu ${e.javaClass.simpleName}: ${e.message ?: "nieznany"}"
    }

    private fun describeCamera(c: CameraTelemetry): String {
        val parts = buildList {
            if (c.hasGps) add("GPS")
            if (c.iso != null) add("ISO")
            if (c.exposure != null) add("migawka")
            if (c.cameraTemp != null) add("temperatura")
            if (c.hasImu) add("przechył")
        }
        return "Telemetria GoPro: ${parts.joinToString(", ")}."
    }

    // ---- telemetry -------------------------------------------------------------
    fun openFit(uri: Uri) {
        if (exporting || (busy && remoteJob?.isActive != true)) return
        // Explicit local FIT always wins over a pending Garmin response.
        val revision = ++telemetryRevision
        remoteJob?.cancel()
        remoteJob = null
        busy = true
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Brak dostępu do pliku")
                }
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "aktywność.fit"
                loadFitBytes(bytes, name, revision, local = true)
            } catch (e: Exception) {
                status = "Nie udało się wczytać pliku FIT: ${e.message}"
            } finally {
                if (revision == telemetryRevision) busy = false
            }
        }
    }

    private suspend fun loadFitBytes(bytes: ByteArray, name: String, revision: Long, local: Boolean) {
        val (ds, summary) = withContext(Dispatchers.Default) { FitReader.read(bytes) to FitReader.summary(bytes) }
        if (revision != telemetryRevision) return
        manualFit = local
        dataset = ds
        fitSummary = summary
        telemetryName = name
        previewCompositor.invalidate()
        rebuildTimeline()
        val fields = summary.availableFields.size
        status = "Wczytano $name: ${summary.recordCount} rekordów, $fields strumieni danych."
    }

    fun clearTelemetry() {
        telemetryRevision++
        remoteJob?.cancel()
        remoteJob = null
        manualFit = false
        dataset = null
        fitSummary = null
        telemetryName = null
        autoSync = null
        previewCompositor.invalidate()
        rebuildTimeline()
    }

    fun setManualOffset(ms: Long) {
        manualOffsetMs = ms
        prefs.edit().putLong("manual_offset_ms", ms).apply()
        previewCompositor.invalidate()
        rebuildTimeline()
    }

    private fun rebuildTimeline() {
        val v = video
        if (v == null) {
            autoSync = null
            timeline = null
            return
        }
        val (tl, sync) = buildTimeline(v, camera)
        autoSync = sync
        timeline = tl
    }

    // Same synchronization algorithm as the single-file path, applied to each source.
    private fun buildTimeline(v: VideoInfo, cam: CameraTelemetry?): Pair<TelemetryTimeline, TimeSync.Result?> {
        val start = cam?.utcStartMs ?: v.creationTime
        val ds = dataset
        if (ds == null || ds.start == null) {
            val camDs = if (cam != null && start != null) cam.toDataset(start) else null
            return TelemetryTimeline(camDs, start ?: System.currentTimeMillis(), v.durationMs, camera = cam) to null
        }
        val camTrack = cam?.utcStartMs?.let { s0 -> cam.relativeTrack().map { it.copy(time = it.time + s0) } }.orEmpty()
        val sync = TimeSync.smartOffset(ds.start!!, ds.end!!, start, ds.track, camTrack)
        val shifted = ds.shifted(sync.offsetMs + manualOffsetMs)
        val videoStart = start ?: ds.start!!
        val gopro = cam?.takeIf { it.hasGps }?.toDataset(videoStart)
        val effective = if (gopro == null) shifted else TelemetryDataset(
            fields = gopro.fields + shifted.fields,
            track = shifted.track.ifEmpty { gopro.track },
            activeTime = shifted.activeTime,
            timezoneOffsetSec = shifted.timezoneOffsetSec,
            fieldInfo = gopro.fieldInfo + shifted.fieldInfo,
            sourceName = "fit+gpmf",
        )
        return TelemetryTimeline(effective, videoStart, v.durationMs, camera = cam) to sync
    }

    private var scopedSource: TelemetryTimeline? = null
    private var scopedTimeline: TelemetryTimeline? = null
    fun frameAt(positionMs: Long): FrameData? {
        val source = timeline ?: return null
        if (source !== scopedSource) {
            scopedTimeline = source.forClip(0L,source.videoDurationMs)
            scopedSource = source
            previewCompositor.invalidate()
        }
        return scopedTimeline?.frameAt(positionMs)
    }

    // ---- Garmin Connect ----------------------------------------------------------
    fun onGarminLoginFinished(ok: Boolean, message: String) {
        garminConnected = ok && garminAuth.isConnected()
        if (ok) {
            garminUser = message
            prefs.edit().putString("garmin_user", message).apply()
            status = "Połączono z Garmin Connect jako $message."
        } else {
            status = message
        }
    }

    fun garminLogout() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { garminAuth.logout() }
            withContext(Dispatchers.Main) {
                garminConnected = false
                garminUser = null
                prefs.edit().remove("garmin_user").apply()
                status = "Wylogowano z Garmin Connect."
            }
        }
    }

    fun testGarmin() {
        viewModelScope.launch {
            busy = true
            val (ok, msg) = withContext(Dispatchers.IO) { garmin.testConnection() }
            busy = false
            garminConnected = garminAuth.isConnected()
            status = if (ok) "Garmin Connect działa — zalogowano jako $msg." else msg
        }
    }

    fun changeAutoGarmin(value: Boolean) {
        autoGarmin = value
        prefs.edit().putBoolean("auto_garmin", value).apply()
    }

    /** Finds the activity recorded during the video and downloads its FIT. */
    fun fetchFromGarmin() {
        if (busy || exporting) return
        if (manualFit) {
            status = "Ręczny FIT ma pierwszeństwo. Usuń go, aby pobrać aktywność z Garmin Connect."
            return
        }
        val v = video ?: run { status = "Najpierw wybierz film."; return }
        val start = videoStartUtc ?: run {
            status = "Film nie ma zapisanej daty nagrania — wskaż plik FIT ręcznie."
            return
        }
        val revision = ++telemetryRevision
        busy = true
        remoteJob = viewModelScope.launch {
            try {
                val resolver = RemoteActivityResolver(garmin, remoteCache)
                val file = withContext(Dispatchers.IO) {
                    resolver.resolve(
                        videoKey = v.cacheKey,
                        videoStart = start,
                        videoEnd = start + v.durationMs,
                        onStatus = { _, msg -> viewModelScope.launch(Dispatchers.Main) { if (revision == telemetryRevision) status = msg } },
                        select = { ranked -> withContext(Dispatchers.Main) { askForActivity(ranked) } },
                    )
                }
                if (file != null) {
                    val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                    if (video?.uri == v.uri) loadFitBytes(bytes, "Garmin Connect ${file.nameWithoutExtension}", revision, local = false)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (revision == telemetryRevision) status = "Garmin Connect: ${e.message}"
            } finally {
                if (revision == telemetryRevision) { busy = false; remoteJob = null }
            }
        }
    }

    private suspend fun askForActivity(ranked: List<ActivityMatcher.Ranked>): ActivityCandidate? {
        val d = CompletableDeferred<ActivityCandidate?>()
        activityDecision = d
        activityChoices = ranked
        return try {
            d.await()
        } finally {
            activityChoices = null
            activityDecision = null
        }
    }

    fun chooseActivity(candidate: ActivityCandidate?) {
        activityDecision?.complete(candidate)
    }

    // ---- layout ---------------------------------------------------------------
    /** Keep the Windows def_layout.json schema and indicator set intact in both directions. */
    private fun windowsDefaultLayout(): HudLayout = ctx.assets.open("def_layout.json").bufferedReader().use {
        HudLayout.fromJson(it.readText())
    }

    private fun loadLayout(): HudLayout = try {
        if (layoutFile.isFile) HudLayout.fromJson(layoutFile.readText()) else windowsDefaultLayout()
    } catch (_: Exception) {
        DefaultLayout.create()
    }

    private fun persistLayout(l: HudLayout) {
        viewModelScope.launch(Dispatchers.IO) { runCatching { layoutFile.writeText(l.toJson()) } }
    }

    /** [persist] = false while dragging on the preview; call [persistNow] when the gesture ends. */
    fun updateIndicator(cfg: IndicatorConfig, persist: Boolean = true) {
        layout = layout.replace(cfg)
        previewCompositor.invalidate()
        if (persist) persistLayout(layout)
    }

    fun persistNow() = persistLayout(layout)

    fun removeIndicator(key: String) {
        layout = layout.remove(key)
        if (selectedKey == key) selectedKey = null
        persistLayout(layout)
    }

    fun addIndicator(field: String) {
        val label = fieldLabel(field)
        val cfg = DefaultLayout.newIndicatorFor(field, label, layout.indicators.keys)
        updateIndicator(cfg)
        selectedKey = cfg.key
    }

    fun resetLayout() {
        layout = runCatching { windowsDefaultLayout() }.getOrElse { DefaultLayout.create() }
        previewCompositor.invalidate()
        persistLayout(layout)
    }

    fun importLayout(uri: Uri) {
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }
                    ?: error("Brak dostępu do pliku")
                layout = HudLayout.fromJson(text)
                previewCompositor.invalidate()
                persistLayout(layout)
                status = "Wczytano preset wskaźników."
            } catch (e: Exception) {
                status = "Nieprawidłowy preset: ${e.message}"
            }
        }
    }

    fun exportLayout(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(layout.toJson().toByteArray()) } }.isSuccess
            withContext(Dispatchers.Main) { status = if (ok) "Zapisano preset wskaźników." else "Nie udało się zapisać presetu." }
        }
    }

    fun setTextOutline(value: Int) {
        val g = kotlinx.serialization.json.JsonObject(layout.global + ("text_outline" to kotlinx.serialization.json.JsonPrimitive(value)))
        layout = HudLayout(LinkedHashMap(layout.indicators), g, layout.extra)
        persistLayout(layout)
    }

    // ---- export ---------------------------------------------------------------
    fun changeVideoCodec(codec: VideoCodec) {
        if (exporting) return
        selectedCodec = codec
        prefs.edit().putString("export_video_codec", codec.name).apply()
    }

    fun changeExportShortSide(px: Int) {
        exportShortSide = px
        prefs.edit().putInt("export_short_side", px).apply()
    }

    /** Output size for the chosen resolution (never upscaled, even dimensions). */
    fun exportSize(v: VideoInfo): Pair<Int, Int> {
        val short = minOf(v.displayWidth, v.displayHeight)
        if (exportShortSide <= 0 || short <= exportShortSide) return v.displayWidth to v.displayHeight
        val f = exportShortSide.toDouble() / short
        fun even(x: Double) = (Math.round(x / 2.0) * 2).toInt()
        return even(v.displayWidth * f) to even(v.displayHeight * f)
    }

    /** A fresh bitmap and compositor for each Transformer attempt or benchmark stage. */
    private fun overlayFactory(
        clipStart: Long, exportLayout: HudLayout, tl: TelemetryTimeline?,
        normalizePts: Boolean = false,
    ): (mode: BenchmarkMode, onFrame: () -> Unit) -> HudOverlay = { mode, onFrame ->
        // Each stream in a composition may receive a non-zero composition timestamp.
        // Capture the first timestamp separately for each freshly created item effect.
        var firstPtsUs: Long? = null
        val compositor = HudCompositor()
        var hudCanvas: AndroidHudCanvas? = null
        val exportTiles = tiles.exportSource()
        HudOverlay(log = CrashLog::step, onFrame = onFrame) { canvas, w, h, ptsUs ->
            // Empty overlay still allocates/clears/uploads the identical bitmap
            // and runs OverlayEffect; only the indicators are omitted.
            if (mode == BenchmarkMode.FULL_OVERLAY) {
                val c = hudCanvas?.also { it.reset(canvas) }
                    ?: AndroidHudCanvas(canvas, w, h, hudAssets).also { hudCanvas = it }
                if (firstPtsUs == null) firstPtsUs = ptsUs
                val relativeUs = if (normalizePts) ptsUs - (firstPtsUs ?: ptsUs) else ptsUs
                val posMs = clipStart + relativeUs.coerceAtLeast(0L) / 1000
                compositor.render(c, w, h, exportLayout, tl?.frameAt(posMs), exportTiles)
            }
        }
    }

    fun startExport() {
        val v = video ?: return
        if (exporting || busy) return
        val sources = videos.ifEmpty { listOf(v) }
        val trimsSnapshot = sources.flatMap { info -> keptFor(info).map { info to it } }
        if (trimsSnapshot.isEmpty()) { status = "Wybierz niepusty fragment filmu."; return }
        val codec = selectedCodec
        val bitrateMbps = exportBitrateMbps
        // The first included source determines the common output canvas.
        val (outW, outH) = exportSize(trimsSnapshot.first().first)
        try {
            DeviceVideoCodecs.requireSupported(codec, outW, outH)
        } catch (e: IllegalArgumentException) {
            status = e.message
            return
        }
        exportPreviewBitmap = null
        val generation = ++previewGeneration
        exportPreviewNotice = ""
        exporting = true
        exportProgress = 0
        exportStats = ExportStats()
        exportResult = null
        player.pause()
        val resumeAt = player.currentPosition
        val resumeIndex = player.currentMediaItemIndex
        player.stop()
        val exportLayout = layout
        val outputFilename = projectExportFilename
        CrashLog.exportStarted()
        CrashLog.step("Projekt: ${trimsSnapshot.size} MP4, ${outW}x$outH, ${codec.label}")
        exportJob = viewModelScope.launch {
            try {
                val exporter = VideoExporter(ctx)
                val segments = ArrayList<VideoExporter.Segment>()
                val probes = ArrayList<VideoExporter.SourceInfo>()
                val renderTimelines = HashMap<Uri, TelemetryTimeline>()
                for ((info, trim) in trimsSnapshot) {
                    val (start, end) = trim
                    val tl = renderTimelines.getOrPut(info.uri) {
                        val cam = cameraCache[info.uri]?.first
                        buildTimeline(info, cam).first.forClip(0L, info.durationMs)
                    }
                    if (probes.size == 0 || info.uri !in segments.map { it.input }) {
                        probes += withContext(Dispatchers.IO) { exporter.probe(info.uri) }
                    }
                    segments += VideoExporter.Segment(
                        info.uri, start, end.takeIf { it < info.durationMs },
                        overlayFactory(start, exportLayout, tl, normalizePts = trimsSnapshot.size > 1),
                    )
                }
                val source = probes.first().copy(hdr = probes.any { it.hdr })
                val plans = exporter.plans(source, outW, outH)
                status = "Renderowanie ${segments.size} klipów do jednego MP4…"
                val previewCallback: ((Bitmap) -> Unit)? = if (exportPreviewEnabled) { bitmap ->
                    viewModelScope.launch {
                        if (exporting && generation == previewGeneration && exportPreviewNotice.isEmpty()) {
                            exportPreviewBitmap = bitmap
                        }
                    }
                } else null
                exportResult = exporter.exportProject(segments, outputFilename, plans, codec, bitrateMbps,
                    CrashLog::step, { exportProgress = it }, { exportStats = it },
                    preview = previewCallback, onPreviewFailed = {
                        viewModelScope.launch {
                            if (generation == previewGeneration) {
                                exportPreviewBitmap = null
                                exportPreviewNotice = "Podgląd niedostępny — eksport bez podglądu."
                            }
                        }
                    })
                status = "Gotowe! Jeden film zapisano w Filmy/SportCamHUD."
                CrashLog.exportFinished("zapisano")
            } catch (e: kotlinx.coroutines.CancellationException) {
                status = "Przerwano renderowanie."
                CrashLog.exportFinished("przerwano")
            } catch (e: Throwable) {
                status = e.message ?: "Renderowanie nie powiodło się: $e"
                CrashLog.exportFinished("błąd: $e")
            } finally {
                ++previewGeneration
                exportPreviewBitmap = null
                exporting = false
                player.prepare()
                player.seekTo(resumeIndex, resumeAt)
            }
        }
    }

    /**
     * Three identical 12-second video-only clips, sequentially, with one codec
     * and resolution. No temp MP4 is ever sent to the gallery.
     */
    fun startBenchmark() {
        val v = video ?: return
        if (exporting || busy) return
        val codec = selectedCodec
        val bitrateMbps = exportBitrateMbps
        val (outW, outH) = exportSize(v)
        try {
            DeviceVideoCodecs.requireSupported(codec, outW, outH)
        } catch (e: IllegalArgumentException) {
            status = e.message
            return
        }
        val kept = keptFor(v).firstOrNull()
        if (kept == null) { status = "Aktywny klip został wycięty."; return }
        val start = kept.first
        val end = minOf(kept.second, start + 12_000L)
        if (end - start < 2_000L) {
            status = "Benchmark wymaga co najmniej 2 sekund nagrania od początku wybranego fragmentu."
            return
        }
        exporting = true
        benchmarkRunning = true
        exportPreviewNotice = ""
        benchmarkResults = emptyList()
        benchmarkProfile = "${codec.label}, ${outW}×$outH, $bitrateMbps Mbps, fragment ${end - start} ms"
        benchmarkPhase = "Przygotowanie…"
        exportResult = null // Benchmark must not masquerade as an ordinary exported movie.
        exportStats = ExportStats()
        exportProgress = 0
        player.pause()
        val resumeAt = player.currentPosition
        val resumeIndex = player.currentMediaItemIndex
        player.stop()
        val snapshot = layout
        val tl = timeline?.forClip(start, end)
        CrashLog.exportStarted()
        CrashLog.step("Benchmark: 3 x ${end - start} ms, ${outW}x$outH, ${codec.label}")
        exportJob = viewModelScope.launch {
            try {
                val exporter = VideoExporter(ctx)
                val src = withContext(Dispatchers.IO) { exporter.probe(v.uri) }
                val plan = exporter.plans(src, outW, outH).first()
                val overlays = overlayFactory(start, snapshot, tl)
                for ((i, mode) in BenchmarkMode.values().withIndex()) {
                    benchmarkPhase = "${i + 1}/3 — ${mode.title}"
                    exportProgress = 0
                    exportStats = ExportStats()
                    status = "Benchmark: ${mode.title}"
                    val result = try {
                        exporter.benchmarkStep(
                            v.uri, start, end, overlays, plan, codec, bitrateMbps, mode,
                            CrashLog::step,
                            { exportProgress = it }, { exportStats = it },
                        )
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        BenchmarkResult(mode, 0L, 0L, 0.0, false,
                            "Błąd: ${e.message ?: e.javaClass.simpleName}")
                    }
                    benchmarkResults = benchmarkResults + result
                    CrashLog.step("${mode.title}: ${if (result.valid) "%.1f FPS".format(result.fps) else result.detail}; ${result.elapsedMs}ms")
                }
                status = "Benchmark ukończony. Wyniki trzech pomiarów poniżej."
                CrashLog.exportFinished("benchmark: zakończony")
            } catch (e: kotlinx.coroutines.CancellationException) {
                status = "Benchmark przerwany. Zachowano zakończone pomiary."
                CrashLog.exportFinished("benchmark: przerwany")
            } catch (e: Throwable) {
                status = "Błąd benchmarku: ${e.message ?: e.javaClass.simpleName}"
                CrashLog.exportFinished("benchmark: błąd ${e.javaClass.simpleName}")
            } finally {
                benchmarkRunning = false
                benchmarkPhase = ""
                exporting = false
                player.prepare()
                player.seekTo(resumeIndex, resumeAt)
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }
}
