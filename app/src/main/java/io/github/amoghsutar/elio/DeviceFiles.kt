package io.github.amoghsutar.elio

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * This device's side of a sync. Library and notes belong to the main thread, so every access goes through [owner],
 * which the app fills in. The tests run it directly.
 */
class DeviceFiles(private val library: Library, private val ink: InkStore, private val root: File) {

    /** Runs work on the thread that owns the library, once no stroke is being drawn. */
    var owner: (() -> Unit) -> Unit = { it() }
    /** The page that is open right now, if any. Its notes in memory count, not the file. */
    var openDocument: () -> InkDocument? = { null }
    /** The open page got notes from another device. */
    var onOpenDocument: (InkDocument) -> Unit = {}
    var saveLibrary: () -> Unit = { library.changed(); library.write(library.toJson()) }

    private fun <T> owned(work: () -> T): T {
        var result: Result<T>? = null
        owner { result = runCatching(work) }
        return result!!.getOrThrow()
    }

    private fun page(key: String) = library.pages.find { it.key == key }
    private fun copyOf(key: String) = File(root, "pages/$key")
    private fun coverOf(key: String) = File(root, "covers/$key.jpg")
    private fun textOf(key: String) = File(root, "text/$key.txt")
    private fun docOf(p: Page) = Docs.hashOf(p.url)?.let { File(root, "docs/$it") }

    fun keys(): List<String> = owned { library.pages.map { it.key } + library.removed.keys.map(InkStore::nameFor) }
    fun keysByUse(): List<String> = owned { library.pages.sortedByDescending { maxOf(it.opened, it.added) }.map { it.key } }
    fun isRemoved(key: String): Boolean = owned { page(key) == null && library.removed.keys.any { InkStore.nameFor(it) == key } }
    fun isKnown(key: String): Boolean = owned { page(key) != null }
    fun nameOf(key: String): String = owned { page(key)?.name.orEmpty() }

    // ---- small parts ----

    fun read(key: String, part: String): String? = owned {
        when (part) {
            "groups" -> groupsJson(library.groups)
            "profile" -> profile?.toString()
            "meta" -> page(key)?.let { entry(it).toString() }
                ?: library.removed.entries.find { InkStore.nameFor(it.key) == key }?.let { Merge.tombstone(it.key, it.value).toString() }
            else -> page(key)?.let { p -> (openDocument()?.takeIf { it.url == p.url } ?: ink.load(p.url))?.toJson() }
        }
    }

    fun valid(part: String, text: String) = runCatching { canonical(part, text) }.isSuccess

    /** The same content always gives the same text, whichever device wrote it. */
    fun canonical(part: String, text: String): String = when (part) {
        "groups" -> groupsJson(groupsFrom(text))
        "profile" -> profileFrom(text).toString()
        "meta" -> JSONObject(text).let { if (it.has("removedAt")) Merge.tombstone(it.getString("url"), it.getLong("removedAt")) else entry(pageFrom(it), it.optJSONObject("doc")) }.toString()
        else -> InkDocument.fromJson(text).toJson()
    }

    /** Merges [theirs] into this device and returns what is here afterwards. */
    fun merge(key: String, part: String, base: String?, theirs: String): String? = owned {
        when (part) {
            "groups" -> {
                val merged = Merge.groups(base?.let(::groupsFrom), library.groups, groupsFrom(theirs))
                library.groups.clear()
                library.groups += merged
                saveLibrary()
            }
            "profile" -> {
                val other = profileFrom(theirs)
                profile = profile?.let { Merge.profile(it, other) } ?: other
            }
            "meta" -> {
                val mine = read(key, part)?.let(::JSONObject)
                val other = JSONObject(canonical(part, theirs))
                val merged = if (mine == null) other else Merge.entry(base?.let(::JSONObject), mine, other)
                put(merged)
                saveLibrary()
            }
            else -> page(key)?.let { p ->
                val other = InkDocument.fromJson(theirs)
                val open = openDocument()?.takeIf { it.url == p.url }
                val mine = open ?: ink.load(p.url)
                val merged = if (mine == null) other else Merge.ink(base?.let(InkDocument::fromJson), mine, other)
                ink.save(p.url, merged.toJson())
                p.notes = merged.count
                saveLibrary()
                if (open != null && merged.toJson() != open.toJson()) onOpenDocument(merged)
            }
        }
        read(key, part)
    }

    private fun put(o: JSONObject) {
        val url = o.getString("url")
        if (o.has("removedAt")) {
            library.pages.removeAll { it.url == url }
            library.removed[url] = o.getLong("removedAt")
            return
        }
        library.removed.remove(url)
        val from = pageFrom(o)
        val p = library.pages.find { it.url == url } ?: Page(url).also { library.pages += it }
        p.kind = from.kind; p.title = from.title; p.renamed = from.renamed; p.added = from.added; p.opened = from.opened
        p.favourite = from.favourite; p.status = from.status; p.progress = from.progress; p.place = from.place
        p.changedAt = from.changedAt; p.notedAt = from.notedAt; p.wanted = from.wanted
        if (p.width == 0) p.width = from.width
        p.groups.clear(); p.groups += from.groups
        p.folders.clear(); p.folders += from.folders
        p.startedAt = from.startedAt; p.finishedAt = from.finishedAt
        p.aliases += from.aliases
        o.optJSONObject("doc")?.let { info -> docOf(p)?.let { if (!File(it, "info.json").exists()) { it.mkdirs(); File(it, "info.json").writeText(info.toString()) } } }
    }

    private fun pageFrom(o: JSONObject) = Page.fromJson(o)

    /** What the devices share about an item. Leaves out what only this device knows, such as whether a copy is here. */
    private fun entry(p: Page, info: JSONObject? = docOf(p)?.let { f -> runCatching { JSONObject(File(f, "info.json").readText()) }.getOrNull() }): JSONObject =
        JSONObject().put("url", p.url).put("aliases", JSONArray(p.aliases.sorted())).put("kind", p.kind).put("title", p.title).put("renamed", p.renamed)
            .put("added", p.added).put("opened", p.opened).put("favourite", p.favourite).put("status", p.status.name)
            .put("groups", JSONArray(p.groups.sorted())).put("progress", p.progress).put("place", p.place).put("width", p.width)
            .put("changedAt", p.changedAt).put("notedAt", p.notedAt)
            .put("doc", info?.let { JSONObject().put("name", it.optString("name")).put("mime", it.optString("mime")).put("kind", it.optString("kind")).put("size", it.optLong("size")) })
            .apply {
                // Also when it is empty, or taking the last item out of a folder would look like an older version that says nothing about folders.
                if (p.groups.isNotEmpty()) put("folders", JSONObject(p.folders.toMap()))
                if (p.startedAt > 0) put("startedAt", p.startedAt)
                if (p.finishedAt > 0) put("finishedAt", p.finishedAt)
                if (p.wanted) put("wanted", true)
            }       // left out otherwise, which is also what older versions write

    private fun groupsJson(groups: List<Group>) = JSONArray().also { a -> groups.forEach { a.put(it.toJson()) } }.toString()
    private fun groupsFrom(text: String) = JSONArray(text).let { a -> List(a.length()) { Group.fromJson(a.getJSONObject(it)) } }

    /** The reader's avatar: an emoji on a colour. Null until one is chosen. Belongs to the main thread, like the library. */
    var profile: JSONObject? = runCatching { profileFrom(File(root, "profile.json").readText()) }.getOrNull()
        set(value) {
            field = value
            File(root, "profile.json").writeText(value.toString())
        }

    private fun profileFrom(text: String) = JSONObject(text).let { o ->
        JSONObject().put("emoji", o.getString("emoji")).put("colour", o.getString("colour")).put("at", o.getLong("at"))
    }

    // ---- large parts ----

    /** 0 if this device does not have it. */
    fun version(key: String, part: String): Long = owned {
        val p = page(key)
        when {
            p == null -> 0
            part == "copy" -> if (copyOf(key).exists()) p.savedAt else 0
            part == "cover" -> if (coverOf(key).exists()) p.coverAt else 0
            part == "text" -> if (textOf(key).exists()) 1 else 0
            part == "doc" -> if (docOf(p)?.let { File(it, "source").exists() } == true) 1 else 0
            else -> if (docOf(p)?.let { File(it, "view.pdf").exists() } == true) 1 else 0
        }
    }

    /** The file to upload. A saved page becomes one zip. */
    fun pack(key: String, part: String, temp: File): File? = when (part) {
        "copy" -> {
            val folder = copyOf(key)
            ZipOutputStream(temp.outputStream().buffered()).use { zip ->
                for (f in folder.listFiles().orEmpty().filter { COPY_FILE.matches(it.name) }) {
                    zip.putNextEntry(ZipEntry(f.name))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            temp.takeIf { File(folder, OfflineCopy.INDEX).exists() }
        }
        "cover" -> coverOf(key)
        "text" -> textOf(key)
        "doc" -> owned { page(key)?.let(::docOf) }?.let { File(it, "source") }
        else -> owned { page(key)?.let(::docOf) }?.let { File(it, "view.pdf") }
    }?.takeIf { it.exists() }

    fun store(key: String, part: String, version: Long, from: File) {
        if (part == "copy") {
            val fresh = File(root, "pages/arriving").apply { deleteRecursively(); mkdirs() }
            ZipInputStream(from.inputStream().buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (COPY_FILE.matches(e.name)) File(fresh, e.name).outputStream().use { zip.copyTo(it) }
                }
            }
            if (!File(fresh, OfflineCopy.INDEX).exists()) { fresh.deleteRecursively(); return }
            owned {
                val p = page(key)
                if (p != null) {
                    copyOf(key).deleteRecursively()
                    if (fresh.renameTo(copyOf(key))) { p.savedAt = version; p.wantsCopy = false; p.wanted = false }
                    saveLibrary()
                }
            }
            fresh.deleteRecursively()
            return
        }
        owned {
            val p = page(key) ?: return@owned
            val target = when (part) { "cover" -> coverOf(key); "text" -> textOf(key); "doc" -> File(docOf(p) ?: return@owned, "source"); else -> File(docOf(p) ?: return@owned, "view.pdf") }
            target.parentFile!!.mkdirs()
            val temp = File(target.path + ".arriving")
            from.copyTo(temp, overwrite = true)
            temp.renameTo(target)
            if (part == "cover") p.coverAt = version
            saveLibrary()
        }
    }

    class Conversion(val source: File, val name: String, val mime: String, val kind: String)

    fun toConvert(key: String): Conversion? = owned {
        val p = page(key)?.takeIf { it.kind in Docs.OFFICE } ?: return@owned null
        val home = docOf(p) ?: return@owned null
        val source = File(home, "source")
        val info = runCatching { JSONObject(File(home, "info.json").readText()) }.getOrNull()
        if (info == null || !source.exists() || File(home, "view.pdf").exists() || File(home, "refused").exists()) null
        else Conversion(source, info.optString("name"), info.optString("mime"), p.kind)
    }

    fun refused(key: String, why: String) = owned { page(key)?.let(::docOf)?.let { File(it, "refused").writeText(why) }; Unit }

    /** Deletes what is left of an item that was removed, here or elsewhere. */
    fun erase(key: String) = owned {
        library.removed.keys.filter { InkStore.nameFor(it) == key }.forEach { url ->
            ink.delete(url)
            Docs.hashOf(url)?.let { File(root, "docs/$it").deleteRecursively() }
        }
        copyOf(key).deleteRecursively()
        coverOf(key).delete()
        textOf(key).delete()
        Unit
    }

    companion object {
        /** The key for things that belong to no single item. */
        const val ALL = "library"
        private val COPY_FILE = Regex("""index\.json|f\d+""")
    }
}
