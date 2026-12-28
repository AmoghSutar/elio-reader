package io.github.amoghsutar.elio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.WebResourceResponse
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Imported files. Each one gets an address of its own, such as https://d1a2….elio.local/, that only exists inside ELIO.
 * That way a file is read, written on and remembered exactly like a web page, and files cannot see each other.
 */
class Docs(private val context: Context, private val folder: File) {

    class Imported(val url: String, val kind: String, val title: String)

    fun folderFor(url: String): File? = hashOf(url)?.let { File(folder, it) }

    /** The readable PDF: the file itself, or what Google Drive made from an Office file. */
    fun pdfFor(url: String): File? {
        val home = folderFor(url) ?: return null
        val converted = File(home, "view.pdf")
        return if (converted.exists()) converted else File(home, "source").takeIf { it.exists() && info(home)?.optString("kind") == "pdf" }
    }

    /** Why an item cannot be read yet, or null if it can. */
    enum class Missing { FILE, PDF, REFUSED }
    fun missing(url: String): Missing? {
        val home = folderFor(url) ?: return null
        val kind = info(home)?.optString("kind")
        return when {
            pdfFor(url) != null || kind !in OFFICE && File(home, "source").exists() -> null
            !File(home, "source").exists() -> Missing.FILE
            File(home, "refused").exists() -> Missing.REFUSED
            else -> Missing.PDF
        }
    }

    fun info(home: File): JSONObject? = runCatching { JSONObject(File(home, "info.json").readText()) }.getOrNull()

    /** Copies the file in. The same file imported twice is stored once. Not on the main thread. */
    fun import(from: Uri): Imported {
        var name = from.lastPathSegment?.substringAfterLast('/') ?: "file"
        if (from.scheme == "content") runCatching {
            context.contentResolver.query(from, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0)?.let { n -> name = n }
            }
        }
        val mime = context.contentResolver.getType(from)
        folder.mkdirs()
        val temp = File.createTempFile("import", null, folder)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = context.contentResolver.openInputStream(from) ?: throw java.io.IOException("the file cannot be read")
            DigestInputStream(input, digest).use { i -> temp.outputStream().use { i.copyTo(it) } }
            val kind = kindOf(name, mime, temp) ?: throw UnknownKind(name)
            if (kind == "book") try { Epub(temp).check() } catch (e: Epub.Protected) { throw e } catch (e: Exception) { throw UnknownKind(name) }
            val hash = digest.digest().take(16).joinToString("") { "%02x".format(it) }
            val home = File(folder, hash)
            if (!File(home, "info.json").exists()) {
                home.mkdirs()
                check(temp.renameTo(File(home, "source"))) { "storage" }
                File(home, "info.json").writeText(JSONObject().put("name", name).put("mime", mime).put("kind", kind)
                    .put("size", File(home, "source").length()).toString())
            }
            val title = if (kind == "book") Epub(File(home, "source")).title() else null
            return Imported("https://d$hash.$HOST/", kind, title ?: name.substringBeforeLast('.').ifBlank { name })
        } finally {
            temp.delete()
        }
    }

    class UnknownKind(val name: String) : Exception()

    /** Answers the requests of an imported file's page. Called on WebView's own threads. */
    fun respond(url: Uri): WebResourceResponse {
        val home = folderFor(url.toString())
        val kind = home?.let(::info)?.optString("kind")
        val path = url.path.orEmpty().trimStart('/')
        return runCatching {
            val pdf = pdfFor(url.toString())
            when {
                home == null || kind == null -> null
                pdf != null && path.isEmpty() -> asset("viewer.html")
                pdf != null && path == "file.pdf" -> answer("application/pdf", pdf.inputStream())
                pdf != null && Regex("""[\w-]+\.(js|mjs|css)|(cmaps|standard_fonts)/[\w.-]+""").matches(path) -> asset(path)
                kind == "book" && path == "file.epub" -> answer("application/epub+zip", File(home, "source").inputStream())
                kind == "book" && Regex("""(book|epub|unzip|show)\.(js|css)""").matches(path) -> asset(path, "book")
                path.isNotEmpty() -> null
                missing(url.toString()) == Missing.FILE -> answer("text/html", asPage(context.getString(R.string.not_downloaded)).byteInputStream(), "utf-8")
                kind == "book" -> asset("viewer.html", "book")
                kind == "html" -> answer("text/html", File(home, "source").inputStream())
                kind == "text" -> answer("text/html", asPage(File(home, "source").readText()).byteInputStream(), "utf-8")
                else -> answer("text/html", asPage(context.getString(when (missing(url.toString())) {
                    Missing.FILE -> R.string.not_downloaded; Missing.REFUSED -> R.string.refused; else -> R.string.not_converted
                })).byteInputStream(), "utf-8")
            }
        }.getOrNull() ?: WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())
    }

    private fun asset(path: String, from: String = "pdf"): WebResourceResponse {
        val mime = when (path.substringAfterLast('.')) {
            "html" -> "text/html"; "js", "mjs" -> "text/javascript"; "css" -> "text/css"; else -> "application/octet-stream"
        }
        return answer(mime, context.assets.open("$from/$path"), if (mime.startsWith("text")) "utf-8" else null)
    }

    private fun answer(mime: String, body: InputStream, charset: String? = null) = WebResourceResponse(mime, charset, 200, "OK", emptyMap(), body)

    /** Plain text as paragraphs, so notes can hold on to them. */
    private fun asPage(text: String): String {
        val safe = text.replace("&", "&amp;").replace("<", "&lt;")
        val paragraphs = safe.split(Regex("\\r?\\n\\s*\\r?\\n")).joinToString("") { "<p>$it</p>" }
        return """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width">
            <style>body{max-width:44em;margin:48px auto;padding:0 28px;font:19px/1.65 serif;color:#1b1b1d;background:#fffffb}p{white-space:pre-wrap;overflow-wrap:anywhere;margin:0 0 1.1em}</style>$paragraphs"""
    }

    fun isBook(url: String) = folderFor(url)?.let(::info)?.optString("kind") == "book"
    fun hasPicture(url: String) = pdfFor(url) != null || isBook(url) && File(folderFor(url)!!, "source").exists()

    /** The first page or the book's cover. Null for protected or damaged files. */
    fun firstPage(url: String): Bitmap? = if (isBook(url)) runCatching {
        Epub(File(folderFor(url)!!, "source")).cover()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
    }.getOrNull() else runCatching {
        PdfRenderer(ParcelFileDescriptor.open(pdfFor(url)!!, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            pdf.openPage(0).use { page ->
                Bitmap.createBitmap(Covers.WIDTH, (Covers.WIDTH.toFloat() * page.height / page.width).toInt().coerceIn(1, 4000), Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }.getOrNull()

    companion object {
        const val HOST = "elio.local"
        /** Every PDF is this wide, on every device, so ink fits everywhere. */
        const val PDF_WIDTH = 900
        private val ADDRESS = Regex("""https://d([0-9a-f]{32})\.elio\.local(/.*)?""")

        fun hashOf(url: String): String? = ADDRESS.matchEntire(url.substringBefore('#'))?.groupValues?.get(1)
        fun isDoc(url: String) = hashOf(url) != null

        /** Kinds that need Google Drive before they can be read. */
        val OFFICE = setOf("doc", "sheet", "slides")

        private val KINDS = mapOf("pdf" to "pdf", "html" to "html", "htm" to "html", "txt" to "text", "md" to "text", "epub" to "book",
            "doc" to "doc", "docx" to "doc", "odt" to "doc", "rtf" to "doc", "xls" to "sheet", "xlsx" to "sheet", "ods" to "sheet", "csv" to "sheet",
            "ppt" to "slides", "pptx" to "slides", "odp" to "slides")
        private val MIMES = mapOf("application/pdf" to "pdf", "text/html" to "html", "text/plain" to "text", "text/markdown" to "text", "application/epub+zip" to "book",
            "application/msword" to "doc", "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "doc",
            "application/vnd.oasis.opendocument.text" to "doc", "application/rtf" to "doc", "text/rtf" to "doc",
            "application/vnd.ms-excel" to "sheet", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "sheet",
            "application/vnd.oasis.opendocument.spreadsheet" to "sheet", "text/csv" to "sheet", "text/comma-separated-values" to "sheet",
            "application/vnd.ms-powerpoint" to "slides", "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "slides",
            "application/vnd.oasis.opendocument.presentation" to "slides")

        fun mimes(office: Boolean) = MIMES.filterValues { office || it !in OFFICE }.keys.toTypedArray()

        fun kindOf(name: String, mime: String?, file: File?): String? {
            // A real PDF says so itself, whatever its name.
            if (file != null && file.length() > 4 && file.inputStream().use { i -> ByteArray(5).also { i.read(it) } }.decodeToString() == "%PDF-") return "pdf"
            return (KINDS[name.substringAfterLast('.', "").lowercase()] ?: MIMES[mime?.substringBefore(';')]).takeIf { it != "pdf" }
        }
    }
}
