package com.sportcamhud.app.update

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/** Published alongside the signed APK in the stable GitHub "latest" release. */
data class AvailableUpdate(
    val versionCode: Long,
    val versionName: String,
    val sha256: String,
    val bytes: Long,
)

enum class InstallLaunch { PERMISSION_REQUIRED, INSTALLER_OPENED }

/**
 * Explicit, signed APK updater for the public GitHub repository.
 *
 * Checking does not download the APK; downloading never triggers installation
 * without the user's action and Android's own package-installer confirmation.
 *
 * We deliberately use FIXED GitHub URLs, not URLs supplied by a downloaded JSON.
 * Both SHA-256 and the installed application's signing certificate must match.
 */
class GitHubUpdater(private val ctx: Context) {
    companion object {
        private const val RELEASE_BASE =
            "https://github.com/malcerz/SportCamHUD-Android/releases/download/latest/"
        private const val MAX_APK_SIZE = 250L * 1024L * 1024L
    }

    private val apkFile: File get() = File(File(ctx.cacheDir, "updates"), "SportCamHUD-release.apk")

    val installedVersionName: String get() = packageInfo(ctx.packageName).versionName ?: "?"
    val installedVersionCode: Long get() = versionCode(packageInfo(ctx.packageName))

    @Suppress("DEPRECATION")
    private fun packageInfo(name: String): PackageInfo =
        ctx.packageManager.getPackageInfo(name, 0)

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else info.versionCode.toLong()

    private fun httpGet(path: String): HttpURLConnection =
        (URL(RELEASE_BASE + path).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 12_000
            readTimeout = 35_000
            setRequestProperty("User-Agent", "SportCamHUD-Android-Updater")
            setRequestProperty("Accept", "application/octet-stream, application/json")
            useCaches = false
        }

    suspend fun checkForNewVersion(): AvailableUpdate? = withContext(Dispatchers.IO) {
        val conn = httpGet("SportCamHUD-update.json")
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK)
                error("GitHub: HTTP ${conn.responseCode}. Sprawdź połączenie lub Releases.")
            // Avoid parsing an unexpectedly large or hostile response.
            val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                val out = StringBuilder()
                while (out.length <= 16384) {
                    val n = reader.read(buffer, 0, minOf(buffer.size, 16385 - out.length))
                    if (n < 0) break
                    out.append(buffer, 0, n)
                }
                out.toString()
            }
            require(raw.length <= 16384) { "Nieprawidłowy manifest aktualizacji." }
            val json = JSONObject(raw)
            require(json.getString("packageName") == ctx.packageName) {
                "Manifest dotyczy innej aplikacji."
            }
            val code = json.getLong("versionCode")
            val name = json.getString("versionName")
            val digest = json.getString("sha256").lowercase(Locale.ROOT)
            val bytes = json.getLong("bytes")
            require(code > 0 && name.isNotBlank() && name.length < 60) { "Nieprawidłowa wersja aktualizacji." }
            require(digest.matches(Regex("[a-f0-9]{64}"))) { "Nieprawidłowy SHA-256 aktualizacji." }
            require(bytes in 1024..MAX_APK_SIZE) { "Nieprawidłowy rozmiar APK." }
            if (code > installedVersionCode) AvailableUpdate(code, name, digest, bytes) else null
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadVerified(
        update: AvailableUpdate,
        onProgress: suspend (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val file = apkFile
        val tmp = File(file.parentFile, "SportCamHUD-release.partial.apk")
        file.parentFile?.mkdirs()
        tmp.delete()
        file.delete()
        val conn = httpGet("SportCamHUD-release.apk")
        try {
            require(conn.responseCode == HttpURLConnection.HTTP_OK) {
                "Nie udało się pobrać APK: HTTP ${conn.responseCode}"
            }
            // The download is bounded even when the server omits Content-Length.
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            var lastPct = -1
            conn.inputStream.use { input ->
                tmp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        require(count <= update.bytes && count <= MAX_APK_SIZE) {
                            "APK ma niezgodny rozmiar."
                        }
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        val pct = (count * 100L / update.bytes).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
            require(count == update.bytes) { "APK jest niekompletny: $count z ${update.bytes} bajtów." }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            require(actualHash.equals(update.sha256, ignoreCase = true)) {
                "SHA-256 APK różni się od wydania GitHub. Plik został odrzucony."
            }
            verifyArchive(tmp, update)
            require(tmp.renameTo(file)) { "Nie udało się przygotować APK do instalacji." }
            file
        } catch (e: Exception) {
            tmp.delete()
            file.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun verifyArchive(file: File, update: AvailableUpdate) {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        @Suppress("DEPRECATION")
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
            ?: error("Android nie rozpoznaje pobranego APK.")
        require(archive.packageName == ctx.packageName) { "APK zawiera inny identyfikator aplikacji." }
        require(versionCode(archive) == update.versionCode && archive.versionName == update.versionName) {
            "Wersja APK różni się od manifestu GitHub."
        }
        require(versionCode(archive) > installedVersionCode) { "APK nie jest nowszy niż zainstalowana aplikacja." }
        @Suppress("DEPRECATION")
        val installed = pm.getPackageInfo(ctx.packageName, flags)

        @Suppress("DEPRECATION")
        fun signers(info: PackageInfo): Set<String> {
            val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                info.signingInfo?.apkContentsSigners ?: emptyArray()
            else info.signatures ?: emptyArray()
            return certs.map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            }.toSet()
        }
        val installedSigners = signers(installed)
        val newSigners = signers(archive)
        require(installedSigners.isNotEmpty() && installedSigners == newSigners) {
            "APK ma inny certyfikat podpisu niż zainstalowana aplikacja."
        }
    }

    /** Opens the system UI. Installation never happens silently. */
    fun launchInstaller(file: File): InstallLaunch {
        require(file.isFile && file == apkFile) { "Brak zweryfikowanego APK." }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !ctx.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(settings)
            return InstallLaunch.PERMISSION_REQUIRED
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri("SportCamHUD update", uri)
        ctx.startActivity(intent)
        return InstallLaunch.INSTALLER_OPENED
    }
}
