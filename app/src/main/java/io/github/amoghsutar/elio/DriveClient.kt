package io.github.amoghsutar.elio

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URL
import java.net.URLEncoder

/**
 * The ELIO folder on the reader's own Google Drive. ELIO asks for the narrow "drive.file" permission,
 * so Google only ever shows it files that ELIO made.
 */
class DriveClient(private val token: (renew: Boolean) -> String, private val api: String = "https://www.googleapis.com") : Remote {

    class DriveProblem(val status: Int, val reason: String, message: String) : IOException(message)

    data class Account(val email: String, val used: Long, val limit: Long)

    private val folder: String by lazy {
        val found = search("mimeType = '$FOLDER' and appProperties has { key='elio' and value='folder' }").minByOrNull { it.optString("createdTime") }
        found?.getString("id") ?: json("POST", "$api/drive/v3/files?fields=id",
            JSONObject().put("name", "ELIO").put("mimeType", FOLDER).put("appProperties", JSONObject().put("elio", "folder"))).getString("id")
    }

    fun account(): Account = json("GET", "$api/drive/v3/about?fields=user(emailAddress),storageQuota(limit,usage)", null).let {
        val q = it.optJSONObject("storageQuota") ?: JSONObject()
        Account(it.getJSONObject("user").optString("emailAddress"), q.optLong("usage"), q.optLong("limit"))
    }

    override fun list(): List<RemoteFile> = search("appProperties has { key='elio' and value='1' }").mapNotNull(::toFile)

    private fun search(query: String): List<JSONObject> {
        val all = mutableListOf<JSONObject>()
        var page: String? = null
        do {
            val o = json("GET", "$api/drive/v3/files?pageSize=1000&spaces=drive&q=${enc("trashed = false and $query")}" +
                "&fields=${enc("nextPageToken,files($FIELDS)")}" + (page?.let { "&pageToken=${enc(it)}" } ?: ""), null)
            val files = o.getJSONArray("files")
            for (i in 0 until files.length()) all += files.getJSONObject(i)
            page = o.optString("nextPageToken").ifEmpty { null }
        } while (page != null)
        return all
    }

    private fun toFile(o: JSONObject): RemoteFile? {
        val p = o.optJSONObject("appProperties") ?: return null
        return RemoteFile(o.getString("id"), p.optString("key"), p.optString("part"), p.optString("version", "0").toLongOrNull() ?: 0,
            o.optString("md5Checksum"), o.optString("createdTime"))
    }

    override fun read(file: RemoteFile): ByteArray = call("GET", "$api/drive/v3/files/${file.id}?alt=media") { it.readBytes() }

    override fun download(file: RemoteFile, to: File) { call("GET", "$api/drive/v3/files/${file.id}?alt=media") { i -> to.outputStream().use { i.copyTo(it) } } }

    override fun create(key: String, part: String, version: Long, body: File): RemoteFile {
        val about = JSONObject().put("name", nameOf(key, part)).put("parents", JSONArray().put(folder)).put("appProperties", properties(key, part, version))
        return toFile(upload("POST", "$api/upload/drive/v3/files", about, body, TYPES[part]))!!
    }

    override fun update(file: RemoteFile, version: Long, body: File): RemoteFile {
        val about = JSONObject().put("appProperties", properties(file.key, file.part, version))
        return toFile(upload("PATCH", "$api/upload/drive/v3/files/${file.id}", about, body, TYPES[file.part]))!!
    }

    /** Goes to Drive's bin, where the reader can still get it back for 30 days. */
    override fun trash(file: RemoteFile) {
        try { json("PATCH", "$api/drive/v3/files/${file.id}?fields=id", JSONObject().put("trashed", true)) } catch (e: DriveProblem) { if (e.status != 404) throw e }
    }

    override fun convert(source: File, name: String, mime: String, kind: String, to: File) {
        val google = when (kind) { "sheet" -> "spreadsheet"; "slides" -> "presentation"; else -> "document" }
        val type = mime.takeIf { it.isNotBlank() && it != "null" && it != "application/octet-stream" } ?: OFFICE_TYPES[name.substringAfterLast('.').lowercase()]
        val about = JSONObject().put("name", "ELIO is converting $name").put("mimeType", "application/vnd.google-apps.$google").put("parents", JSONArray().put(folder))
        try {
            val id = upload("POST", "$api/upload/drive/v3/files", about, source, type).getString("id")
            try {
                call("GET", "$api/drive/v3/files/$id/export?mimeType=${enc("application/pdf")}") { i -> to.outputStream().use { i.copyTo(it) } }
            } finally {
                runCatching { call("DELETE", "$api/drive/v3/files/$id") { } }
            }
        } catch (e: DriveProblem) {
            // Too large, damaged or protected. Trying again would not help.
            if (e.status == 400 || e.status == 413 || e.reason == "exportSizeLimitExceeded" || e.reason == "conversionFailed") throw SyncEngine.ConversionRefused(e.message.orEmpty())
            throw e
        }
    }

    // ---- requests ----

    private fun properties(key: String, part: String, version: Long) =
        JSONObject().put("elio", "1").put("key", key).put("part", part).put("version", version.toString())

    private fun nameOf(key: String, part: String) = "$key.$part." + when (part) { "copy" -> "zip"; "cover" -> "jpg"; "view" -> "pdf"; "doc" -> "file"; "text" -> "txt"; else -> "json" }

    private fun upload(method: String, url: String, about: JSONObject, body: File, type: String?): JSONObject {
        val mime = type ?: "application/octet-stream"
        val fields = "fields=${enc(FIELDS)}"
        if (body.length() < 4_000_000) {
            val mark = "elio" + System.nanoTime()
            val head = "--$mark\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$about\r\n--$mark\r\nContent-Type: $mime\r\n\r\n".toByteArray()
            val tail = "\r\n--$mark--".toByteArray()
            return call(method, "$url?uploadType=multipart&$fields", "multipart/related; boundary=$mark", head.size + body.length() + tail.size, { out ->
                out.write(head); body.inputStream().use { it.copyTo(out) }; out.write(tail)
            }) { JSONObject(String(it.readBytes())) }
        }
        val start = about.toString().toByteArray()
        var session = ""
        call(method, "$url?uploadType=resumable&$fields", "application/json; charset=UTF-8", start.size.toLong(), { it.write(start) },
            headers = { c -> c.setRequestProperty("X-Upload-Content-Type", mime) }, onConnection = { session = it.getHeaderField("Location").orEmpty() }) { }
        if (session.isEmpty()) throw IOException("Drive did not start the upload")
        return call("PUT", session, mime, body.length(), { out -> body.inputStream().use { it.copyTo(out) } }) { JSONObject(String(it.readBytes())) }
    }

    private fun json(method: String, url: String, body: JSONObject?): JSONObject {
        val bytes = body?.toString()?.toByteArray()
        return call(method, url, bytes?.let { "application/json; charset=UTF-8" }, bytes?.size?.toLong() ?: 0, bytes?.let { b -> { it.write(b) } }) { JSONObject(String(it.readBytes())) }
    }

    private fun <T> call(method: String, url: String, type: String? = null, length: Long = 0, write: ((java.io.OutputStream) -> Unit)? = null,
                         headers: (HttpURLConnection) -> Unit = {}, onConnection: (HttpURLConnection) -> Unit = {}, read: (InputStream) -> T): T {
        var renewed = false
        var tries = 0
        while (true) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                try { c.requestMethod = method } catch (e: ProtocolException) {
                    c.requestMethod = "POST"
                    c.setRequestProperty("X-HTTP-Method-Override", method)
                }
                c.connectTimeout = 20_000
                c.readTimeout = 60_000
                c.setRequestProperty("Authorization", "Bearer " + token(false))
                headers(c)
                if (write != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", type)
                    c.setFixedLengthStreamingMode(length)
                    c.outputStream.use(write)
                }
                val status = c.responseCode
                if (status in 200..299) {
                    onConnection(c)
                    return (c.inputStream ?: "".byteInputStream()).use(read)
                }
                val error = runCatching { JSONObject(String(c.errorStream.use { it.readBytes() })).getJSONObject("error") }.getOrNull()
                val reason = error?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason").orEmpty()
                if (status == 401 && !renewed) { renewed = true; token(true); continue }
                val busy = status == 429 || status >= 500 || status == 403 && "ateLimit" in reason
                if (busy && tries < 4) { Thread.sleep((WAIT shl tries) + (0..300L).random()); tries++; continue }
                throw DriveProblem(status, reason, error?.optString("message")?.takeIf { it.isNotBlank() } ?: "Google Drive answered with error $status")
            } finally {
                c.disconnect()
            }
        }
    }

    companion object {
        private const val WAIT = 700L
        private const val FOLDER = "application/vnd.google-apps.folder"
        private const val FIELDS = "id,appProperties,md5Checksum,createdTime"
        private val TYPES = mapOf("groups" to "application/json", "meta" to "application/json", "ink" to "application/json", "copy" to "application/zip", "cover" to "image/jpeg", "view" to "application/pdf", "text" to "text/plain")
        private val OFFICE_TYPES = mapOf(
            "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "doc" to "application/msword",
            "odt" to "application/vnd.oasis.opendocument.text", "rtf" to "application/rtf",
            "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xls" to "application/vnd.ms-excel",
            "ods" to "application/vnd.oasis.opendocument.spreadsheet", "csv" to "text/csv",
            "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation", "ppt" to "application/vnd.ms-powerpoint",
            "odp" to "application/vnd.oasis.opendocument.presentation")
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    }
}
