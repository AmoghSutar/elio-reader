package io.github.amoghsutar.elio

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** One file in the ELIO folder on Google Drive. [key] says which item it belongs to and [part] what it holds. */
data class RemoteFile(val id: String, val key: String, val part: String, val version: Long, val md5: String, val created: String)

/** The other side. The real one is [DriveClient]. */
interface Remote {
    fun list(): List<RemoteFile>
    fun read(file: RemoteFile): ByteArray
    fun download(file: RemoteFile, to: File)
    fun create(key: String, part: String, version: Long, body: File): RemoteFile
    fun update(file: RemoteFile, version: Long, body: File): RemoteFile
    fun trash(file: RemoteFile)
    /** Turns an Office file into a PDF. */
    fun convert(source: File, name: String, mime: String, kind: String, to: File)
}

/**
 * Makes this device and Google Drive agree.
 *
 * Small JSON parts ("groups", "profile", "meta", "ink") are merged. Large parts ("copy", "cover", "doc", "view") carry a version, and the newer one wins.
 * What was agreed last time is remembered in [state], which is how a deletion is told apart from an addition elsewhere.
 */
class SyncEngine(private val device: DeviceFiles, private val remote: Remote, private val state: File) {

    /** The last version of a file both sides had: its text here, and its id and checksum on Drive. */
    private class Agreed(val mine: String, val theirs: String, val id: String)

    private val agreed = HashMap<String, Agreed>()
    var changedHere = false
        private set

    init {
        runCatching { JSONObject(File(state, "index.json").readText()) }.getOrNull()?.let { o ->
            for (k in o.keys()) agreed[k] = o.getJSONObject(k).run { Agreed(getString("mine"), getString("theirs"), optString("id")) }
        }
    }

    /** [large]: also move pages and files, not only notes. [progress] gets the name of what is moving. */
    fun run(large: Boolean, progress: (String) -> Unit = {}, stop: () -> Boolean = { false }) {
        state.mkdirs()
        try {
            val files = remote.list().groupBy { it.key to it.part }.mapValues { (_, same) -> same.sortedWith(compareBy({ it.created }, { it.id })) }
            fun at(key: String, part: String) = files[key to part].orEmpty()

            for (part in listOf("groups", "profile")) small(DeviceFiles.ALL, part, at(DeviceFiles.ALL, part))
            val keys = (device.keys() + files.keys.filter { it.second == "meta" }.map { it.first }).distinct()
            for (key in keys) {
                if (stop()) return
                small(key, "meta", at(key, "meta"))
                if (device.isRemoved(key)) {
                    device.erase(key)
                    for (part in PARTS) at(key, part).forEach(remote::trash)
                    agreed.remove("$key/ink")
                } else if (device.isKnown(key)) small(key, "ink", at(key, "ink"))
            }
            for (key in device.keysByUse()) {
                if (stop()) return
                if (device.isRemoved(key)) continue
                for (part in if (large) listOf("cover", "doc", "view", "text", "copy") else listOf("cover")) big(key, part, at(key, part), progress)
                if (large) convert(key, progress)
            }
        } finally {
            writeIndex()
        }
    }

    private fun writeIndex() {
        val o = JSONObject()
        for ((k, v) in agreed) o.put(k, JSONObject().put("mine", v.mine).put("theirs", v.theirs).put("id", v.id))
        val temp = File(state, "index.tmp").apply { writeText(o.toString()) }
        temp.renameTo(File(state, "index.json"))
    }

    private fun agree(id: String, baseFile: File, text: String, there: RemoteFile) {
        baseFile.writeText(text)
        agreed[id] = Agreed(md5(text), there.md5, there.id)
        writeIndex()
    }

    private fun small(key: String, part: String, there: List<RemoteFile>) {
        val id = "$key/$part"
        val before = agreed[id]
        val mine = device.read(key, part)
        val first = there.firstOrNull()
        if (mine == null && first == null) return
        val myChange = mine != null && md5(mine) != before?.mine
        val theirChange = first != null && (mine == null || first.md5 != before?.theirs || there.size > 1)
        if (first != null && !myChange && !theirChange) return

        val baseFile = File(state, "$key.$part.json")
        var text = mine
        var upload = myChange || first == null
        if (theirChange) {
            val base = if (before != null && baseFile.exists()) baseFile.readText() else null
            val texts = there.map { String(remote.read(it)) }
            if (!texts.all { device.valid(part, it) }) return       // damaged, or from a newer ELIO: leave it alone
            // Only the file we know descends from the base. A second one, made by another device at the same time, does not.
            there.zip(texts).forEach { (file, t) -> text = device.merge(key, part, base.takeIf { file.id == before?.id }, t) }
            changedHere = changedHere || text != mine
            upload = text != null && texts.none { device.canonical(part, it) == text } || there.size > 1
            // Drive's version is part of this device now. Note that before uploading, in case the connection drops.
            if (upload) agree(id, baseFile, device.canonical(part, texts[0]), first)
        }
        if (text == null) return
        val result = if (!upload) first!! else {
            val body = File(state, "upload.tmp").apply { writeText(text) }
            if (first == null) remote.create(key, part, 0, body) else remote.update(first, 0, body)
        }
        there.drop(1).forEach(remote::trash)       // two devices created the same file at once
        agree(id, baseFile, text, result)
    }

    private fun big(key: String, part: String, there: List<RemoteFile>, progress: (String) -> Unit) {
        val best = there.maxByOrNull { it.version }
        there.filter { it !== best }.forEach(remote::trash)
        val mine = device.version(key, part)
        val temp = File(state, "$part.tmp")
        try {
            if (best != null && best.version > mine) {
                if (part != "cover" && part != "text") progress(device.nameOf(key))
                remote.download(best, temp)
                if (md5(temp) == best.md5) { device.store(key, part, best.version, temp); changedHere = true }
            } else if (mine > (best?.version ?: 0)) {
                val body = device.pack(key, part, temp) ?: return
                if (part != "cover" && part != "text") progress(device.nameOf(key))
                if (best == null) remote.create(key, part, mine, body) else remote.update(best, mine, body)
            }
        } finally {
            temp.delete()
        }
    }

    private fun convert(key: String, progress: (String) -> Unit) {
        val job = device.toConvert(key) ?: return
        progress(device.nameOf(key))
        val temp = File(state, "convert.tmp")
        try {
            remote.convert(job.source, job.name, job.mime, job.kind, temp)
            device.store(key, "view", 1, temp)
            changedHere = true
            remote.create(key, "view", 1, device.pack(key, "view", temp)!!)
        } catch (e: ConversionRefused) {
            device.refused(key, e.message.orEmpty())
            changedHere = true
        } finally {
            temp.delete()
        }
    }

    class ConversionRefused(message: String) : Exception(message)

    companion object {
        private val PARTS = listOf("ink", "copy", "cover", "doc", "view", "text")
        fun md5(text: String) = hex(MessageDigest.getInstance("MD5").digest(text.toByteArray()))
        fun md5(file: File): String {
            val d = MessageDigest.getInstance("MD5")
            file.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
            return hex(d.digest())
        }
        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    }
}
