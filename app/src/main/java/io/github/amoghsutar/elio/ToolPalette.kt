package io.github.amoghsutar.elio

import android.content.Context
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The floating toolbar. It can be dragged to any edge of its parent, turns upright at the sides, takes two rows
 * where one does not fit, and folds into a single button. A hand that rests on it while the pen writes does nothing.
 */
class ToolPalette(context: Context, attrs: AttributeSet?) : ViewGroup(context, attrs) {

    enum class Edge { TOP, BOTTOM, LEFT, RIGHT; val upright get() = this == LEFT || this == RIGHT }

    var edge = Edge.BOTTOM
        private set
    /** Where its middle is along that edge, from 0 to 1. */
    var along = .5f
        private set
    var folded = false
        set(value) { if (field != value) { field = value; settle() } }
    /** The part of the parent's top that is taken by the bar with the title. */
    var topInset = 0f
        set(value) { field = value; if (!dragging) place(false) }
    /** The reader moved or folded it. */
    var onChanged: () -> Unit = {}

    fun restore(edge: Edge, along: Float, folded: Boolean) {
        this.edge = edge
        this.along = along
        this.folded = folded
        requestLayout()
    }

    private fun settle() { glide = isLaidOut; requestLayout() }

    // ---- layout ----

    private val dp = resources.displayMetrics.density
    private val margin = 8 * dp
    private val pad = 5 * dp
    private var unit = 0f

    private fun share(v: View) = when (v.id) {
        R.id.grip -> .5f
        R.id.divider1, R.id.divider2 -> .34f
        R.id.colour1, R.id.colour2, R.id.colour3, R.id.size1, R.id.size2, R.id.size3 -> .84f
        else -> 1f
    }

    private var rows: List<List<View>> = emptyList()

    private fun arrange(room: Float) {
        val all = (0 until childCount).map(::getChildAt)
        val (folds, tools) = all.partition { it.id == R.id.current }
        fun fit(row: List<View>) = min(48 * dp, (room - 2 * pad) / row.sumOf { share(it).toDouble() }.toFloat())
        rows = if (folded) listOf(folds) else {
            if (fit(tools) >= 42 * dp) listOf(tools) else {
                val options = tools.indexOfFirst { it.id == R.id.divider1 }
                listOf(tools.take(options) + tools.last(), tools.subList(options + 1, tools.size - 1))
            }
        }
        unit = rows.minOf(::fit)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        arrange(if (edge.upright) h - BAR_DP * dp - 2 * margin else w - 2 * margin)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val shown = rows.any { v in it }
            val side = if (shown) (share(v) * unit).roundToInt() else 0
            val line = v.id == R.id.divider1 || v.id == R.id.divider2
            val long = if (line && shown) (unit / 2).roundToInt() else side
            val thin = if (line && shown) dp.roundToInt() else side
            if (!line) (side * (if (v.id == R.id.grip) .08f else .25f)).roundToInt().let { v.setPadding(it, it, it, it) }
            v.measure(exactly(if (edge.upright) long else thin), exactly(if (edge.upright) thin else long))
        }
        val length = (rows.maxOf { r -> r.sumOf { share(it).toDouble() } } * unit + 2 * pad).roundToInt()
        val depth = (rows.size * unit + 2 * pad).roundToInt()
        if (edge.upright) setMeasuredDimension(depth, length) else setMeasuredDimension(length, depth)
    }

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).let { if (rows.none { row -> it in row }) it.layout(0, 0, 0, 0) }
        val length = (if (edge.upright) b - t else r - l).toFloat()
        rows.forEachIndexed { n, row ->
            var at = (length - row.sumOf { share(it).toDouble() }.toFloat() * unit) / 2
            val across = pad + (n + .5f) * unit
            for (v in row) {
                val middle = at + share(v) * unit / 2
                at += share(v) * unit
                val x = ((if (edge.upright) across else middle) - v.measuredWidth / 2f).roundToInt()
                val y = ((if (edge.upright) middle else across) - v.measuredHeight / 2f).roundToInt()
                v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            }
        }
        if (!dragging) place(glide)
        glide = false
    }

    private var glide = false

    private fun place(smooth: Boolean) {
        val p = parent as? View ?: return
        if (p.width == 0 || measuredWidth == 0) return
        fun within(middle: Float, size: Int, from: Float, to: Float) = (middle - size / 2f).coerceIn(from, maxOf(from, to - size))
        val x = when (edge) {
            Edge.LEFT -> margin
            Edge.RIGHT -> p.width - measuredWidth - margin
            else -> within(along * p.width, measuredWidth, margin, p.width - margin)
        }
        val y = when (edge) {
            Edge.TOP -> topInset + margin
            Edge.BOTTOM -> p.height - measuredHeight - margin
            else -> within(along * p.height, measuredHeight, topInset + margin, p.height - margin)
        }
        animate().cancel()
        if (smooth) animate().translationX(x).translationY(y).setDuration(200).start() else { translationX = x; translationY = y }
        if (!writing) alpha = 1f
    }

    // ---- moving it ----

    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var fromX = 0f
    private var fromY = 0f

    private fun follow(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; fromX = translationX; fromY = translationY; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.rawX - downX, e.rawY - downY) > slop) dragging = true
                if (dragging) { translationX = fromX + e.rawX - downX; translationY = fromY + e.rawY - downY }
            }
            MotionEvent.ACTION_UP -> if (dragging) { dragging = false; drop(e.rawX, e.rawY) }
            MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; place(true) }
        }
        return dragging
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = follow(e)

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { follow(e); return true }

    /** It goes to the edge nearest to the finger. */
    private fun drop(rawX: Float, rawY: Float) {
        val p = parent as View
        val origin = IntArray(2).also(p::getLocationOnScreen)
        val x = rawX - origin[0]
        val y = rawY - origin[1]
        val nearest = listOf(Edge.LEFT to x, Edge.RIGHT to p.width - x, Edge.TOP to y - topInset, Edge.BOTTOM to p.height - y).minByOrNull { it.second }!!.first
        edge = nearest
        along = (if (nearest.upright) y / p.height else x / p.width).coerceIn(0f, 1f)
        settle()
        onChanged()
    }

    // ---- keeping out of the pen's way ----

    private var writing = false
    private var wroteAt = 0L
    private var ignore = false
    private var touched = false
    private val clear = Runnable { if (!writing) animate().alpha(1f).setDuration(200).start() }

    /** Called when the pen touches the page and when it lifts. */
    fun penIsDown(down: Boolean) {
        if (writing == down) return
        writing = down
        removeCallbacks(clear)
        if (!down) {
            wroteAt = SystemClock.uptimeMillis()
            postDelayed(clear, 500)
            return
        }
        animate().alpha(.22f).setDuration(120).start()
        if (touched) {      // the palm was here first
            val now = SystemClock.uptimeMillis()
            MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0).let { super.dispatchTouchEvent(it); it.recycle() }
            touched = false
            ignore = true
        }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        val first = e.actionMasked == MotionEvent.ACTION_DOWN
        if (first) ignore = e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS && (writing || SystemClock.uptimeMillis() - wroteAt < 250)
        touched = !ignore && e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL
        return ignore || super.dispatchTouchEvent(e)
    }

    companion object { const val BAR_DP = 60 }
}
