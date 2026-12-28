package io.github.amoghsutar.elio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebView
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.geometry.MutableVec
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import kotlin.math.hypot
import kotlin.math.min

enum class Tool {
    PEN, HIGHLIGHTER, TEXT, COMMENT, ERASER, LASSO, HAND;
    val placesNotes get() = this == TEXT || this == COMMENT
}

/**
 * A web page you can write on. The stylus writes and fingers scroll or zoom.
 *
 * The stroke under the pen is drawn by [wetInk], which goes to the screen by a faster route than
 * normal views. Finished strokes are drawn here, right after the page itself and with the same
 * scroll position, so the ink cannot slide against the text.
 */
@SuppressLint("ViewConstructor")
class InkWebView(context: Context, private val wetInk: InProgressStrokesView) : WebView(context),
    InProgressStrokesFinishedListener {

    interface Listener {
        fun onStrokeDrawn(stroke: InkStroke)
        fun onErase(pageX: Float, pageY: Float, radius: Float)
        fun onEraseEnd()
        /** A tap on [note], or on an empty spot while a note tool is chosen. */
        fun onTap(note: Note?, pageX: Float, pageY: Float)
        fun onNoteMoved(note: Note, byX: Float, byY: Float)
        fun onScrolled()
        /** The lasso caught something, or let go of it. */
        fun onSelected(marks: Set<Mark>)
        fun onSelectionMoved(marks: Set<Mark>, byX: Float, byY: Float)
        /** The pen went down on the page, or lifted. */
        fun onPen(down: Boolean)
        /** One finger moves the page [up], towards its end, or back down. */
        fun onFingerMoved(up: Boolean)
    }

    var listener: Listener? = null
    /** True while the pen is down or a note is being dragged. */
    val isWriting get() = live != null || drag != null || loop != null
    /** Leaves the notes out, for taking a cover picture. */
    var hideInk = false

    /** Turns the page and its ink dark. Colours keep their hue, only light and dark swap. */
    var night = false
        set(value) {
            field = value
            setLayerType(if (value) LAYER_TYPE_HARDWARE else LAYER_TYPE_NONE, if (value) Paint().apply { colorFilter = ColorMatrixColorFilter(NIGHT) } else null)
        }
    var tool = Tool.PEN
        set(value) { field = value; if (value != Tool.LASSO) select(emptySet()) }
    var penColor = Color.BLACK
    var penSize = 2.6f                 // page units
    var highlighterColor = Color.YELLOW
    var highlighterSize = 22f

    var marks: List<Mark> = emptyList()
        set(value) {
            field = value
            strokes = value.filterIsInstance<InkStroke>().sortedBy { !it.highlighter }   // pen on top
            notes = value.filterIsInstance<Note>()
            built.keys.retainAll(strokes.toSet())
            layouts.keys.retainAll(notes.toSet())
            if (selected.isNotEmpty()) select(selected.filter { it in value }.toSet())
            invalidate()
        }
    private var strokes: List<InkStroke> = emptyList()
    private var notes: List<Note> = emptyList()

    private class Live(val pointerId: Int, val id: InProgressStrokeId?)
    private class Origin(val scrollX: Int, val scrollY: Int, val scale: Float, val color: Int, val size: Float, val highlighter: Boolean)

    /** A pen or finger that is tapping a spot or dragging a note. */
    private class Drag(val pointerId: Int, val note: Note?, val startX: Float, val startY: Float) {
        var moved = false
        var byX = 0f
        var byY = 0f
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val predictor by lazy { MotionEventPredictor.newInstance(this) }
    private val origins = HashMap<InProgressStrokeId, Origin>()
    private val built = HashMap<InkStroke, Path>()
    private var live: Live? = null
    /** For the emulator tests: pen strokes started, ended and handed back by the ink library. */
    val penCounts = IntArray(3)
    private var ignoreTouchUntilUp = false
    private var drag: Drag? = null
    private var fingerDown: Pair<Float, Float>? = null
    /** How far the bar pushes the page down, now and when this touch began. */
    private val shift get() = (parent as? android.view.View)?.translationY ?: 0f
    private var heldAt = 0f
    /** Where on the screen one finger was when the bar last heard from it, or null. */
    private var fingerY: Float? = null
    private val far = 28 * resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val layouts = HashMap<Note, StaticLayout>()
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = BlendMode.MULTIPLY }

    init {
        wetInk.addFinishedStrokesListener(this)
        // Android would otherwise offer to turn pen strokes near a text field of the page into typed letters.
        if (android.os.Build.VERSION.SDK_INT >= 33) isAutoHandwritingEnabled = false
    }

    /** Screen pixels per page unit: screen density times the current zoom. */
    @Suppress("DEPRECATION")
    val pageScale: Float get() = scale

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        listener?.onScrolled()
    }

    // ---- input ----

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val index = event.actionIndex
        val type = event.getToolType(index)
        val isPen = type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER

        if (lasso(event, index, isPen)) return true
        when (action(event)) {
            MotionEvent.ACTION_DOWN -> {
                ignoreTouchUntilUp = false
                drag = null
                val note = noteAt(event.x, event.y)
                if (tool.placesNotes && (isPen || note != null)) {
                    cancelPageTouch(event)
                    drag = Drag(event.getPointerId(0), note, event.x, event.y)
                    return true
                }
                fingerDown = event.x to event.y
                fingerY = event.rawY
                heldAt = shift
                if (isPen && tool != Tool.HAND) { startPen(event, index); return true }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                fingerDown = null
                fingerY = null
                if (drag != null) return true
                if (live == null && isPen && tool != Tool.HAND && !tool.placesNotes) {
                    // The pen lands while a finger or palm is already down: drop that gesture.
                    cancelPageTouch(event)
                    ignoreTouchUntilUp = true
                    startPen(event, index)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                live?.let { movePen(it, event); return true }
                drag?.let { moveNote(it, event); return true }
                fingerDown?.let { (x, y) -> if (hypot(event.x - x, event.y - y) > slop) fingerDown = null }
                fingerY?.let { if (kotlin.math.abs(event.rawY - it) > far) { listener?.onFingerMoved(up = event.rawY < it); fingerY = event.rawY } }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                live?.let {
                    if (event.getPointerId(index) == it.pointerId) {
                        endPen(it, event)
                        ignoreTouchUntilUp = event.pointerCount > 1
                    }
                    return true
                }
                drag?.let {
                    if (event.getPointerId(index) == it.pointerId) {
                        dropNote(it)
                        ignoreTouchUntilUp = event.pointerCount > 1
                    }
                    return true
                }
                if (fingerDown != null && event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()) {
                    val note = noteAt(event.x, event.y)
                    // Comments open with a finger tap whatever the tool. Text opens only with a note tool.
                    if (tool.placesNotes || note?.comment == true) {
                        cancelPageTouch(event)
                        tapped(note, event.x, event.y)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                fingerDown = null
                live?.let { cancelPen(it, event); return true }
                drag?.let { drag = null; invalidate(); return true }
            }
        }
        // While the pen is down, everything else is a resting palm.
        if (live != null || ignoreTouchUntilUp) return true
        // The page slides while the bar hides. The browser must not take that for a movement of the finger.
        event.offsetLocation(0f, shift - heldAt)
        return super.onTouchEvent(event)
    }

    /** Samsung reports 211 to 213 instead of down, up and move while the S Pen button is held. */
    private fun action(event: MotionEvent) = when (event.actionMasked) {
        211 -> MotionEvent.ACTION_DOWN
        212 -> MotionEvent.ACTION_UP
        213 -> MotionEvent.ACTION_MOVE
        else -> event.actionMasked
    }

    private fun startPen(event: MotionEvent, index: Int) {
        cancelPageTouch(event)   // also stops a page that is still gliding
        requestUnbufferedDispatch(event)
        fingerY = null
        listener?.onPen(true)
        val pointerId = event.getPointerId(index)
        val buttonHeld = event.buttonState and
            (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY) != 0 || event.actionMasked == 211
        if (tool == Tool.ERASER || buttonHeld || event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER) {
            live = Live(pointerId, null)
            erase(event.getX(index), event.getY(index))
            return
        }
        predictor.record(event)
        val marker = tool == Tool.HIGHLIGHTER
        val color = if (marker) highlighterColor else penColor
        val size = if (marker) highlighterSize else penSize
        val wetColor = (if (marker) seeThrough(color) else color).let { if (night) atNight(it) else it }
        val id = wetInk.startStroke(event, pointerId, brush(wetColor, size * pageScale, 0.1f, marker))
        penCounts[0]++
        origins[id] = Origin(scrollX, scrollY, pageScale, color, size, marker)
        live = Live(pointerId, id)
    }

    private fun movePen(pen: Live, event: MotionEvent) {
        val index = event.findPointerIndex(pen.pointerId)
        if (index < 0) return
        if (pen.id == null) {
            for (h in 0 until event.historySize) erase(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
            erase(event.getX(index), event.getY(index))
            return
        }
        predictor.record(event)
        val predicted = predictor.predict()
        try {
            wetInk.addToStroke(event, pen.pointerId, pen.id, predicted)
        } finally {
            predicted?.recycle()
        }
    }

    private fun endPen(pen: Live, event: MotionEvent) {
        live = null
        listener?.onPen(false)
        if (pen.id != null) penCounts[1]++
        if (pen.id != null) wetInk.finishStroke(event, pen.pointerId, pen.id) else listener?.onEraseEnd()
    }

    private fun cancelPen(pen: Live, event: MotionEvent) {
        live = null
        listener?.onPen(false)
        if (pen.id != null) {
            wetInk.cancelStroke(pen.id, event)
            origins.remove(pen.id)
        } else listener?.onEraseEnd()
    }

    private fun cancelPageTouch(event: MotionEvent) {
        for (what in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL)) {
            val e = MotionEvent.obtain(event.downTime, event.eventTime, what, event.x, event.y, 0)
            super.onTouchEvent(e)
            e.recycle()
        }
    }

    private fun erase(x: Float, y: Float) {
        val s = pageScale
        listener?.onErase((x + scrollX) / s, (y + scrollY) / s, ERASER_DP * resources.displayMetrics.density / s)
    }

    // ---- lasso ----

    var selected: Set<Mark> = emptySet()
        private set
    /** The pen while it draws the loop, or moves what the loop caught. Points in page units. */
    private class Loop(val pointerId: Int, val moving: Boolean, val points: MutableList<Pair<Float, Float>>) { var byX = 0f; var byY = 0f }
    private var loop: Loop? = null
    private val dashes = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = LASSO }

    fun select(marks: Set<Mark>) {
        if (marks == selected) return
        selected = marks
        listener?.onSelected(marks)
        invalidate()
    }

    /** What the selection covers now, in page units. */
    private fun frame(): RectF? = selected.filter { !it.hidden }.map(::boxOf).reduceOrNull { a, b -> a.apply { union(b) } }?.apply { inset(-8f, -8f) }

    fun boxOf(m: Mark): RectF = when (m) {
        is InkStroke -> RectF(m.nowX(m.left), m.nowY(m.top), m.nowX(m.right), m.nowY(m.bottom))
        is Note -> (if (m.comment) MARKER to MARKER else layout(m).run { width.toFloat() to height.toFloat() }).let { (w, h) -> RectF(m.nowX(m.x), m.nowY(m.y), m.nowX(m.x) + w, m.nowY(m.y) + h) }
    }

    /** True if the pen is busy with the lasso. Fingers go on scrolling. */
    private fun lasso(event: MotionEvent, index: Int, isPen: Boolean): Boolean {
        fun at(i: Int) = (event.getX(i) + scrollX) / pageScale to (event.getY(i) + scrollY) / pageScale
        val now = loop
        when (action(event)) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (now != null) return true
                if (tool != Tool.LASSO || !isPen) return false
                cancelPageTouch(event)
                val p = at(index)
                val moving = frame()?.contains(p.first, p.second) == true
                if (!moving) select(emptySet())
                loop = Loop(event.getPointerId(index), moving, mutableListOf(p))
                listener?.onPen(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (now == null) return false
                val i = event.findPointerIndex(now.pointerId)
                if (i >= 0) {
                    for (h in 0 until event.historySize) now.points += (event.getHistoricalX(i, h) + scrollX) / pageScale to (event.getHistoricalY(i, h) + scrollY) / pageScale
                    now.points += at(i)
                    if (now.moving) { now.byX = now.points.last().first - now.points[0].first; now.byY = now.points.last().second - now.points[0].second }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (now == null) return false
                val cancelled = action(event) == MotionEvent.ACTION_CANCEL
                if (!cancelled && event.getPointerId(index) != now.pointerId) return true
                loop = null
                ignoreTouchUntilUp = event.pointerCount > 1
                listener?.onPen(false)
                if (!cancelled) {
                    now.points += at(index)
                    if (now.moving) { now.byX = now.points.last().first - now.points[0].first; now.byY = now.points.last().second - now.points[0].second }
                    if (!now.moving) select(inside(now.points))
                    else if (hypot(now.byX, now.byY) * pageScale > slop) listener?.onSelectionMoved(selected, now.byX, now.byY)
                }
                invalidate()
                return true
            }
        }
        return now != null
    }

    /** What lies mostly inside the loop. A tap takes what is under it. */
    private fun inside(loop: List<Pair<Float, Float>>): Set<Mark> {
        val visible = marks.filter { !it.hidden }
        val wide = loop.maxOf { it.first } - loop.minOf { it.first }
        val high = loop.maxOf { it.second } - loop.minOf { it.second }
        if (wide < 10 && high < 10) {
            val (x, y) = loop[0]
            return setOfNotNull(visible.lastOrNull { if (it is InkStroke) it.touches(x, y, 6f) else boxOf(it).contains(x, y) })
        }
        fun within(x: Float, y: Float): Boolean {
            var odd = false
            var j = loop.lastIndex
            for (i in loop.indices) {
                val (ax, ay) = loop[i]; val (bx, by) = loop[j]
                if ((ay > y) != (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) odd = !odd
                j = i
            }
            return odd
        }
        return visible.filter { m ->
            if (m is InkStroke) m.points.count { within(m.nowX(it.x), m.nowY(it.y)) } * 2 > m.points.size
            else boxOf(m).let { within(it.centerX(), it.centerY()) }
        }.toSet()
    }

    private fun drawLasso(canvas: Canvas) {
        val s = pageScale
        val dp = resources.displayMetrics.density
        dashes.strokeWidth = 1.8f * dp
        dashes.pathEffect = DashPathEffect(floatArrayOf(6 * dp, 5 * dp), 0f)
        loop?.takeIf { !it.moving }?.let { l ->
            canvas.drawPath(Path().apply { l.points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * s, y * s) else lineTo(x * s, y * s) } }, dashes)
        }
        frame()?.let { f ->
            val x = loop?.byX ?: 0f; val y = loop?.byY ?: 0f
            canvas.drawRoundRect((f.left + x) * s, (f.top + y) * s, (f.right + x) * s, (f.bottom + y) * s, 10 * dp, 10 * dp, dashes)
        }
    }

    // ---- notes ----

    private fun moveNote(d: Drag, event: MotionEvent) {
        val i = event.findPointerIndex(d.pointerId)
        if (i < 0) return
        val x = event.getX(i) - d.startX
        val y = event.getY(i) - d.startY
        if (hypot(x, y) > slop) d.moved = true
        if (!d.moved) return
        d.byX = x / pageScale
        d.byY = y / pageScale
        invalidate()
    }

    private fun dropNote(d: Drag) {
        drag = null
        if (!d.moved) tapped(d.note, d.startX, d.startY)
        else if (d.note != null) listener?.onNoteMoved(d.note, d.byX, d.byY)
        invalidate()
    }

    private fun tapped(note: Note?, x: Float, y: Float) {
        listener?.onTap(note, (x + scrollX) / pageScale, (y + scrollY) / pageScale)
    }

    private fun noteAt(viewX: Float, viewY: Float): Note? {
        val x = (viewX + scrollX) / pageScale
        val y = (viewY + scrollY) / pageScale
        val reach = 6 * resources.displayMetrics.density / pageScale
        return notes.lastOrNull {
            val (w, h) = if (it.comment) MARKER to MARKER else layout(it).run { width.toFloat() to height.toFloat() }
            val left = it.nowX(it.x)
            val top = it.nowY(it.y)
            !it.hidden && x in left - reach..left + w + reach && y in top - reach..top + h + reach
        }
    }

    fun layout(note: Note) = layouts.getOrPut(note) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textSize = TEXT_SIZE; color = note.color }
        val longest = note.text.lines().maxOf { StaticLayout.getDesiredWidth(it, paint) }
        StaticLayout.Builder.obtain(note.text, 0, note.text.length, paint, min(longest + 2, TEXT_WIDTH).toInt().coerceAtLeast(1)).build()
    }

    private fun drawNote(canvas: Canvas, note: Note) {
        val d = drag?.takeIf { it.note === note }
        canvas.save()
        canvas.scale(pageScale, pageScale)
        val l = loop?.takeIf { note in selected }
        canvas.translate(note.nowX(note.x) + (d?.byX ?: l?.byX ?: 0f), note.nowY(note.y) + (d?.byY ?: l?.byY ?: 0f))
        if (note.comment) {
            paint.color = MARKER_FILL
            canvas.drawPath(MARKER_SHAPE, paint)
            paint.color = MARKER_LINES
            canvas.drawRect(6f, 7f, 18f, 8.6f, paint)
            canvas.drawRect(6f, 11f, 14f, 12.6f, paint)
        } else layout(note).draw(canvas)
        canvas.restore()
    }

    // ---- finished strokes ----

    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        penCounts[2] += strokes.size
        for ((id, stroke) in strokes) {
            val o = origins.remove(id) ?: continue
            val inputs = stroke.inputs
            val points = List(inputs.size) { i ->
                val p = inputs.get(i)
                InkPoint((p.x + o.scrollX) / o.scale, (p.y + o.scrollY) / o.scale, p.pressure, p.elapsedTimeMillis)
            }
            if (points.isNotEmpty()) listener?.onStrokeDrawn(InkStroke(o.color, o.size, points, highlighter = o.highlighter))
        }
        invalidate()
        wetInk.removeFinishedStrokes(strokes.keys)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (hideInk) return
        val s = pageScale
        val left = scrollX / s
        val top = scrollY / s
        val right = left + width / s
        val bottom = top + height / s
        val moved = loop
        fun seen(m: InkStroke): Boolean {
            if (m.hidden) return false
            val x = if (moved != null && m in selected) moved.byX else 0f
            val y = if (moved != null && m in selected) moved.byY else 0f
            return m.nowX(m.right) + x >= left && m.nowX(m.left) + x <= right && m.nowY(m.bottom) + y >= top && m.nowY(m.top) + y <= bottom
        }
        // The words of one highlight are drawn together, or the colour would be darker where they meet.
        val (words, others) = strokes.filter(::seen).partition { it.onWord }
        if (words.isNotEmpty()) canvas.saveLayer(null, highlightPaint.apply { color = Color.BLACK })
        for ((n, stroke) in (words + others).withIndex()) {
            if (n == words.size && n > 0) canvas.restore()
            canvas.save()
            canvas.scale(s, s)
            if (moved != null && stroke in selected) canvas.translate(moved.byX, moved.byY)
            canvas.translate(stroke.nowX(0f), stroke.nowY(0f))
            canvas.scale(stroke.k, stroke.k)
            // Multiply keeps the words dark under the highlighter, like real ink on paper.
            val p = if (stroke.highlighter && !stroke.onWord) highlightPaint else paint
            p.color = stroke.color
            canvas.drawPath(built.getOrPut(stroke) { outline(stroke) }, p)
            canvas.restore()
        }
        if (words.isNotEmpty() && others.isEmpty()) canvas.restore()
        for (note in notes) if (!note.hidden) drawNote(canvas, note)
        if (tool == Tool.LASSO) drawLasso(canvas)
    }

    /**
     * The shape of a finished stroke as an ordinary filled path.
     *
     * The ink library's own CanvasStrokeRenderer draws a packed mesh, and on some devices (seen on a
     * OnePlus Pad 3) the GPU unpacks part of it wrongly, which leaves tall spikes across the page.
     * The outline has the same shape and does not go through that step.
     */
    fun outline(stroke: InkStroke): Path {
        // Words of a highlight in a book are plain bars, so they join without gaps.
        if (stroke.onWord && stroke.points.size == 2) return Path().apply {
            val (a, b) = stroke.points
            addRect(a.x - stroke.size * WORD_END, a.y - stroke.size / 2, b.x + stroke.size * WORD_END, a.y + stroke.size / 2, Path.Direction.CW)
        }
        val batch = MutableStrokeInputBatch()
        for (p in stroke.points) batch.add(InputToolType.STYLUS, p.x, p.y, p.timeMs, pressure = p.pressure)
        val shape = Stroke(brush(stroke.color, stroke.size, 0.02f, stroke.highlighter), batch).shape
        val path = Path().apply { fillType = Path.FillType.WINDING }
        val v = MutableVec()
        for (group in 0 until shape.getRenderGroupCount()) for (o in 0 until shape.getOutlineCount(group)) {
            for (i in 0 until shape.getOutlineVertexCount(group, o)) {
                shape.populateOutlinePosition(group, o, i, v)
                if (i == 0) path.moveTo(v.x, v.y) else path.lineTo(v.x, v.y)
            }
            path.close()
        }
        return path
    }

    private fun brush(color: Int, size: Float, epsilon: Float, highlighter: Boolean) = Brush.createWithColorIntArgb(
        if (highlighter) StockBrushes.highlighter() else StockBrushes.pressurePen(), color, size, epsilon)

    /** The half see-through colour that looks like [c] on white, for the stroke still under the pen. */
    private fun seeThrough(c: Int): Int {
        fun part(v: Int) = (255 - (255 - v) * 2).coerceIn(0, 255)
        return Color.argb(128, part(Color.red(c)), part(Color.green(c)), part(Color.blue(c)))
    }

    /** The stroke under the pen is drawn outside the page, so it needs the night colour worked out. */
    private fun atNight(c: Int): Int {
        val v = floatArrayOf(Color.red(c).toFloat(), Color.green(c).toFloat(), Color.blue(c).toFloat())
        fun row(i: Int) = (0..2).sumOf { (NIGHT[i * 5 + it] * v[it]).toDouble() }.plus(NIGHT[i * 5 + 4]).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(c), row(0), row(1), row(2))
    }

    companion object {
        /** Inverts, then turns the hue back by half a circle. White becomes a soft near-black. */
        private val NIGHT = floatArrayOf(
            0.52f, -1.29f, -0.13f, 0f, 248f,
            -0.39f, -0.38f, -0.13f, 0f, 248f,
            -0.39f, -1.29f, 0.78f, 0f, 248f,
            0f, 0f, 0f, 1f, 0f)
        const val ERASER_DP = 8f
        const val TEXT_SIZE = 18f      // page units, like the rest below
        const val TEXT_WIDTH = 320f
        const val MARKER = 24f
        /** How far a word's bar reaches past its two points, as a part of its height. */
        const val WORD_END = .24f
        private const val LASSO = 0xFF8B6CFF.toInt()
        private const val MARKER_FILL = 0xFFF2A51F.toInt()
        private const val MARKER_LINES = 0xFF2B2118.toInt()
        private val MARKER_SHAPE = Path().apply {
            addRoundRect(1f, 2f, 23f, 18f, 4f, 4f, Path.Direction.CW)
            moveTo(6f, 17f); lineTo(6f, 23f); lineTo(12f, 17f); close()
        }
    }
}
