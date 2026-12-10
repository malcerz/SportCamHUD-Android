package com.sportcamhud.app.render

import android.graphics.BitmapFactory
import android.util.LruCache
import com.sportcamhud.core.render.HudImage
import com.sportcamhud.core.render.MapRenderer
import com.sportcamhud.core.render.TileSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Authenticated providers use session memory; public OSM uses HTTP-compliant disk cache. */
class TileCache(private val dir: File, esriKey: String = "", cartoKey: String = "") : TileSource {
    private data class Keys(val esri: String, val carto: String, val revision: Long = 0)
    @Volatile private var keys = Keys(esriKey, cartoKey)
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val publicHttp = http.newBuilder().cache(Cache(File(dir, "osm_http"), 64L * 1024 * 1024)).build()
    private val memory = object : LruCache<String, AndroidHudImage>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: AndroidHudImage) = value.bitmap.byteCount
    }
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val retryAt = ConcurrentHashMap<String, Long>()
    private val errors = ConcurrentHashMap<String, String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val limiter = Semaphore(4)
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version
    private fun bump() { _version.update { it + 1 } }

    @Synchronized fun changeKeys(esri: String, carto: String) {
        keys = Keys(esri, carto, keys.revision + 1)
        memory.evictAll()
        errors.clear()
        retryAt.clear()
        bump()
    }
    private fun key(style: String,z:Int,x:Int,y:Int, snapshot: Keys) = "${snapshot.revision}/$style/$z/$x/$y"
    private fun credential(style: String, snapshot: Keys): String? = when (MapRenderer.keyProvider(style)) {
        "esri" -> snapshot.esri
        "carto" -> snapshot.carto
        else -> null
    }
    override fun message(style: String): String? {
        val canonical = MapRenderer.canonicalStyle(style)
        if (credential(canonical, keys)?.isBlank() == true)
            return "Brak klucza ${MapRenderer.keyProvider(canonical)?.uppercase()}"
        return errors[canonical]
    }

    override fun tile(style: String, z: Int, x: Int, y: Int): HudImage? {
        val snapshot = keys
        val id = MapRenderer.canonicalStyle(style)
        if (credential(id,snapshot)?.isBlank() == true) return null
        val k = key(id,z,x,y,snapshot)
        memory.get(k)?.let { return it }
        if ((retryAt[k] ?: 0L) > android.os.SystemClock.elapsedRealtime()) return null
        if (inFlight.add(k)) scope.launch {
            limiter.withPermit {
                try { fetch(id,z,x,y,snapshot) } finally { inFlight.remove(k); bump() }
            }
        }
        return null
    }

    /** Fetch only tiles requested for the current export frame, not the whole GPS route. */
    fun exportSource(): TileSource = object : TileSource {
        override fun message(style: String): String? = this@TileCache.message(style)
        override fun tile(style: String,z:Int,x:Int,y:Int): HudImage? {
            val snapshot = keys
            val id = MapRenderer.canonicalStyle(style)
            if (credential(id,snapshot)?.isBlank() == true) return null
            val k = key(id,z,x,y,snapshot)
            memory.get(k)?.let { return it }
            if ((retryAt[k] ?: 0L) > android.os.SystemClock.elapsedRealtime()) return null
            return fetch(id,z,x,y,snapshot)
        }
    }

    private fun fetch(style: String,z:Int,x:Int,y:Int,snapshot:Keys): AndroidHudImage? {
        if (snapshot != keys) return null
        val k = key(style,z,x,y,snapshot)
        val secret = credential(style,snapshot)
        val url = MapRenderer.tileUrl(style,z,x,y).toHttpUrl().newBuilder()
        if (!secret.isNullOrBlank()) url.addQueryParameter(
            if (MapRenderer.keyProvider(style) == "esri") "token" else "api_key", secret)
        val request = Request.Builder().url(url.build())
            .header("User-Agent","SportCamHUD-Android/1.6.1 (+https://github.com/malcerz/SportCamHUD-Android)")
            .build()
        fun fail(message:String): AndroidHudImage? {
            if (snapshot == keys) {
                errors[style] = message
                retryAt[k] = android.os.SystemClock.elapsedRealtime() + 30_000L
            }
            return null
        }
        return try {
            (if (secret == null) publicHttp else http).newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return fail("Mapa: HTTP ${resp.code}")
                val bytes = resp.body?.bytes() ?: return fail("Brak kafelka")
                val bmp = BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: return fail("Nieprawidłowy kafelek")
                if (snapshot != keys) return null
                val image = AndroidHudImage(bmp)
                // No persistent credential-bearing URLs; respect no-store in memory as well.
                if (!resp.cacheControl.noStore) memory.put(k,image)
                errors.remove(style)
                retryAt.remove(k)
                image
            }
        } catch (_:Exception) { fail("Błąd połączenia mapy") }
    }

    fun clear() {
        val snapshot = keys
        changeKeys(snapshot.esri,snapshot.carto)
        runCatching { publicHttp.cache?.evictAll() }
    }
}
