package io.github.amoghsutar.elio

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** One pen sample. Positions are in page units (CSS pixels), so they do not depend on zoom or screen. */
data class InkPoint(val x: Float, val y: Float, val pressure: Float, val timeMs: Long)

/** The text block a stroke belongs to, and where that block was when the stroke was drawn. */
data class Anchor(val text: String, val occurrence: Int, val x: Float, val y: Float)

class InkStroke(
    val color: Int,
    val size: Float,
    val points: List<InkPoint>,
    var anchor: Anchor? = null,
) {
    /** How far the anchor has moved since the stroke was drawn. Worked out on screen, never saved. */
    var dx = 0f
    var dy = 0f
    var hidden = false

    val left = points.minOf { it.x } - size
    val top = points.minOf { it.y } - size
    val right = points.maxOf { it.x } + size
    val bottom = points.maxOf { it.y } + size

    /** True if a point on the page is within [radius] of the ink, as it is drawn now. */
    fun touches(pageX: Float, pageY: Float, radius: Float): Boolean {
        if (hidden) return false
        val x = pageX - dx
        val y = pageY - dy
        if (x < left - radius || x > right + radius || y < top - radius || y > bottom + radius) return false
        if (points.size == 1) return hypot(points[0].x - x, points[0].y - y) <= radius
        return points.zipWithNext().any { (a, b) -> distance(x, y, a, b) <= radius }
    }

    private fun distance(x: Float, y: Float, a: InkPoint, b: InkPoint): Float {
        val vx = b.x - a.x
        val vy = b.y - a.y
        val len2 = vx * vx + vy * vy
        val t = if (len2 == 0f) 0f else (((x - a.x) * vx + (y - a.y) * vy) / len2).coerceIn(0f, 1f)
        return hypot(a.x + t * vx - x, a.y + t * vy - y)
    }
}

/** Everything ELIO keeps about one page. */
class InkDocument(val url: String, val layoutWidth: Int, val strokes: MutableList<InkStroke> = mutableListOf()) {

    fun toJson(): String = JSONObject()
        .put("format", FORMAT)
        .put("url", url)
        .put("layoutWidth", layoutWidth)
        .put("strokes", JSONArray().also { all ->
            for (s in strokes) all.put(JSONObject().apply {
                put("color", s.color)
                put("size", s.size.toDouble())
                s.anchor?.let {
                    put("anchor", JSONObject().put("text", it.text).put("n", it.occurrence)
                        .put("x", it.x.toDouble()).put("y", it.y.toDouble()))
                }
                put("points", JSONArray().also { list ->
                    for (p in s.points) {
                        list.put(p.x.toDouble()).put(p.y.toDouble()).put(p.pressure.toDouble()).put(p.timeMs)
                    }
                })
            })
        })
        .toString()

    companion object {
        const val FORMAT = 1

        fun fromJson(json: String): InkDocument {
            val o = JSONObject(json)
            require(o.getInt("format") == FORMAT) { "Unknown ink format ${o.getInt("format")}" }
            val strokes = o.getJSONArray("strokes")
            return InkDocument(o.getString("url"), o.getInt("layoutWidth"), MutableList(strokes.length()) { i ->
                val s = strokes.getJSONObject(i)
                val p = s.getJSONArray("points")
                InkStroke(
                    s.getInt("color"),
                    s.getDouble("size").toFloat(),
                    List(p.length() / 4) { k ->
                        InkPoint(p.getDouble(k * 4).toFloat(), p.getDouble(k * 4 + 1).toFloat(),
                            p.getDouble(k * 4 + 2).toFloat(), p.getLong(k * 4 + 3))
                    },
                    s.optJSONObject("anchor")?.let {
                        Anchor(it.getString("text"), it.getInt("n"), it.getDouble("x").toFloat(), it.getDouble("y").toFloat())
                    },
                )
            })
        }
    }
}
