package io.github.amoghsutar.elio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.webkit.WebView
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

/** Cover pictures, one small JPEG per item. */
class Covers(private val folder: File) {

    fun fileFor(key: String) = File(folder, "$key.jpg")

    /** Crops to the cover's shape, from the top, and stores it. */
    fun write(key: String, picture: Bitmap): Boolean {
        val scale = max(WIDTH.toFloat() / picture.width, HEIGHT.toFloat() / picture.height)
        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(picture, Matrix().apply {
                setScale(scale, scale)
                postTranslate((WIDTH - picture.width * scale) / 2, 0f)
            }, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        }
        folder.mkdirs()
        val temp = File(folder, "$key.tmp")
        temp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        return temp.renameTo(fileFor(key))
    }

    /** Downloads the first usable picture from [addresses]. Not on the main thread. */
    fun download(key: String, addresses: List<String>): Boolean = addresses.any { a ->
        runCatching { fetch(a)?.let(::decode)?.let { write(key, it) } == true }.getOrDefault(false)
    }

    /** For pages saved before covers existed: the preview picture named in the saved page. */
    fun fromCopy(key: String, url: String, copy: File): Boolean {
        val html = runCatching { OfflineCopy(copy).respond(url)?.data?.use { it.readNBytesCompat(600_000) } }.getOrNull() ?: return false
        val text = String(html)
        val found = META.findAll(text).mapNotNull { CONTENT.find(it.value)?.groupValues?.get(2) }
            .map { runCatching { URL(URL(url), it.replace("&amp;", "&")).toString() }.getOrNull() }.filterNotNull().toList()
        return download(key, found)
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        while (out.size() < limit) { val n = read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
        return out.toByteArray()
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth < 200 || size.outHeight < 120) return null
        var sample = 1
        while (size.outWidth / (sample * 2) >= WIDTH && size.outHeight / (sample * 2) >= HEIGHT) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun fetch(address: String): ByteArray? {
        var at = address
        repeat(5) {
            val c = URL(at).openConnection() as? HttpURLConnection ?: return null
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) ELIO")
                if (c.responseCode in 300..399) { at = URL(URL(at), c.getHeaderField("Location") ?: return null).toString(); return@repeat }
                if (c.responseCode != 200) return null
                val bytes = c.inputStream.use { it.readNBytesCompat(MAX_BYTES + 1) }
                return bytes.takeIf { it.size <= MAX_BYTES }
            } finally { c.disconnect() }
        }
        return null
    }

    companion object {
        const val WIDTH = 720
        const val HEIGHT = 540
        private const val MAX_BYTES = 12 * 1024 * 1024
        private val META = Regex("""<meta[^>]+(?:og:image|twitter:image)(?::secure_url|:src)?["'][^>]*>""", RegexOption.IGNORE_CASE)
        private val CONTENT = Regex("""content=(["'])(.+?)\1""", RegexOption.IGNORE_CASE)

        /** Asks a loaded page for its preview picture, then its largest one. */
        fun ask(web: WebView, answer: (List<String>) -> Unit) = web.evaluateJavascript("""(() => {
            const meta = q => document.querySelector(q)?.content;
            const own = meta('meta[property="og:image:secure_url"]') || meta('meta[property="og:image"]') || meta('meta[name="twitter:image"]') || meta('meta[name="twitter:image:src"]');
            const big = [...document.images].filter(i => i.naturalWidth >= 480 && i.naturalHeight >= 270)
                .sort((a, b) => b.naturalWidth * b.naturalHeight - a.naturalWidth * a.naturalHeight)[0]?.currentSrc;
            return [own, big].filter(Boolean).flatMap(u => { try { return [new URL(u, location.href).href]; } catch { return []; } }).filter(u => u.startsWith('http'));
        })()""") { r -> answer(runCatching { JSONArray(r).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())) }

        /** What the page looks like now. Null if it is blank. Main thread only. */
        fun picture(web: WebView): Bitmap? {
            if (web.width == 0) return null
            val scale = WIDTH.toFloat() / web.width
            val b = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            Canvas(b).apply { scale(scale, scale); translate(-web.scrollX.toFloat(), -web.scrollY.toFloat()); web.draw(this) }
            val first = b.getPixel(0, 0)
            val varied = (0 until 400).any { b.getPixel((it * 97) % WIDTH, (it * 61) % HEIGHT) != first }
            return b.takeIf { varied }
        }
    }
}
