package com.sportcamhud.app.render

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import java.io.File
import java.util.Locale

/** Original Windows icon plus locally imported resources. Resolve only safe local basenames. */
class HudAssets(private val context: Context) {
    private val fontDir = File(context.filesDir, "hud_fonts").apply { mkdirs() }
    private val imageDir = File(context.filesDir, "hud_icons").apply { mkdirs() }
    private val faces = HashMap<String, Typeface>()
    private val images = HashMap<String, AndroidHudImage>()
    private val builtinFonts = mapOf("wallpoet" to "Wallpoet-Regular.ttf", "orbitron" to "Orbitron.ttf")
    fun fontNames(): List<String> = (listOf("Arial", "Wallpoet", "Orbitron") +
        fontDir.listFiles().orEmpty().filter { it.extension == "ttf" }.map { it.nameWithoutExtension }).distinctBy { it.lowercase(Locale.ROOT) }
    fun iconNames(): List<String> = (listOf("rower_ico.png") +
        imageDir.listFiles().orEmpty().filter { it.extension == "png" }.map { it.name }).distinct()

    private fun basename(value: String) = value.trim().replace('\\', '/').substringAfterLast('/')
    private fun fontName(value: String): String =
        basename(value).replace(Regex("(?i)\\.(ttf|otf)$"), "").ifBlank { "Arial" }
    private fun safeName(name: String): String {
        require(name.length in 1..100 && name != "." && name != ".." &&
            name.all { it.isLetterOrDigit() || it in " _-.()" }) { "Nieprawidłowa nazwa zasobu." }
        return name
    }

    @Synchronized fun typeface(family: String, bold: Boolean): Typeface {
        val name = fontName(family)
        val key = name.lowercase(Locale.ROOT) + "|" + bold
        return faces.getOrPut(key) {
            val local = fontDir.listFiles().orEmpty().firstOrNull {
                it.extension == "ttf" && it.nameWithoutExtension.equals(name, true)
            }
            val asset = builtinFonts[name.lowercase(Locale.ROOT)]
            val base = runCatching {
                if (Build.VERSION.SDK_INT >= 29 && (local != null || asset != null)) {
                    val font = if (local != null) Font.Builder(local).build()
                        else Font.Builder(context.assets, "fonts/$asset").build()
                    Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build())
                        .setSystemFallback("sans-serif").build()
                } else if (local != null) Typeface.createFromFile(local)
                else if (asset != null) Typeface.createFromAsset(context.assets, "fonts/$asset")
                else Typeface.create(if (name.equals("Arial", true)) "sans-serif" else name, Typeface.NORMAL)
            }.getOrElse { Typeface.DEFAULT }
            if (bold) Typeface.create(base, Typeface.BOLD) else base
        }
    }

    @Synchronized fun icon(value: String): AndroidHudImage? {
        val name = basename(value)
        images[name]?.let { return it }
        val file = imageDir.listFiles().orEmpty().firstOrNull { it.name.equals(name, true) }
        val bmp = runCatching {
            when {
                file != null -> BitmapFactory.decodeFile(file.absolutePath)
                name.equals("rower_ico.png", true) -> context.assets.open("icons/rower_ico.png").use { BitmapFactory.decodeStream(it) }
                else -> null
            }
        }.getOrNull() ?: return null
        return AndroidHudImage(bmp).also { images[name] = it }
    }

    private fun copyBounded(uri: Uri, temp: File) {
        val input = context.contentResolver.openInputStream(uri) ?: error("Nie można otworzyć pliku.")
        input.use { source -> temp.outputStream().use { out ->
            val buffer = ByteArray(32768)
            var total = 0L
            while (true) {
                val n = source.read(buffer)
                if (n < 0) break
                total += n
                require(total <= 16L * 1024 * 1024) { "Plik jest zbyt duży (limit 16 MB)." }
                out.write(buffer, 0, n)
            }
        } }
    }

    @Synchronized fun importFont(uri: Uri, alias: String) {
        val name = safeName(fontName(alias))
        require(name.lowercase(Locale.ROOT) !in builtinFonts && !name.equals("Arial", true)) { "Wybierz nazwę inną niż wbudowana." }
        val tmp = File.createTempFile("font_", ".part", fontDir)
        try {
            copyBounded(uri, tmp)
            Typeface.createFromFile(tmp)
            check(tmp.renameTo(File(fontDir, "$name.ttf"))) { "Nie udało się zapisać fontu." }
            faces.clear()
        } finally { tmp.delete() }
    }

    @Synchronized fun importIcon(uri: Uri, alias: String) {
        val name = safeName(basename(alias).removeSuffix(".png")) + ".png"
        require(!name.equals("rower_ico.png", true)) { "Wybierz inną nazwę niż wbudowany rower." }
        val tmp = File.createTempFile("icon_", ".part", imageDir)
        try {
            copyBounded(uri, tmp)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.absolutePath, options)
            require(options.outMimeType == "image/png" && options.outWidth in 1..2048 && options.outHeight in 1..2048) {
                "Wybierz PNG o wymiarach do 2048 × 2048."
            }
            val bmp = BitmapFactory.decodeFile(tmp.absolutePath) ?: error("Nieprawidłowy PNG.")
            bmp.recycle()
            check(tmp.renameTo(File(imageDir, name))) { "Nie udało się zapisać ikony." }
            images.clear()
        } finally { tmp.delete() }
    }
}
