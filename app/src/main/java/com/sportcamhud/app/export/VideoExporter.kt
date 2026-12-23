package com.sportcamhud.app.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.TransformationRequest
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.VideoEncoderSettings
import com.sportcamhud.core.export.ExportNaming
import androidx.media3.common.Effect
import androidx.media3.effect.TextureOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.concurrent.atomic.AtomicLong

/** Live export telemetry. FPS counts frames that passed through the HUD compositor. */
data class ExportStats(
    val fps: Double = 0.0,
    val averageFps: Double = 0.0,
    val frames: Long = 0L,
    val elapsedSeconds: Long = 0L,
    val remainingSeconds: Long? = null,
    val progressPercent: Int = 0,
    val energy: EnergyStats = EnergyStats(),
)

class ExportFailed(message: String) : Exception(message)

/** Each benchmark mode uses the SAME video input, resolution, encoder and clip. */
enum class BenchmarkMode(val title: String) {
    CODEC_ONLY("1. Kodek bez HUD"),
    EMPTY_OVERLAY("2. Pusta nakładka GL"),
    FULL_OVERLAY("3. Pełny HUD"),
}

data class BenchmarkResult(
    val mode: BenchmarkMode,
    val frames: Long,
    val elapsedMs: Long,
    val fps: Double,
    val valid: Boolean,
    val detail: String,
    val energy: EnergyStats = EnergyStats(),
)


/**
 * Renders the HUD into the video with Media3 Transformer (replaces the FFmpeg pipeline
 * of the Windows app). Audio is passed through; video is re-encoded with the overlay.
 */
@OptIn(UnstableApi::class)
class VideoExporter(private val context: Context) {

    /** One source segment in a sequential project; its HUD is bound to its own telemetry. */
    data class Segment(
        val input: Uri,
        val startMs: Long,
        val endMs: Long?,
        val overlayFactory: (mode: BenchmarkMode, onFrame: () -> Unit) -> HudOverlay,
    )

    /** Output size and HDR handling for one render attempt. */
    data class Plan(val width: Int, val height: Int, val hdrMode: Int, val label: String)

    private data class RenderRun(
        val result: ExportResult,
        val elapsedMs: Long,
        val hudFrames: Long,
        val energy: EnergyStats,
    )

    /** What the exporter needs to know about the source video track. */
    data class SourceInfo(val mime: String?, val hdr: Boolean, val profile: Int?, val describe: String)

    /** Reads codec and colour info of the first video track (HDR GoPro footage needs tone mapping). */
    fun probe(input: Uri): SourceInfo = try {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, input, null)
            val fmt = (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            if (fmt == null) {
                SourceInfo(null, false, null, "brak ścieżki wideo?")
            } else {
                fun int(key: String) = if (fmt.containsKey(key)) fmt.getInteger(key) else null
                val transfer = int(MediaFormat.KEY_COLOR_TRANSFER)
                val hdr = transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG
                SourceInfo(
                    fmt.getString(MediaFormat.KEY_MIME), hdr, int(MediaFormat.KEY_PROFILE),
                    "${fmt.getString(MediaFormat.KEY_MIME)} ${int(MediaFormat.KEY_WIDTH)}x${int(MediaFormat.KEY_HEIGHT)} " +
                        "profil=${int(MediaFormat.KEY_PROFILE)} transfer=$transfer standard=${int(MediaFormat.KEY_COLOR_STANDARD)} " +
                        "fps=${if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) fmt.getNumber(MediaFormat.KEY_FRAME_RATE) else "?"}",
                )
            }
        } finally {
            ex.release()
        }
    } catch (e: Exception) {
        SourceInfo(null, false, null, "nie udało się odczytać formatu: ${e.message}")
    }

    /**
     * Attempts from the preferred one to the safest: HDR is tone-mapped by the hardware codec
     * first (Android 12+) and by OpenGL next, then everything is retried at 720p.
     */
    fun plans(source: SourceInfo, width: Int, height: Int): List<Plan> {
        val modes = if (source.hdr) {
            listOfNotNull(
                Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC.takeIf { Build.VERSION.SDK_INT >= 31 },
                Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL,
            )
        } else {
            listOf(Composition.HDR_MODE_KEEP_HDR)
        }
        fun modeName(m: Int) = when (m) {
            Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC -> "HDR→SDR kodek"
            Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL -> "HDR→SDR OpenGL"
            else -> "SDR"
        }
        val out = modes.map { Plan(width, height, it, "${width}x$height ${modeName(it)}") }.toMutableList()
        val short = minOf(width, height)
        if (short > 720) {
            val f = 720.0 / short
            val w = even(width * f)
            val h = even(height * f)
            out += Plan(w, h, modes.last(), "${w}x$h ${modeName(modes.last())}")
        }
        return out
    }

    private fun even(v: Double) = (Math.round(v / 2.0) * 2).toInt().coerceAtLeast(2)

    /**
     * Must be called from the main thread (Transformer needs a Looper thread).
     * Tries each of [plans] in turn until one renders.
     * @return the content Uri of the saved film in Movies/SportCamHUD.
     */
    suspend fun export(
        input: Uri,
        clipStartMs: Long,
        clipEndMs: Long?,
        overlayFactory: (mode: BenchmarkMode, onFrame: () -> Unit) -> HudOverlay,
        outputName: String,
        plans: List<Plan>,
        codec: VideoCodec,
        bitrateMbps: Int,
        log: (String) -> Unit,
        onProgress: (Int) -> Unit,
        onStats: (ExportStats) -> Unit,
    ): Uri = exportProject(listOf(Segment(input, clipStartMs, clipEndMs, overlayFactory)),
        outputName, plans, codec, bitrateMbps, log, onProgress, onStats)

    /** One Transformer composition, one output encoder and one final MP4. */
    suspend fun exportProject(
        segments: List<Segment>,
        outputName: String,
        plans: List<Plan>,
        codec: VideoCodec,
        bitrateMbps: Int,
        log: (String) -> Unit,
        onProgress: (Int) -> Unit,
        onStats: (ExportStats) -> Unit,
        preview: ((Bitmap) -> Unit)? = null,
        onPreviewFailed: () -> Unit = {},
    ): Uri {
        require(segments.isNotEmpty() && plans.isNotEmpty())
        val out = File(context.cacheDir, "export_${System.currentTimeMillis()}.mp4")
        val errors = mutableListOf<String>()
        var livePreview = preview
        try {
            for ((i, plan) in plans.withIndex()) {
                log("próba ${i + 1}/${plans.size}: ${plan.label}, wyjście ${codec.label}")
                onProgress(0)
                onStats(ExportStats())
                try {
                    // A failed Transformer may have released the previous overlay's GL texture.
                    // Give every attempt its own bitmap, compositor and GL lifetime.
                    try {
                        renderProject(segments, plan, codec, bitrateMbps,
                            BenchmarkMode.FULL_OVERLAY, benchmark = false, out, log, onProgress, onStats, livePreview, onPreviewFailed)
                    } catch (e: ExportFailed) {
                        if (livePreview == null) throw e
                        // Media3's GPU debug surface is optional. Retry the SAME output
                        // profile without it, before considering resolution/HDR fallbacks.
                        log("Próba z podglądem nie powiodła się: ${e.message}; ponawiam bez podglądu")
                        livePreview = null
                        onPreviewFailed()
                        out.delete()
                        onProgress(0)
                        onStats(ExportStats())
                        renderProject(segments, plan, codec, bitrateMbps,
                            BenchmarkMode.FULL_OVERLAY, benchmark = false, out, log, onProgress, onStats)
                    }
                    log("render OK: ${plan.label}")
                    errors.clear()
                    break
                } catch (e: ExportFailed) {
                    log("błąd: ${e.message}")
                    errors += "${plan.label}: ${e.message}"
                    out.delete()
                }
            }
            if (errors.isNotEmpty()) throw ExportFailed(errors.joinToString("\n\n"))
            onProgress(100)
            return withContext(Dispatchers.IO) { saveToMovies(out, outputName) }
        } finally {
            out.delete()
        }
    }

    /**
     * Run exactly one bench stage without writing anything to the gallery. The temp MP4
     * is always removed, even after cancellation. No 720p retry or codec substitution:
     * all three stages must measure the same conditions.
     */
    suspend fun benchmarkStep(
        input: Uri,
        clipStartMs: Long,
        clipEndMs: Long,
        overlayFactory: (mode: BenchmarkMode, onFrame: () -> Unit) -> HudOverlay,
        plan: Plan,
        codec: VideoCodec,
        bitrateMbps: Int,
        mode: BenchmarkMode,
        log: (String) -> Unit,
        onProgress: (Int) -> Unit,
        onStats: (ExportStats) -> Unit,
    ): BenchmarkResult {
        val temp = File(context.cacheDir, "bench_${SystemClock.elapsedRealtimeNanos()}_${mode.name}.mp4")
        return try {
            val run = render(input, clipStartMs, clipEndMs, overlayFactory, plan, codec, bitrateMbps,
                mode, benchmark = true, temp, log, onProgress, onStats)
            val actualCodec = run.result.videoMimeType ?: "brak wideo"
            val encoded = run.result.videoConversionProcess == ExportResult.CONVERSION_PROCESS_TRANSCODED
            val frames = run.result.videoFrameCount.toLong().takeIf { it > 0L } ?: run.hudFrames
            val valid = encoded && actualCodec.equals(codec.mime, ignoreCase = true) && frames > 0L
            val detail = when {
                !encoded -> "Strumień nie był ponownie kodowany (transmux). Test FPS niemiarodajny."
                !actualCodec.equals(codec.mime, ignoreCase = true) ->
                    "Zmiana kodeka przez Media3: wybrano ${codec.mime}, otrzymano $actualCodec"
                frames <= 0 -> "Brak klatek w wyniku Media3."
                else -> "Kodek: $actualCodec (${run.result.videoEncoderName ?: "nazwa nieznana"})"
            }
            BenchmarkResult(mode, frames, run.elapsedMs,
                if (valid) frames * 1000.0 / run.elapsedMs.coerceAtLeast(1L) else 0.0,
                valid, detail, run.energy)
        } finally {
            temp.delete()
        }
    }

    private suspend fun render(
        input: Uri,
        clipStartMs: Long,
        clipEndMs: Long?,
        overlayFactory: (mode: BenchmarkMode, onFrame: () -> Unit) -> HudOverlay,
        plan: Plan,
        codec: VideoCodec,
        bitrateMbps: Int,
        mode: BenchmarkMode,
        benchmark: Boolean,
        out: File,
        log: (String) -> Unit,
        onProgress: (Int) -> Unit,
        onStats: (ExportStats) -> Unit,
    ): RenderRun = renderProject(
        listOf(Segment(input, clipStartMs, clipEndMs, overlayFactory)),
        plan, codec, bitrateMbps, mode, benchmark, out, log, onProgress, onStats,
    )

    private suspend fun renderProject(
        segments: List<Segment>,
        plan: Plan,
        codec: VideoCodec,
        bitrateMbps: Int,
        mode: BenchmarkMode,
        benchmark: Boolean,
        out: File,
        log: (String) -> Unit,
        onProgress: (Int) -> Unit,
        onStats: (ExportStats) -> Unit,
        preview: ((Bitmap) -> Unit)? = null,
        onPreviewFailed: () -> Unit = {},
    ): RenderRun {
        val frameCount = AtomicLong(0L)
        val edited = segments.map { segment ->
            val overlay = if (mode == BenchmarkMode.CODEC_ONLY) null
                else segment.overlayFactory(mode) { frameCount.incrementAndGet() }
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(segment.startMs).apply {
                    if (segment.endMs != null) setEndPositionMs(segment.endMs)
                }.build()
            val item = MediaItem.Builder().setUri(segment.input).setClippingConfiguration(clipping).build()
            // Each item is scaled to the same output dimensions before its own HUD.
            val videoEffects = mutableListOf<Effect>(
                Presentation.createForWidthAndHeight(
                    plan.width, plan.height, Presentation.LAYOUT_SCALE_TO_FIT),
            )
            if (overlay != null) videoEffects += OverlayEffect(listOf<TextureOverlay>(overlay))
            EditedMediaItem.Builder(item)
                .setRemoveAudio(benchmark)
                .setEffects(Effects(listOf(), videoEffects))
                .build()
        }
        @Suppress("DEPRECATION")
        val composition = Composition.Builder(EditedMediaItemSequence(edited))
            // Some chapters can lack audio; fill those gaps with silence instead of losing later sound.
            .experimentalSetForceAudioTrack(!benchmark && segments.size > 1)
            .setHdrMode(plan.hdrMode)
            .apply {
                if (preview != null && !benchmark) setEffects(Effects(emptyList(), listOf(SampledPreview(preview, onPreviewFailed, log))))
            }
            .build()

        return coroutineScope {
            var transformer: Transformer? = null
            val startedAtNs = SystemClock.elapsedRealtimeNanos()
            val energyMeter = BatteryEnergyMeter(context)
            energyMeter.sample()
            val poller = launch {
                val holder = ProgressHolder()
                var logged = -10
                var previousFrames = 0L
                var previousAtNs = startedAtNs
                var smoothedFps = 0.0
                while (true) {
                    delay(1000)
                    val t = transformer ?: continue
                    val state = t.getProgress(holder)
                    val progress = if (state == Transformer.PROGRESS_STATE_AVAILABLE)
                        holder.progress.coerceIn(0, 100) else 0
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(progress)
                        if (progress >= logged + 10) {
                            logged = progress - progress % 10
                            log("postęp $progress%")
                        }
                    }
                    val nowNs = SystemClock.elapsedRealtimeNanos()
                    val frames = frameCount.get()
                    val elapsed = (nowNs - startedAtNs).coerceAtLeast(1L) / 1e9
                    val dt = (nowNs - previousAtNs) / 1e9
                    if (dt >= 0.45) {
                        val sampleFps = (frames - previousFrames).coerceAtLeast(0L) / dt
                        // Smooth bursty GL callbacks; keep 0 when the compositor stalls.
                        smoothedFps = if (previousAtNs == startedAtNs) sampleFps
                            else 0.55 * sampleFps + 0.45 * smoothedFps
                        previousFrames = frames
                        previousAtNs = nowNs
                    }
                    // Media3 progress includes the encoder/muxer and is a better ETA basis
                    // than HUD frame count, which can run ahead of the encoder.
                    val eta = if (progress in 3..99 && elapsed >= 2.0)
                        (elapsed * (100 - progress) / progress).toLong().coerceAtLeast(0L) else null
                    onStats(ExportStats(
                        fps = smoothedFps,
                        averageFps = frames / elapsed,
                        frames = frames,
                        elapsedSeconds = elapsed.toLong(),
                        remainingSeconds = eta,
                        progressPercent = progress,
                        energy = energyMeter.sample(),
                    ))
                }
            }
            try {
                val result = suspendCancellableCoroutine<ExportResult> { cont ->
                    val t = Transformer.Builder(context)
                        // The requested codec is explicit. Media3 may fallback for encoder
                        // constraints; check the resulting MIME before accepting the export.
                        .setVideoMimeType(codec.mime)
                        .setEncoderFactory(DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder()
                                .setBitrate(ExportNaming.normalizeMbps(bitrateMbps) * 1_000_000)
                                .build())
                            .build())
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (cont.isActive) cont.resume(exportResult)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (cont.isActive) {
                                    cont.resumeWithException(
                                        ExportFailed("Renderowanie nie powiodło się: ${exportException.errorCodeName}" + describeCause(exportException)),
                                    )
                                }
                            }

                            override fun onFallbackApplied(
                                composition: Composition,
                                originalTransformationRequest: TransformationRequest,
                                fallbackTransformationRequest: TransformationRequest,
                            ) {
                                log("kodek zmienił ustawienia: $fallbackTransformationRequest")
                            }
                        })
                        .build()
                    transformer = t
                    cont.invokeOnCancellation { t.cancel() }
                    log("Transformer.start: docelowy bitrate $bitrateMbps Mbps (VBR)")
                    t.start(composition, out.absolutePath)
                }
                val elapsedMs = ((SystemClock.elapsedRealtimeNanos() - startedAtNs) / 1_000_000L).coerceAtLeast(1L)
                val frames = result.videoFrameCount.toLong().takeIf { it > 0L } ?: frameCount.get()
                val energy = energyMeter.sample()
                onProgress(100)
                onStats(ExportStats(
                    fps = frames * 1000.0 / elapsedMs,
                    averageFps = frames * 1000.0 / elapsedMs,
                    frames = frames,
                    elapsedSeconds = elapsedMs / 1000L,
                    remainingSeconds = 0L,
                    progressPercent = 100,
                    energy = energy,
                ))
                if (!result.videoMimeType.equals(codec.mime, ignoreCase = true)) {
                    throw ExportFailed("Żądano ${codec.label}, ale wyjście to ${result.videoMimeType}. Nie zmieniamy kodeka bez zgody.")
                }
                RenderRun(result, elapsedMs, frameCount.get(), energy)
            } finally {
                poller.cancel()
            }
        }
    }

    /** Innermost causes of a Media3 error, so a failure on the phone says what actually broke. */
    private fun describeCause(e: Throwable): String {
        val parts = generateSequence(e.cause) { it.cause }.take(4)
            .map { "${it.javaClass.simpleName}: ${it.message ?: ""}".trim() }.toList()
        return if (parts.isEmpty()) "" else "\n" + parts.joinToString("\n")
    }

    private fun saveToMovies(file: File, baseName: String): Uri {
        val resolver = context.contentResolver
        val directory = Environment.DIRECTORY_MOVIES + "/SportCamHUD"
        @Suppress("DEPRECATION")
        val legacyDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "SportCamHUD")
        val name = ExportNaming.uniqueFilename(baseName) { candidate ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Video.Media._ID),
                    "${MediaStore.Video.Media.DISPLAY_NAME} = ? AND ${MediaStore.Video.Media.RELATIVE_PATH} = ?",
                    arrayOf(candidate, "$directory/"), null)?.use { it.moveToFirst() } ?: false
            } else File(legacyDir, candidate).exists()
        }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/SportCamHUD")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "SportCamHUD")
                dir.mkdirs()
                @Suppress("DEPRECATION")
                put(MediaStore.Video.Media.DATA, File(dir, name).absolutePath)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw ExportFailed("Nie udało się utworzyć pliku w galerii.")
        resolver.openOutputStream(uri)?.use { os -> file.inputStream().use { it.copyTo(os) } }
            ?: throw ExportFailed("Nie udało się zapisać filmu w galerii.")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        }
        return uri
    }
}
