package io.github.amoghsutar.elio

import android.webkit.WebResourceResponse
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One file of a saved page: a script, a font, an image, or the page itself. */
class SavedFile(val url: String, val file: String, val mime: String?, val charset: String?, val status: Int, val headers: Map<String, String>) {
    fun response(folder: File) = WebResourceResponse(mime, charset, status, "OK", headers, File(folder, file).inputStream())

    fun toJson(): JSONObject = JSONObject().put("url", url).put("file", file).put("mime", mime).put("charset", charset)
        .put("status", status).put("headers", JSONObject(headers))

    companion object {
        fun fromJson(o: JSONObject): SavedFile {
            val h = o.getJSONObject("headers")
            fun text(name: String) = if (o.isNull(name)) null else o.getString(name)
            return SavedFile(o.getString("url"), o.getString("file"), text("mime"), text("charset"), o.getInt("status"),
                h.keys().asSequence().associateWith { h.getString(it) })
        }
    }
}

/** A saved page, answering the page's own requests from the device. The page's scripts run as they did online. */
class OfflineCopy(private val folder: File) {
    private val files: Map<String, SavedFile>
    private val withoutQuery: Map<String, SavedFile>

    init {
        val list = JSONObject(File(folder, INDEX).readText()).getJSONArray("files")
        val all = List(list.length()) { SavedFile.fromJson(list.getJSONObject(it)) }
        files = all.associateBy { it.url }
        // Some pages add a changing number after the "?". Accept that if there is only one candidate.
        withoutQuery = all.groupBy { it.url.substringBefore('?') }.filterValues { it.size == 1 }.mapValues { it.value[0] }
    }

    /** Null means it was not saved, and the page may try the internet. */
    fun respond(url: String): WebResourceResponse? {
        val key = url.substringBefore('#')
        val saved = files[key] ?: withoutQuery[key.substringBefore('?')] ?: return null
        return runCatching { saved.response(folder) }.getOrNull()
    }

    companion object {
        const val INDEX = "index.json"

        fun writeIndex(folder: File, url: String, title: String, width: Int, now: Long, files: Collection<SavedFile>) {
            File(folder, INDEX).writeText(JSONObject().put("format", 1).put("url", url).put("title", title).put("width", width)
                .put("savedAt", now).put("files", JSONArray().also { a -> files.forEach { a.put(it.toJson()) } }).toString())
        }
    }
}
