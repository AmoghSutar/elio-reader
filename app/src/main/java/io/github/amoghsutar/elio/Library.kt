package io.github.amoghsutar.elio

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class Status { TO_READ, READING, FINISHED }

/** [cover] is the wallpaper chosen in the home screen, or empty to pick one from the name. */
data class Group(val name: String, val colour: String, val cover: String = "") {
    /** The cover is left out when empty, which is also what older versions write. */
    fun toJson(): JSONObject = JSONObject().put("name", name).put("colour", colour).apply { if (cover.isNotEmpty()) put("cover", cover) }

    companion object {
        val COLOURS = listOf("lime", "violet", "coral", "sky", "pink", "amber")
        fun fromJson(o: JSONObject) = Group(o.getString("name"), o.getString("colour"), o.optString("cover"))
    }
}

/** One entry in the library. */
class Page(var url: String) {
    /** Other addresses that lead here, such as a short link. */
    val aliases = mutableSetOf<String>()
    /** "web", or the kind of an imported file. */
    var kind = "web"
    var title = ""
    /** True once the reader chose the title, so the page's own title no longer replaces it. */
    var renamed = false
    var added = 0L
    var opened = 0L
    var favourite = false
    var status = Status.TO_READ
    val groups = mutableSetOf<String>()
    var progress = 0.0
    /** Where the reader stopped, as reported by elio.js. */
    var place: String? = null
    var savedAt = 0L
    /** Waiting for an offline copy. Survives closing the app. */
    var wantsCopy = false
    /** Added on a computer, which cannot save web pages. The first phone or tablet that sees it does. */
    var wanted = false
    /** The layout width used when saving, or 0. */
    var width = 0
    var notes = 0
    var coverAt = 0L
    /** When title, groups, status or favourite last changed. */
    var changedAt = 0L
    /** When notes on it last changed. */
    var notedAt = 0L

    val key get() = InkStore.nameFor(url)
    val site get() = if (kind == "web") url.substringAfter("://").substringBefore('/').removePrefix("www.") else ""
    val name get() = title.ifBlank { url.substringAfter("://").trimEnd('/') }

    fun toJson(): JSONObject = JSONObject().put("url", url).put("aliases", JSONArray(aliases)).put("kind", kind).put("title", title)
        .put("renamed", renamed).put("added", added).put("opened", opened).put("favourite", favourite).put("status", status.name)
        .put("groups", JSONArray(groups)).put("progress", progress).put("place", place)
        .put("savedAt", savedAt).put("wantsCopy", wantsCopy).put("width", width).put("notes", notes).put("coverAt", coverAt).put("changedAt", changedAt).put("notedAt", notedAt).put("wanted", wanted)

    companion object {
        fun fromJson(o: JSONObject) = Page(o.getString("url")).apply {
            aliases += o.strings("aliases")
            kind = o.optString("kind", "web")
            title = o.optString("title")
            renamed = o.optBoolean("renamed")
            added = o.optLong("added")
            opened = o.optLong("opened")
            favourite = o.optBoolean("favourite")
            status = Status.entries.find { it.name == o.optString("status") } ?: Status.TO_READ
            groups += o.strings("groups") + o.strings("categories")      // the name used in 0.3
            progress = o.optDouble("progress", 0.0)
            place = if (o.isNull("place")) null else o.optString("place")
            savedAt = o.optLong("savedAt")
            wantsCopy = o.optBoolean("wantsCopy")
            wanted = o.optBoolean("wanted")
            width = o.optInt("width")
            notes = o.optInt("notes")
            coverAt = o.optLong("coverAt")
            changedAt = o.optLong("changedAt", added)
            notedAt = o.optLong("notedAt")
        }
    }
}

private fun JSONObject.strings(name: String): List<String> =
    optJSONArray(name)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()

/** All pages and groups. Used on the main thread, except [folderFor]. */
class Library(private val file: File, private val copies: File) {
    val pages = mutableListOf<Page>()
    val groups = mutableListOf<Group>()
    /** Addresses of deleted items and when, so other devices delete them too. */
    val removed = mutableMapOf<String, Long>()

    /** Address to offline copy, for the threads that load pages. Replaced as a whole on every change. */
    @Volatile private var folders: Map<String, File> = emptyMap()

    fun folderFor(url: String): File? = folders[InkStore.pageKey(url)]

    fun find(url: String): Page? = InkStore.pageKey(url).let { key -> pages.find { it.url == key || key in it.aliases } }

    fun add(url: String, now: Long): Page = find(url) ?: Page(InkStore.pageKey(url)).also { it.added = now; it.changedAt = now; pages += it; removed.remove(it.url) }

    fun remove(page: Page, now: Long) { pages.remove(page); removed[page.url] = now }

    /** A save showed that [page] really lives at [url]. Returns the entry to keep. */
    fun moved(page: Page, url: String, now: Long): Page {
        val key = InkStore.pageKey(url)
        if (key == page.url) return page
        removed[page.url] = now
        removed.remove(key)
        page.changedAt = now
        val target = pages.find { it !== page && it.url == key }
        if (target == null) {
            page.aliases += page.url
            page.url = key
            return page
        }
        target.aliases += page.aliases + page.url
        target.groups += page.groups
        target.favourite = target.favourite || page.favourite
        target.changedAt = now
        pages.remove(page)
        return target
    }

    /** Creates a group, or changes the look or name of [old]. */
    fun editGroup(old: String?, name: String, colour: String, now: Long, cover: String = "") {
        val at = groups.indexOfFirst { it.name == (old ?: name) }
        if (at < 0) groups += Group(name, colour, cover) else groups[at] = Group(name, colour, cover)
        if (old != null && old != name) for (p in pages) if (p.groups.remove(old)) { p.groups += name; p.changedAt = now }
    }

    fun deleteGroup(name: String, now: Long) {
        groups.removeAll { it.name == name }
        for (p in pages) if (p.groups.remove(name)) p.changedAt = now
    }

    /** Adds everything from a backup that is not here yet. What is here wins. */
    fun include(other: Library, hasCopy: (String) -> Boolean) {
        groups += other.groups.filter { g -> groups.none { it.name.equals(g.name, ignoreCase = true) } }
        for (p in other.pages) {
            val mine = find(p.url)
            if (mine == null) {
                if (!hasCopy(p.url)) p.savedAt = 0
                pages += p
                removed.remove(p.url)
                continue
            }
            mine.groups += p.groups
            mine.favourite = mine.favourite || p.favourite
            if (mine.title.isBlank()) mine.title = p.title
            if (mine.savedAt == 0L && hasCopy(mine.url)) { mine.savedAt = p.savedAt; mine.width = p.width }
        }
        changed()
    }

    fun changed() {
        folders = pages.filter { it.savedAt > 0 }.flatMap { p ->
            val folder = File(copies, p.key)
            (p.aliases + p.url).map { it to folder }
        }.toMap()
    }

    fun toJson(): String = JSONObject().put("format", 1)
        .put("groups", JSONArray().also { all -> groups.forEach { all.put(it.toJson()) } })
        .put("removed", JSONObject(removed.toMap()))
        .put("pages", JSONArray().also { all -> pages.forEach { all.put(it.toJson()) } }).toString()

    fun read(json: String) {
        val o = JSONObject(json)
        require(o.getInt("format") == 1) { "Unknown library format" }
        val list = o.getJSONArray("pages")
        val read = List(list.length()) { Page.fromJson(list.getJSONObject(it)) }
        val saved = o.optJSONArray("groups")
        val named = if (saved != null) List(saved.length()) { Group.fromJson(saved.getJSONObject(it)) }
            else starters(o.strings("categories"))
        pages.clear()
        pages += read
        groups.clear()
        groups += named
        removed.clear()
        o.optJSONObject("removed")?.let { gone -> for (url in gone.keys()) removed[url] = gone.getLong(url) }
        changed()
    }

    /** The first groups, plus the categories made in 0.3. */
    private fun starters(old: List<String>): List<Group> =
        (listOf("Study", "Leisure", "Work").filter { s -> old.none { it.equals(s, ignoreCase = true) } } + old)
            .mapIndexed { i, name -> Group(name, Group.COLOURS[i % Group.COLOURS.size]) }

    /** Loads the library. If the file is missing or damaged, it is rebuilt from the notes and offline copies. */
    fun load(ink: InkStore, now: Long) {
        if (file.exists()) {
            if (runCatching { read(file.readText()) }.isSuccess) return
            file.renameTo(File(file.parentFile, "library-damaged-$now.json"))
        }
        groups += starters(emptyList())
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
