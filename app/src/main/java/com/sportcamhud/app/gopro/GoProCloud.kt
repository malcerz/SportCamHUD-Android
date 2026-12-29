package com.sportcamhud.app.gopro

import android.net.Uri
import android.webkit.CookieManager
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

data class GoProMedia(val id: String, val filename: String, val capturedAt: String, val bytes: Long, val chapters: Int) {
    val captureMs: Long? get() = runCatching { Instant.parse(capturedAt).toEpochMilli() }.getOrNull()
}
data class DownloadedGoPro(val uri: Uri, val captureMs: Long?)

class GoProSessionExpired : Exception("Sesja GoPro wygasła. Zaloguj się ponownie.")

/** Read-only client for the undocumented Media Library web API. Never sends a password.
 * Authorization is restricted to api.gopro.com; signed CDN requests receive no bearer token.
 */
object GoProCloud {
    const val LIBRARY = "https://gopro.com/media-library/"
    private const val API = "https://api.gopro.com"
    private const val ACCEPT = "application/vnd.gopro.jk.media+json; version=2.0.0"

    fun token(): String? {
        val cookies = CookieManager.getInstance()
        for (origin in listOf(LIBRARY, "https://gopro.com/", "https://plus.gopro.com/", "https://quik.gopro.com/", API)) {
            val value = cookies.getCookie(origin)?.split(';')?.map { it.trim() }
                ?.firstOrNull { it.startsWith("gp_access_token=") }?.substringAfter('=')
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private fun api(path: String, token: String): JSONObject {
        val c = URL(API + path).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 20000; c.readTimeout = 60000
            c.setRequestProperty("Accept", ACCEPT)
            c.setRequestProperty("Authorization", "Bearer " + token)
            c.setRequestProperty("Origin", "https://gopro.com")
            val code = c.responseCode
            if (code == 401 || code == 403) throw GoProSessionExpired()
            check(code in 200..299) { "GoPro Cloud: HTTP $code" }
            return c.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally { c.disconnect() }
    }

    suspend fun list(token: String): List<GoProMedia> {
        val items = LinkedHashMap<String, GoProMedia>()
        var page = 1
        while (true) {
            currentCoroutineContext().ensureActive()
            val json = api("/media/search?fields=id,filename,file_extension,file_size,captured_at,type,item_count&processing_states=ready&order_by=captured_at&per_page=100&page=$page", token)
            val media = json.optJSONObject("_embedded")?.optJSONArray("media") ?: error("Nieprawidłowa odpowiedź GoPro Media.")
            for (i in 0 until media.length()) {
                val m = media.optJSONObject(i) ?: continue
                val id = m.optString("id")
                val name = m.optString("filename")
                val type = m.optString("type")
                if (id.isBlank() || name.isBlank() || type == "MultiClipEdit" ||
                    !(name.endsWith(".mp4", true) || m.optString("file_extension").equals("mp4", true))) continue
                items[id] = GoProMedia(id, name, m.optString("captured_at"), m.optLong("file_size", -1L), m.optInt("item_count", 1))
            }
            if (page >= (json.optJSONObject("_pages")?.optInt("total_pages", page) ?: page) || media.length() == 0) break
            page++
            check(page <= 10000) { "Zbyt wiele stron GoPro Media." }
        }
        return items.values.toList()
    }

    private data class Source(val number: Int, val url: String)
    private fun sources(item: GoProMedia, token: String): List<Source> {
        val emb = api("/media/${Uri.encode(item.id)}/download", token).optJSONObject("_embedded")
            ?: error("Brak danych pobierania GoPro.")
        val entries = emb.optJSONArray("variations") ?: emb.optJSONArray("variants")
            ?: error("GoPro nie udostępnia oryginału tego filmu.")
        val out = ArrayList<Source>()
        val pattern = Regex("/source/[^/]+/(\\d+)\\.[A-Za-z0-9]+(?:\\?|$)")
        for (i in 0 until entries.length()) {
            val v = entries.optJSONObject(i) ?: continue
            if (!v.optString("label").equals("source", true)) continue
            val url = v.optString("url")
            if (!url.startsWith("https://")) continue
            out.add(Source(pattern.find(url)?.groupValues?.get(1)?.toIntOrNull() ?: (out.size + 1), url))
        }
        check(out.isNotEmpty()) { "Brak oryginalnego MP4 (source). Nie pobieram proxy." }
        check(out.map { it.number }.distinct().size == out.size) { "Niejednoznaczne rozdziały GoPro." }
        if (item.chapters > 1) check(out.size == item.chapters) { "Nie wszystkie rozdziały są dostępne." }
        return out.sortedBy { it.number }
    }

    private fun filename(item: GoProMedia, number: Int): String {
        val safe = item.filename.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val base = safe.removeSuffix(".").ifBlank { "GoPro.mp4" }
        val name = if (base.endsWith(".mp4", true)) base else "$base.mp4"
        if (number <= 1) return name
        val match = Regex("^(G[A-Z])\\d{2}(\\d{4})(\\.[A-Za-z0-9]+)$", RegexOption.IGNORE_CASE).matchEntire(name)
        return if (match != null) match.groupValues[1] + "%02d".format(java.util.Locale.ROOT, number) + match.groupValues[2] + match.groupValues[3]
            else name.substringBeforeLast('.') + "_p%02d.mp4".format(java.util.Locale.ROOT, number)
    }

    suspend fun download(token: String, items: List<GoProMedia>, root: File, progress: (String) -> Unit): List<DownloadedGoPro> {
        check(items.isNotEmpty()) { "Wybierz filmy." }
        check(root.isDirectory || root.mkdirs()) { "Nie można utworzyć folderu GoPro." }
        val expected = items.sumOf { it.bytes.coerceAtLeast(0L) }
        check(expected <= root.usableSpace) { "Brak miejsca na oryginalne filmy GoPro." }
        val result = ArrayList<DownloadedGoPro>()
        for ((i, item) in items.withIndex()) {
            currentCoroutineContext().ensureActive()
            val parts = sources(item, token)
            val folder = File(root, java.security.MessageDigest.getInstance("SHA-256").digest(item.id.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) })
            check(folder.isDirectory || folder.mkdirs()) { "Brak dostępu do folderu GoPro." }
            val files = ArrayList<File>()
            for ((j, source) in parts.withIndex()) {
                val file = File(folder, filename(item, source.number))
                progress("GoPro ${i+1}/${items.size} · rozdział ${j+1}/${parts.size} · ${file.name}")
                val part = File(folder, file.name + ".part")
                val c = URL(source.url).openConnection() as HttpURLConnection
                try {
                    // Signed CDN URL only. Do not follow redirects to cleartext.
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 30000; c.readTimeout = 60000
                    val code = c.responseCode
                    check(code == 200) { "Pobieranie GoPro: HTTP $code. Odśwież bibliotekę." }
                    val length = c.contentLengthLong
                    if (length > 0) check(length <= folder.usableSpace) { "Brak miejsca na film." }
                    c.inputStream.use { input ->
                        part.outputStream().buffered().use { output ->
                            val buffer = ByteArray(1024 * 1024)
                            var done = 0L; var lastUpdate = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer,0,n); done += n
                                val now = System.currentTimeMillis()
                                if (now-lastUpdate >= 750) {
                                    val pct = if(length>0) " · ${(done*100/length).coerceIn(0,100)}%" else ""
                                    progress("GoPro ${i+1}/${items.size} · ${file.name} · ${done/1048576} MB$pct")
                                    lastUpdate = now
                                }
                            }
                            check(done > 0 && (length <= 0 || done == length)) { "Niepełny plik GoPro." }
                        }
                    }
                    check(part.renameTo(file)) { "Nie udało się zapisać filmu." }
                    files.add(file)
                } finally { c.disconnect(); part.delete() }
            }
            if (item.bytes > 0) check(files.sumOf { it.length() } == item.bytes) { "Rozmiar oryginałów GoPro nie zgadza się z biblioteką." }
            files.forEachIndexed { index, file -> result.add(DownloadedGoPro(Uri.fromFile(file), if(index==0) item.captureMs else null)) }
        }
        return result
    }
}
