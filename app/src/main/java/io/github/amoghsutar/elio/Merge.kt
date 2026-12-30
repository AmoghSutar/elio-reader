package io.github.amoghsutar.elio

import org.json.JSONArray
import org.json.JSONObject

/**
 * Combines changes made on two devices. [base] is what both had after their last sync, or null the first time.
 * Something missing on one side was deleted there if the base has it, and added on the other side if not.
 */
object Merge {

    fun <T> sets(base: Set<T>?, mine: Collection<T>, theirs: Collection<T>): List<T> {
        val a = mine.toSet()
        val b = theirs.toSet()
        val old = base.orEmpty()
        val all = mine.filter { it in b || it !in old } + theirs.filter { it !in a && it !in old }
        // Same content: take their order too, or two devices would keep correcting each other.
        return if (all.toSet() == b) theirs.distinct() else all
    }

    fun ink(base: InkDocument?, mine: InkDocument, theirs: InkDocument): InkDocument {
        val old = base?.marks?.map(InkDocument::identity)?.toSet()
        val a = LinkedHashMap<String, Mark>().apply { mine.marks.forEach { put(InkDocument.identity(it), it) } }
        val b = LinkedHashMap<String, Mark>().apply { theirs.marks.forEach { put(InkDocument.identity(it), it) } }
        // The anchor may arrive a moment after the stroke. Keep whichever side has it.
        val marks = sets(old, a.keys, b.keys).map { k ->
            val x = a[k]
            val y = b[k]
            if (x == null) y!! else if (y == null || y.anchor == null) x
            else if (x.anchor == null || x.anchor.toString() > y.anchor.toString()) y else x
        }
        val width = when {
            mine.layoutWidth == theirs.layoutWidth -> mine.layoutWidth
            base != null && mine.layoutWidth == base.layoutWidth -> theirs.layoutWidth
            base != null && theirs.layoutWidth == base.layoutWidth -> mine.layoutWidth
            mine.marks.size != theirs.marks.size -> (if (mine.marks.size > theirs.marks.size) mine else theirs).layoutWidth
            else -> maxOf(mine.layoutWidth, theirs.layoutWidth)
        }
        return InkDocument(mine.url, width, marks.toMutableList())
    }

    /** Library entries, or tombstones left by deleting one. */
    fun entry(base: JSONObject?, mine: JSONObject, theirs: JSONObject): JSONObject {
        val gone = listOf(mine, theirs).filter { it.has("removedAt") }.maxOfOrNull { it.getLong("removedAt") }
        val alive = listOf(mine, theirs).filter { !it.has("removedAt") }
        if (alive.isEmpty()) return tombstone(mine.getString("url"), gone!!)
        if (gone != null) {
            val live = alive.single()
            // A deletion wins, unless the page was changed or written on after it.
            return if (gone >= maxOf(live.optLong("changedAt"), live.optLong("notedAt"), live.optLong("added"))) tombstone(live.getString("url"), gone) else live
        }
        val a = mine.optLong("changedAt")
        val b = theirs.optLong("changedAt")
        val newer = if (a != b) (if (a > b) mine else theirs) else if (mine.toString() >= theirs.toString()) mine else theirs
        val read = if (mine.optLong("opened") != theirs.optLong("opened")) (if (mine.optLong("opened") > theirs.optLong("opened")) mine else theirs) else newer
        fun set(o: JSONObject?, name: String) = o?.optJSONArray(name)?.let { x -> List(x.length()) { x.getString(it) } }?.toSet()
        val old = base?.takeIf { !it.has("removedAt") }
        return JSONObject(newer.toString())
            .put("groups", JSONArray(sets(set(old, "groups"), set(mine, "groups").orEmpty(), set(theirs, "groups").orEmpty()).sorted()))
            .put("aliases", JSONArray((set(mine, "aliases").orEmpty() + set(theirs, "aliases").orEmpty()).sorted()))
            .put("opened", read.optLong("opened")).put("progress", read.optDouble("progress", 0.0)).put("place", read.opt("place"))
            .put("added", minOf(mine.optLong("added"), theirs.optLong("added")))
            .put("notedAt", maxOf(mine.optLong("notedAt"), theirs.optLong("notedAt")))
            .put("changedAt", maxOf(a, b))
            .apply {
                // Left out by versions before 0.9, which is not the same as emptied.
                if (!has("folders")) (if (newer === mine) theirs else mine).opt("folders")?.let { put("folders", it) }
                val groups = set(this, "groups").orEmpty()
                optJSONObject("folders")?.let { f -> put("folders", JSONObject().also { o -> f.keys().asSequence().filter { it in groups }.sorted().forEach { g -> o.put(g, f.getString(g)) } }) }
                val started = listOf(mine, theirs).map { it.optLong("startedAt") }.filter { it > 0 }.minOrNull()
                if (started != null) put("startedAt", started)
            }
    }

    /** The avatar. The latest choice wins. */
    fun profile(mine: JSONObject, theirs: JSONObject): JSONObject {
        val a = mine.optLong("at")
        val b = theirs.optLong("at")
        return if (a != b) (if (a > b) mine else theirs) else if (mine.toString() >= theirs.toString()) mine else theirs
    }

    fun tombstone(url: String, at: Long): JSONObject = JSONObject().put("url", url).put("removedAt", at)

    private fun folders(base: List<Folder>?, mine: List<Folder>, theirs: List<Folder>): List<Folder> {
        val old = base?.associateBy { it.name }
        val a = mine.associateBy { it.name }
        val b = theirs.associateBy { it.name }
        return sets(old?.keys, a.keys, b.keys).map { name ->
            val x = a[name]
            val y = b[name]
            if (x == null) y!! else if (y == null || x == y) x else if (x == old?.get(name)) y else if (y == old?.get(name)) x else minOf(x, y, compareBy { it.look })
        }.sortedBy { it.name }
    }

    fun groups(base: List<Group>?, mine: List<Group>, theirs: List<Group>): List<Group> {
        val old = base?.associateBy { it.name }
        val a = mine.associateBy { it.name }
        val b = theirs.associateBy { it.name }
        return sets(old?.keys, a.keys, b.keys).map { name ->
            val x = a[name]
            val y = b[name]
            if (x == null) y!! else if (y == null || x == y) x
            else if (x == old?.get(name)) y else if (y == old?.get(name)) x
            else minOf(x, y, compareBy({ it.colour }, { it.cover }, { it.look })).copy(folders = folders(old?.get(name)?.folders, x.folders, y.folders))
        }
    }
}
