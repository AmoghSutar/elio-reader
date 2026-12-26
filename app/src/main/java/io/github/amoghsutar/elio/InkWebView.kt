package io.github.amoghsutar.elio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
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

enum class Tool { PEN, ERASER, HAND }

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
    }

    var listener: Listener? = null
    var tool = Tool.PEN
    var penColor = Color.BLACK
    var strokes: List<InkStroke> = emptyList()
        set(value) { field = value; built.keys.retainAll(value.toSet()); invalidate() }

    private class Live(val pointerId: Int, val id: InProgressStrokeId?, val color: Int)
    private class Origin(val scrollX: Int, val scrollY: Int, val scale: Float, val color: Int)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val predictor by lazy { MotionEventPredictor.newInstance(this) }
    private val origins = HashMap<InProgressStrokeId, Origin>()
    private val built = HashMap<InkStroke, Path>()
    private var live: Live? = null
    private var ignoreTouchUntilUp = false

    init { wetInk.addFinishedStrokesListener(this) }

    /** Screen pixels per page unit: screen density times the current zoom. */
    @Suppress("DEPRECATION")
    val pageScale: Float get() = scale

    // ---- input ----

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val index = event.actionIndex
        val type = event.getToolType(index)
        val isPen = type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER

        when (action(event)) {
            MotionEvent.ACTION_DOWN -> {
                ignoreTouchUntilUp = false
                if (isPen && tool != Tool.HAND) { startPen(event, index); return true }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (live == null && isPen && tool != Tool.HAND) {
                    // The pen lands while a finger or palm is already down: drop that gesture.
                    cancelPageTouch(event)
                    ignoreTouchUntilUp = true
                    startPen(event, index)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> live?.let { movePen(it, event); return true }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> live?.let {
                if (event.getPointerId(index) == it.pointerId) {
                    endPen(it, event)
                    ignoreTouchUntilUp = event.pointerCount > 1
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> live?.let { cancelPen(it, event); return true }
        }
        // While the pen is down, everything else is a resting palm.
        if (live != null || ignoreTouchUntilUp) return true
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
        val pointerId = event.getPointerId(index)
        val buttonHeld = event.buttonState and
            (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY) != 0 || event.actionMasked == 211
        if (tool == Tool.ERASER || buttonHeld || event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER) {
            live = Live(pointerId, null, 0)
            erase(event.getX(index), event.getY(index))
            return
        }
        predictor.record(event)
        val id = wetInk.startStroke(event, pointerId, brush(penColor, PEN_SIZE * pageScale, 0.1f))
        origins[id] = Origin(scrollX, scrollY, pageScale, penColor)
        live = Live(pointerId, id, penColor)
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
        if (pen.id != null) wetInk.finishStroke(event, pen.pointerId, pen.id) else listener?.onEraseEnd()
    }

    private fun cancelPen(pen: Live, event: MotionEvent) {
        live = null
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

    // ---- finished strokes ----

    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        for ((id, stroke) in strokes) {
            val o = origins.remove(id) ?: continue
            val inputs = stroke.inputs
            val points = List(inputs.size) { i ->
                val p = inputs.get(i)
                InkPoint((p.x + o.scrollX) / o.scale, (p.y + o.scrollY) / o.scale, p.pressure, p.elapsedTimeMillis)
            }
            if (points.isNotEmpty()) listener?.onStrokeDrawn(InkStroke(o.color, PEN_SIZE, points))
        }
        invalidate()
        wetInk.removeFinishedStrokes(strokes.keys)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = pageScale
        val left = scrollX / s
        val top = scrollY / s
        val right = left + width / s
        val bottom = top + height / s
        for (stroke in strokes) {
            if (stroke.hidden || stroke.right + stroke.dx < left || stroke.left + stroke.dx > right ||
                stroke.bottom + stroke.dy < top || stroke.top + stroke.dy > bottom) continue
            canvas.save()
            canvas.scale(s, s)
            canvas.translate(stroke.dx, stroke.dy)
            paint.color = stroke.color
            canvas.drawPath(built.getOrPut(stroke) { outline(stroke) }, paint)
            canvas.restore()
        }
    }

    /**
     * The shape of a finished stroke as an ordinary filled path.
     *
     * The ink library's own CanvasStrokeRenderer draws a packed mesh, and on some devices (seen on a
     * OnePlus Pad 3) the GPU unpacks part of it wrongly, which leaves tall spikes across the page.
     * The outline has the same shape and does not go through that step.
     */
    private fun outline(stroke: InkStroke): Path {
        val batch = MutableStrokeInputBatch()
        for (p in stroke.points) batch.add(InputToolType.STYLUS, p.x, p.y, p.timeMs, pressure = p.pressure)
        val shape = Stroke(brush(stroke.color, stroke.size, 0.02f), batch).shape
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

    private fun brush(color: Int, size: Float, epsilon: Float) =
        Brush.createWithColorIntArgb(StockBrushes.pressurePen(), color, size, epsilon)

    companion object {
        const val PEN_SIZE = 2.6f      // page units
        const val ERASER_DP = 8f
    }
}
