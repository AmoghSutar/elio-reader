package io.github.amoghsutar.elio

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class Status { TO_READ, READING, FINISHED }

/** One entry in the library. */
class Page(var url: String) {
    /** Other addresses that lead here, such as a short link. */
    val aliases = mutableSetOf<String>()
    var title = ""
    var added = 0L
    var opened = 0L
    var favourite = false
    var status = Status.TO_READ
    val categories = mutableSetOf<String>()
    var progress = 0.0
    /** Where the reader stopped, as reported by elio.js. */
    var place: String? = null
    var savedAt = 0L
    /** The layout width used when saving, or 0. */
    var width = 0
    var notes = 0

    val site get() = url.substringAfter("://").substringBefore('/').removePrefix("www.")
    val name get() = title.ifBlank { url.substringAfter("://").trimEnd('/') }

    fun toJson(): JSONObject = JSONObject().put("url", url).put("aliases", JSONArray(aliases)).put("title", title)
        .put("added", added).put("opened", opened).put("favourite", favourite).put("status", status.name)
        .put("categories", JSONArray(categories)).put("progress", progress).put("place", place)
        .put("savedAt", savedAt).put("width", width).put("notes", notes)

    companion object {
        fun fromJson(o: JSONObject) = Page(o.getString("url")).apply {
            aliases += o.strings("aliases")
            title = o.optString("title")
            added = o.optLong("added")
            opened = o.optLong("opened")
            favourite = o.optBoolean("favourite")
            status = Status.entries.find { it.name == o.optString("status") } ?: Status.TO_READ
            categories += o.strings("categories")
            progress = o.optDouble("progress", 0.0)
            place = if (o.isNull("place")) null else o.optString("place")
            savedAt = o.optLong("savedAt")
            width = o.optInt("width")
            notes = o.optInt("notes")
        }
    }
}

private fun JSONObject.strings(name: String): List<String> =
    optJSONArray(name)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()

/** All pages and categories. Used on the main thread, except [folderFor]. */
class Library(private val file: File, private val copies: File) {
    val pages = mutableListOf<Page>()
    val categories = mutableListOf<String>()

    /** Address to offline copy, for the threads that load pages. Replaced as a whole on every change. */
    @Volatile private var folders: Map<String, File> = emptyMap()

    fun folderFor(url: String): File? = folders[InkStore.pageKey(url)]

    fun find(url: String): Page? = InkStore.pageKey(url).let { key -> pages.find { it.url == key || key in it.aliases } }

    fun add(url: String, now: Long): Page = find(url) ?: Page(InkStore.pageKey(url)).also { it.added = now; pages += it }

    /** A save showed that [page] really lives at [url]. Returns the entry to keep. */
    fun moved(page: Page, url: String): Page {
        val key = InkStore.pageKey(url)
        if (key == page.url) return page
        val target = pages.find { it !== page && it.url == key }
        if (target == null) {
            page.aliases += page.url
            page.url = key
            return page
        }
        target.aliases += page.aliases + page.url
        target.categories += page.categories
        target.favourite = target.favourite || page.favourite
        pages.remove(page)
        return target
    }

    /** Adds everything from a backup that is not here yet. What is here wins. */
    fun include(other: Library, hasCopy: (String) -> Boolean) {
        categories += other.categories - categories.toSet()
        for (p in other.pages) {
            val mine = find(p.url)
            if (mine == null) {
                if (!hasCopy(p.url)) p.savedAt = 0
                pages += p
                continue
            }
            mine.categories += p.categories
            mine.favourite = mine.favourite || p.favourite
            if (mine.title.isBlank()) mine.title = p.title
            if (mine.savedAt == 0L && hasCopy(mine.url)) { mine.savedAt = p.savedAt; mine.width = p.width }
        }
        changed()
    }

    fun changed() {
        folders = pages.filter { it.savedAt > 0 }.flatMap { p ->
            val folder = File(copies, InkStore.nameFor(p.url))
            (p.aliases + p.url).map { it to folder }
        }.toMap()
    }

    fun toJson(): String = JSONObject().put("format", 1).put("categories", JSONArray(categories))
        .put("pages", JSONArray().also { all -> pages.forEach { all.put(it.toJson()) } }).toString()

    fun read(json: String) {
        val o = JSONObject(json)
        require(o.getInt("format") == 1) { "Unknown library format" }
        val list = o.getJSONArray("pages")
        val read = List(list.length()) { Page.fromJson(list.getJSONObject(it)) }
        pages.clear()
        pages += read
        categories.clear()
        categories += o.strings("categories")
        changed()
    }

    /** Loads the library. If the file is missing or damaged, it is rebuilt from the notes and offline copies. */
    fun load(ink: InkStore, now: Long) {
        if (file.exists()) {
            if (runCatching { read(file.readText()) }.isSuccess) return
            file.renameTo(File(file.parentFile, "library-damaged-$now.json"))
        }
        for (doc in ink.all()) if (doc.marks.isNotEmpty()) add(doc.url, now).apply {
            notes = doc.marks.size
            status = Status.READING
        }
        for (folder in copies.listFiles().orEmpty()) {
            val index = runCatching { JSONObject(File(folder, OfflineCopy.INDEX).readText()) }.getOrNull() ?: continue
            if (folder.name != InkStore.nameFor(index.getString("url"))) continue
            add(index.getString("url"), now).apply {
                title = index.optString("title")
                savedAt = index.optLong("savedAt")
                width = index.optInt("width")
            }
        }
        changed()
    }

    fun write(json: String) {
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json)
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
