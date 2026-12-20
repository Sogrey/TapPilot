package top.sogrey.tappilot.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript

/**
 * 事件位置标记层（v0.3.2 单画布方案）：
 * - 一个全屏 overlay 画布绘制所有标记 + 滑动连线，替代每点位一个窗口（性能优化）
 * - 标记可拖动微调，短按打开参数编辑；触摸时命中检测区分点位
 * - 滑动事件显示起点（三角徽标）+ 终点（方块徽标）两个点 + 连线
 * - 多指点击按手指数散开多个点，右下角显示手指序号
 * - 徽标占标记右下角约 1/4 区域、白底描边；主圆跳过右下段给徽标让位
 */
class MarkerLayerController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private enum class MarkerBadge { CLICK, SWIPE_START, SWIPE_END, AREA, DOUBLE, LONG, MULTI, NONE }
    enum class CoordField { X, Y, X2, Y2 }

    /** 一个可视点（纯数据，不持有 View）。 */
    private class VisualMarker(
        val order: Int,
        val badge: MarkerBadge,
        var x: Float,
        var y: Float,
        val coordField: CoordField,
        val fingerIndex: Int = 0,
    )

    private val markers = mutableListOf<VisualMarker>()
    private val lines = mutableListOf<Pair<Pair<Float, Float>, Pair<Float, Float>>>()
    private val lineOrders = mutableMapOf<Int, Int>()
    private var onMovedRef: ((Int, CoordField, Float, Float) -> Unit)? = null
    private var onTapRef: ((Int) -> Unit)? = null
    private var canvasView: MarkerCanvasView? = null
    private var canvasLp: WindowManager.LayoutParams? = null

    val isShown: Boolean get() = canvasView != null

    fun show(script: TapScript, onMoved: (order: Int, field: CoordField, x: Float, y: Float) -> Unit, onTap: ((Int) -> Unit)? = null) {
        clear()
        onMovedRef = onMoved
        onTapRef = onTap
        script.points.forEach { point -> addPointMarkers(point) }
        showCanvas()
    }

    fun refresh(script: TapScript) {
        if (!isShown) return
        show(script, onMovedRef ?: { _, _, _, _ -> }, onTapRef)
    }

    fun clear() {
        canvasView?.let { runCatching { wm.removeView(it) } }
        canvasView = null
        markers.clear()
        lines.clear()
        lineOrders.clear()
        onMovedRef = null
    }

    // ---- 事件 → 可视点 ----

    private fun addPointMarkers(point: TapPoint) {
        when (point.type) {
            ActionType.SWIPE -> {
                val endX = if (point.x2 > 10f) point.x2 else point.x + 200f
                val endY = if (point.y2 > 10f) point.y2 else point.y + 200f
                markers.add(VisualMarker(point.order, MarkerBadge.SWIPE_START, point.x, point.y, CoordField.X))
                markers.add(VisualMarker(point.order, MarkerBadge.SWIPE_END, endX, endY, CoordField.X2))
                lines += (point.x to point.y) to (endX to endY)
                lineOrders[point.order] = lines.size - 1
            }
            ActionType.MULTI_CLICK -> {
                val n = point.fingerCount.coerceIn(2, 5)
                val spread = 14f * appContext.resources.displayMetrics.density
                for (i in 0 until n) {
                    val angle = Math.PI.toFloat() * i / n
                    markers.add(VisualMarker(
                        point.order, MarkerBadge.MULTI,
                        point.x + kotlin.math.cos(angle) * spread,
                        point.y + kotlin.math.sin(angle) * spread,
                        CoordField.X, fingerIndex = i + 1,
                    ))
                }
            }
            else -> {
                if (point.type.hasPosition()) {
                    markers.add(VisualMarker(point.order, badgeFor(point.type), point.x, point.y, CoordField.X))
                }
            }
        }
    }

    private fun badgeFor(type: ActionType): MarkerBadge = when (type) {
        ActionType.SWIPE -> MarkerBadge.NONE
        ActionType.DOUBLE_CLICK -> MarkerBadge.DOUBLE
        ActionType.LONG_PRESS -> MarkerBadge.LONG
        ActionType.MULTI_CLICK -> MarkerBadge.NONE
        ActionType.AREA_CLICK -> MarkerBadge.AREA
        else -> MarkerBadge.CLICK
    }

    // ---- 单画布 ----

    private fun showCanvas() {
        if (canvasView != null) {
            val v = canvasView as MarkerCanvasView
            v.rebuild(markers, lines, canvasLp?.x?.toFloat() ?: 0f, canvasLp?.y?.toFloat() ?: 0f)
            return
        }
        if (markers.isEmpty()) return
        val dm = appContext.resources.displayMetrics
        val view = MarkerCanvasView(appContext)
        // 窗口只覆盖标记 bounding box + padding，不全屏（否则拦截所有触摸）
        val bounds = computeBounds()
        val pad = (50 * dm.density).toInt()
        val lp = WindowManager.LayoutParams(
            (bounds.width() + pad * 2).toInt().coerceAtLeast(1),
            (bounds.height() + pad * 2).toInt().coerceAtLeast(1),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (bounds.left - pad).toInt()
            y = (bounds.top - pad).toInt()
        }
        runCatching { wm.addView(view, lp) }
            .onFailure { android.util.Log.e("TapPilotMarker", "addView canvas failed", it) }
        canvasView = view
        canvasLp = lp
        view.rebuild(markers, lines, lp.x.toFloat(), lp.y.toFloat())
        view.post { view.invalidate() } // 确保布局完成后重绘
    }

    /** 所有标记的外接矩形（pad 加大覆盖徽标超出部分）。 */
    private fun computeBounds(): android.graphics.RectF {
        if (markers.isEmpty()) return android.graphics.RectF(0f, 0f, 1f, 1f)
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE
        var r = Float.MIN_VALUE; var b = Float.MIN_VALUE
        markers.forEach { m ->
            l = minOf(l, m.x); t = minOf(t, m.y)
            r = maxOf(r, m.x); b = maxOf(b, m.y)
        }
        val pad = 60f * appContext.resources.displayMetrics.density
        return android.graphics.RectF(l - pad, t - pad, r + pad, b + pad)
    }

    /**
     * 拖动后四向扩展窗口（不跳画布：移原点时同步 offsetX/offsetY）。
     * 标记拖到窗口外任何方向都扩，确保不被裁剪。
     */
    private fun ensureWindowCovers(marker: VisualMarker) {
        val view = canvasView ?: return
        val lp = canvasLp ?: return
        val dm = appContext.resources.displayMetrics
        val pad = 60f * dm.density
        val left = lp.x.toFloat()
        val top = lp.y.toFloat()
        val right = left + lp.width
        val bottom = top + lp.height
        var newLeft = left; var newTop = top; var newRight = right; var newBottom = bottom
        if (marker.x - pad < left) newLeft = (marker.x - pad)
        if (marker.y - pad < top) newTop = (marker.y - pad)
        if (marker.x + pad > right) newRight = (marker.x + pad)
        if (marker.y + pad > bottom) newBottom = (marker.y + pad)
        if (newLeft != left || newTop != top || newRight != right || newBottom != bottom) {
            lp.x = newLeft.toInt(); lp.y = newTop.toInt()
            lp.width = (newRight - newLeft).toInt().coerceAtLeast(1)
            lp.height = (newBottom - newTop).toInt().coerceAtLeast(1)
            // 同步画布偏移（否则画布内容跳）
            (view as MarkerCanvasView).rebuild(
                markers, lines, newLeft, newTop,
            )
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    /** 运行态切换：运行时标记不可触摸（手势穿透），空闲时可拖拽。 */
    fun setRunMode(running: Boolean) {
        canvasView?.setRunning(running, canvasLp)
    }

    // ---- 画布视图 ----

    private inner class MarkerCanvasView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val markerSize = 44f * density
        private val hitRadius = markerSize * 0.6f

        private val strokeColor = context.getColor(R.color.hub_icon)
        private val fillColor = context.getColor(R.color.marker_fill)
        private val lineColor = 0x667A9B6E.toInt()

        private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2f * density; color = strokeColor
        }
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = strokeColor
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor; textAlign = Paint.Align.CENTER; textSize = 13f * density
            isFakeBoldText = true
        }
        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = 0xE6FFFFFF.toInt()
        }
        private val badgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.2f * density; color = strokeColor
        }
        private val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = strokeColor
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 6f * density
            color = lineColor; strokeCap = Paint.Cap.ROUND
        }

        private var currentMarkers = listOf<VisualMarker>()
        private var currentLines = listOf<Pair<Pair<Float, Float>, Pair<Float, Float>>>()
        private var running = false
        private var offsetX = 0f
        private var offsetY = 0f

        /** 重建数据 + 重绘。offsetX/offsetY = 窗口在屏幕上的左上角坐标。 */
        fun rebuild(markers: List<VisualMarker>, lines: List<Pair<Pair<Float, Float>, Pair<Float, Float>>>, ox: Float = 0f, oy: Float = 0f) {
            currentMarkers = markers
            currentLines = lines
            offsetX = ox
            offsetY = oy
            invalidate()
        }

        fun setRunning(r: Boolean, lp: WindowManager.LayoutParams?) {
            running = r
            val l = lp ?: return
            val nf = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            l.flags = if (r) l.flags or nf else l.flags and nf.inv()
            runCatching { wm.updateViewLayout(this, l) }
        }

        override fun onDraw(canvas: Canvas) {
            // 连线（先画，在标记下层）——坐标减去窗口偏移
            currentLines.forEach { (a, b) ->
                canvas.drawLine(a.first - offsetX, a.second - offsetY, b.first - offsetX, b.second - offsetY, linePaint)
            }
            // 标记
            currentMarkers.forEach { m ->
                drawMarker(canvas, m)
            }
        }

        private fun drawMarker(canvas: Canvas, m: VisualMarker) {
            val c = m.x - offsetX
            val cy = m.y - offsetY
            val r = markerSize * 0.34f
            val centerX = c
            val centerY = cy

            // 半透明纸底
            circlePaint.color = fillColor
            canvas.drawCircle(centerX, centerY, r, circlePaint)
            // 完整圆环（徽标在圆外，不需要缺口）
            ringPaint.strokeWidth = 2f * density
            ringPaint.color = strokeColor
            canvas.drawCircle(centerX, centerY, r, ringPaint)

            // 十字刻线
            val inner = r * 0.55f
            val outer = r * 1.25f
            canvas.drawLine(centerX, centerY - outer, centerX, centerY - inner, tickPaint)
            canvas.drawLine(centerX, centerY + inner, centerX, centerY + outer, tickPaint)
            canvas.drawLine(centerX - outer, centerY, centerX - inner, centerY, tickPaint)
            canvas.drawLine(centerX + inner, centerY, centerX + outer, centerY, tickPaint)

            // 序号
            val y = centerY - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText((m.order + 1).toString(), centerX, y, textPaint)

            // 右下角徽标
            drawBadge(canvas, centerX, centerY, r, m)
        }

        private fun drawBadge(canvas: Canvas, cx: Float, cy: Float, r: Float, m: VisualMarker) {
            val br = r * 0.42f // 徽标半径（缩小，紧贴圆）
            // 徽标在圆外右下角（参考图：圆外、轻微邻接）
            val bx = cx + r + br * 0.3f
            val by = cy + r + br * 0.3f
            if (m.badge == MarkerBadge.NONE || m.badge == MarkerBadge.CLICK) return
            // 白底圆（双击不要白底，只要两个点）
            if (m.badge != MarkerBadge.DOUBLE) {
                canvas.drawCircle(bx, by, br, badgeBgPaint)
                canvas.drawCircle(bx, by, br, badgeRingPaint)
            }
            when (m.badge) {
                MarkerBadge.SWIPE_START -> {
                    val path = Path().apply {
                        moveTo(bx - br * 0.5f, by - br * 0.45f)
                        lineTo(bx + br * 0.55f, by)
                        lineTo(bx - br * 0.5f, by + br * 0.45f)
                        close()
                    }
                    canvas.drawPath(path, badgeFillPaint)
                }
                MarkerBadge.SWIPE_END, MarkerBadge.AREA -> {
                    canvas.drawRect(bx - br * 0.45f, by - br * 0.45f, bx + br * 0.45f, by + br * 0.45f, badgeFillPaint)
                }
                MarkerBadge.DOUBLE -> {
                    canvas.drawCircle(bx - br * 0.32f, by, br * 0.24f, badgeFillPaint)
                    canvas.drawCircle(bx + br * 0.32f, by, br * 0.24f, badgeFillPaint)
                }
                MarkerBadge.LONG -> {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE; strokeWidth = 1.6f * density
                        strokeCap = Paint.Cap.ROUND; color = strokeColor
                    }
                    canvas.drawLine(bx, by - br * 0.45f, bx, by + br * 0.1f, p)
                    canvas.drawLine(bx, by + br * 0.45f, bx, by + br * 0.1f, p)
                    canvas.drawLine(bx - br * 0.35f, by + br * 0.45f, bx + br * 0.35f, by + br * 0.45f, p)
                }
                MarkerBadge.MULTI -> {
                    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = strokeColor; textAlign = Paint.Align.CENTER
                        textSize = 10f * density; isFakeBoldText = true
                    }
                    canvas.drawText(m.fingerIndex.toString(), bx, by + 3.5f * density, tp)
                }
                MarkerBadge.NONE, MarkerBadge.CLICK -> Unit
            }
        }

        // ---- 触摸：命中检测 → 拖拽/短按 ----

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (running) return false // 运行态穿透
            val action = event.actionMasked
            val x = event.rawX
            val y = event.rawY

            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    // 命中检测：从后往前（后绘制的在上层）
                    val hit = markers.indexOfLast { m ->
                        kotlin.math.hypot(m.x - x, m.y - y) < hitRadius
                    }
                    if (hit < 0) return false
                    val m = markers[hit]
                    dragMarker = m
                    dragOrder = m.order
                    dragField = m.coordField
                    downRawX = x; downRawY = y
                    dragStartX = m.x; dragStartY = m.y
                    dragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val m = dragMarker ?: return false
                    if (!dragging && (kotlin.math.abs(x - downRawX) > 4f * density ||
                            kotlin.math.abs(y - downRawY) > 4f * density)
                    ) dragging = true
                    if (dragging) {
                        m.x = dragStartX + (x - downRawX)
                        m.y = dragStartY + (y - downRawY)
                        // 连线实时跟随
                        updateLineFor(dragOrder, dragField, m.x, m.y)
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val m = dragMarker
                    if (m != null) {
                        if (dragging) {
                            onMovedRef?.invoke(dragOrder, dragField, m.x, m.y)
                            // 松手后扩展窗口（不在拖动中调，避免打断触摸序列）
                            ensureWindowCovers(m)
                        } else {
                            onTapRef?.invoke(dragOrder)
                        }
                    }
                    dragMarker = null
                    return true
                }
                else -> return false
            }
        }

        private var dragMarker: VisualMarker? = null
        private var dragOrder = -1
        private var dragField = CoordField.X
        private var downRawX = 0f
        private var downRawY = 0f
        private var dragStartX = 0f
        private var dragStartY = 0f
        private var dragging = false

        /** 拖动后同步连线端点。 */
        private fun updateLineFor(order: Int, field: CoordField, x: Float, y: Float) {
            val idx = lineOrders[order] ?: return
            val (a, b) = lines.getOrNull(idx) ?: return
            lines[idx] = when (field) {
                CoordField.X, CoordField.Y -> (x to y) to b
                CoordField.X2, CoordField.Y2 -> a to (x to y)
            }
        }
    }

    companion object {
        private fun ActionType.hasPosition(): Boolean = when (this) {
            ActionType.DELAY, ActionType.BACK, ActionType.HOME -> false
            else -> true
        }

        @Volatile
        private var instance: MarkerLayerController? = null

        fun get(context: Context): MarkerLayerController =
            instance ?: synchronized(this) {
                instance ?: MarkerLayerController(context).also { instance = it }
            }
    }
}
