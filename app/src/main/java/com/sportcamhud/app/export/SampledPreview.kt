package com.sportcamhud.app.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLES20
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.PassthroughShaderProgram
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/**
 * Optional post-HUD snapshot, limited by WALL CLOCK to one frame per second.
 * All original textures/timestamps pass through to the encoder unchanged.
 * No DebugViewProvider, extra decoder or real-time display surface.
 */
@OptIn(UnstableApi::class)
internal class SampledPreview(
    private val onBitmap: (Bitmap) -> Unit,
    private val onUnavailable: () -> Unit,
    private val log: (String) -> Unit,
) : GlEffect {
    private var lastSampleMs = -1000L
    private var disabled = false
    private fun disable(reason: String) {
        if (disabled) return
        disabled = true
        log("Podgląd 1 Hz wyłączony: $reason")
        onUnavailable()
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        // HDR linear textures need separate tone mapping; never alter the export.
        if (useHdr) disable("HDR bez tonemappingu")
        return object : PassthroughShaderProgram() {
            private var pixels: ByteBuffer? = null

            override fun queueInputFrame(provider: GlObjectsProvider, texture: GlTextureInfo, presentationTimeUs: Long) {
                val now = SystemClock.elapsedRealtime()
                if (!disabled && now - lastSampleMs >= 1000L) {
                    lastSampleMs = now
                    try { capture(texture) } catch (e: Exception) { disable(e.message ?: "błąd GL") }
                    catch (e: OutOfMemoryError) { disable("brak pamięci") }
                }
                super.queueInputFrame(provider, texture, presentationTimeUs)
            }

            private fun capture(texture: GlTextureInfo) {
                val w = texture.width
                val h = texture.height
                require(w > 0 && h > 0 && w.toLong() * h <= 10_000_000L)
                val oldFbo = IntArray(1)
                GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, oldFbo, 0)
                val tmp = IntArray(1)
                try {
                    if (texture.fboId > 0) {
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, texture.fboId)
                    } else {
                        GLES20.glGenFramebuffers(1, tmp, 0)
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, tmp[0])
                        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                            GLES20.GL_TEXTURE_2D, texture.texId, 0)
                    }
                    check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE)
                    val bytes = w * h * 4
                    val buf = pixels?.takeIf { it.capacity() >= bytes }
                        ?: ByteBuffer.allocateDirect(bytes).also { pixels = it }
                    buf.clear()
                    GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                    check(GLES20.glGetError() == GLES20.GL_NO_ERROR) { "odczyt tekstury GL" }
                    buf.position(0)
                    val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        raw.copyPixelsFromBuffer(buf)
                        val factor = minOf(1f, 640f / maxOf(w, h))
                        val matrix = Matrix().apply { setScale(factor, -factor) }
                        val snapshot = Bitmap.createBitmap(raw, 0, 0, w, h, matrix, true)
                        onBitmap(snapshot)
                    } finally { raw.recycle() }
                } finally {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, oldFbo[0])
                    if (tmp[0] != 0) GLES20.glDeleteFramebuffers(1, tmp, 0)
                }
            }

            override fun release() {
                pixels = null
                super.release()
            }
        }
    }
}
