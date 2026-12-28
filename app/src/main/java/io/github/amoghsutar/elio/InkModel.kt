package io.github.amoghsutar.elio

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** One pen sample. Positions are in page units (CSS pixels), so they do not depend on zoom or screen. */
data class InkPoint(val x: Float, val y: Float, val pressure: Float, val timeMs: Long)

/** The text block something belongs to, and where that block was when it was added. */
data class Anchor(val text: String, val occurrence: Int, val x: Float, val y: Float)

/** Anything the reader adds to a page. */
sealed class Mark {
    abstract val color: Int
    /** The point used to find the nearest paragraph. */
    abstract val x: Float
    abstract val y: Float
    var anchor: Anchor? = null

    /** How far the anchor has moved since then. Worked out on screen, never saved. */
    var dx = 0f
    var dy = 0f
    /** In a book: how much larger the text is now than when this was written. The ink grows with it, around its word. */
    var k = 1f
    var hidden = false

    /** Where a point of this mark is on the page now. */
    fun nowX(px: Float) = (anchor?.x ?: 0f).let { it + (px - it) * k + dx }
    fun nowY(py: Float) = (anchor?.y ?: 0f).let { it + (py - it) * k + dy }
    /** True for a highlight that belongs to one word of a book. */
    val onWord get() = this is InkStroke && highlighter && anchor?.text?.startsWith(WORD) == true

    /** The same mark, moved, as a new one that finds its paragraph again. */
    fun moved(byX: Float, byY: Float, colour: Int = color): Mark = when (this) {
        is InkStroke -> InkStroke(colour, size * k, points.map { it.copy(x = nowX(it.x) + byX, y = nowY(it.y) + byY) }, highlighter = highlighter)
        is Note -> Note(comment, nowX(x) + byX, nowY(y) + byY, colour, text)
    }

    companion object { const val WORD = "w:" }
}

class InkStroke(
    override val color: Int,
    val size: Float,
    val points: List<InkPoint>,
    anchor: Anchor? = null,
    val highlighter: Boolean = false,
) : Mark() {
    init { this.anchor = anchor }

    override val x get() = points[0].x
    override val y get() = points[0].y
    val left = points.minOf { it.x } - size
    val top = points.minOf { it.y } - size
    val right = points.maxOf { it.x } + size
    val bottom = points.maxOf { it.y } + size

    /** True if a point on the page is within [radius] of the ink, as it is drawn now. */
    fun touches(pageX: Float, pageY: Float, radius: Float): Boolean {
        if (hidden) return false
        val reach = radius / k + size / 2
        val ax = anchor?.x ?: 0f
        val ay = anchor?.y ?: 0f
        val x = ax + (pageX - dx - ax) / k
        val y = ay + (pageY - dy - ay) / k
        if (x < left - reach || x > right + reach || y < top - reach || y > bottom + reach) return false
        if (points.size == 1) return hypot(points[0].x - x, points[0].y - y) <= reach
        return points.zipWithNext().any { (a, b) -> distance(x, y, a, b) <= reach }
    }

    private fun distance(x: Float, y: Float, a: InkPoint, b: InkPoint): Float {
        val vx = b.x - a.x
        val vy = b.y - a.y
        val len2 = vx * vx + vy * vy
        val t = if (len2 == 0f) 0f else (((x - a.x) * vx + (y - a.y) * vy) / len2).coerceIn(0f, 1f)
        return hypot(a.x + t * vx - x, a.y + t * vy - y)
    }
}

/** Typed text shown on the page, or a comment shown as a small marker. Editing makes a new one, so undo stays simple. */
class Note(
    val comment: Boolean,
    override val x: Float,
    override val y: Float,
    override val color: Int,
    val text: String,
    anchor: Anchor? = null,
) : Mark() {
    init { this.anchor = anchor }
}

/** Everything ELIO keeps about one page. */
class InkDocument(val url: String, val layoutWidth: Int, val marks: MutableList<Mark> = mutableListOf()) {
    val strokes get() = marks.filterIsInstance<InkStroke>()
    val notes get() = marks.filterIsInstance<Note>()
    /** What a reader would count. A highlight in a book is stored word by word, but words in a row are one highlight. */
    val count: Int get() {
        val words = marks.filter { it.onWord }.mapNotNull { it.anchor!!.text.substring(2).substringBefore('@').toIntOrNull() }.toSet()
        return marks.count { !it.onWord } + words.count { it - 1 !in words }
    }

    fun toJson(): String = JSONObject()
        .put("format", FORMAT)
        .put("url", url)
        .put("layoutWidth", layoutWidth)
        .put("strokes", JSONArray().also { all -> strokes.forEach { all.put(json(it)) } })
        .put("notes", JSONArray().also { all -> notes.forEach { all.put(json(it)) } })
        .toString()

    /** Adds what [other] has and this one does not. Positions only match if both use the same page width. */
    fun mergedWith(other: InkDocument): InkDocument? {
        if (other.marks.isEmpty()) return this
        if (marks.isEmpty()) return other
        if (layoutWidth != other.layoutWidth) return null
        return Merge.ink(null, this, other)
    }

    companion object {
        /** 1: strokes only. 2: adds highlighter and notes. */
        const val FORMAT = 2

        private fun json(mark: Mark): JSONObject = when (mark) {
            is InkStroke -> JSONObject().apply {
                put("color", mark.color)
                put("size", mark.size.toDouble())
                if (mark.highlighter) put("highlighter", true)
                putAnchor(mark)
                put("points", JSONArray().also { list ->
                    for (p in mark.points) {
                        list.put(p.x.toDouble()).put(p.y.toDouble()).put(p.pressure.toDouble()).put(p.timeMs)
                    }
                })
            }
            is Note -> JSONObject().apply {
                put("comment", mark.comment).put("x", mark.x.toDouble()).put("y", mark.y.toDouble())
                put("color", mark.color).put("text", mark.text)
                putAnchor(mark)
            }
        }

        private fun JSONObject.putAnchor(mark: Mark) {
            mark.anchor?.let {
                put("anchor", JSONObject().put("text", it.text).put("n", it.occurrence)
                    .put("x", it.x.toDouble()).put("y", it.y.toDouble()))
            }
        }

        private fun JSONObject.anchor() = optJSONObject("anchor")?.let {
            Anchor(it.getString("text"), it.getInt("n"), it.float("x"), it.float("y"))
        }

        private fun JSONObject.float(name: String) = getDouble(name).toFloat()

        /** What makes two marks the same, whichever device they come from. */
        fun identity(mark: Mark): String = json(mark).apply { remove("anchor") }.toString()

        fun fromJson(json: String): InkDocument {
            val o = JSONObject(json)
            require(o.getInt("format") in 1..FORMAT) { "Unknown ink format ${o.getInt("format")}" }
            val marks = mutableListOf<Mark>()
            val strokes = o.getJSONArray("strokes")
            for (i in 0 until strokes.length()) {
                val s = strokes.getJSONObject(i)
                val p = s.getJSONArray("points")
                val points = List(p.length() / 4) { k ->
                    InkPoint(p.getDouble(k * 4).toFloat(), p.getDouble(k * 4 + 1).toFloat(),
                        p.getDouble(k * 4 + 2).toFloat(), p.getLong(k * 4 + 3))
                }
                marks += InkStroke(s.getInt("color"), s.float("size"), points, s.anchor(), s.optBoolean("highlighter"))
            }
            val notes = o.optJSONArray("notes") ?: JSONArray()
            for (i in 0 until notes.length()) {
                val n = notes.getJSONObject(i)
                marks += Note(n.getBoolean("comment"), n.float("x"), n.float("y"), n.getInt("color"), n.getString("text"), n.anchor())
            }
            return InkDocument(o.getString("url"), o.getInt("layoutWidth"), marks)
        }
    }
}

/** One step the reader can undo: some marks went away and others appeared. */
class Change(val removed: List<Mark>, val added: List<Mark>)

class History {
    private val undo = ArrayDeque<Change>()
    private val redo = ArrayDeque<Change>()

    fun did(change: Change) { undo.addLast(change); redo.clear() }
    fun clear() { undo.clear(); redo.clear() }

    fun undo(marks: MutableList<Mark>) = step(undo, redo) { swap(marks, it.added, it.removed) }
    fun redo(marks: MutableList<Mark>) = step(redo, undo) { swap(marks, it.removed, it.added) }

    private fun step(from: ArrayDeque<Change>, to: ArrayDeque<Change>, apply: (Change) -> Unit): Boolean {
        val change = from.removeLastOrNull() ?: return false
        apply(change)
        to.addLast(change)
        return true
    }

    private fun swap(marks: MutableList<Mark>, out: List<Mark>, back: List<Mark>) {
        marks.removeAll(out.toSet())
        marks.addAll(back)
    }
}
