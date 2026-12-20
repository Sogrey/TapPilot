package top.sogrey.tappilot.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript

/**
 * 事件位置标记层（v0.3.2）：
 * - 每点位一个小 overlay 窗口（只覆盖标记本身，不拦截其他区域）
 * - 连线层单独一个全屏窗口（FLAG_NOT_TOUCHABLE，不拦截触摸）
 * - 标记可拖动微调，短按打开参数编辑
 * - 滑动事件显示起点+终点+连线；多指散开多个点带手指序号
 * - 徽标：圆内右下 1/4 超小号文字（双/长/起/终/区/N指）+ 白底色块
 */
class MarkerLayerController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private enum class MarkerBadge { CLICK, SWIPE_START, SWIPE_END, AREA, DOUBLE, LONG, MULTI, NONE }
    enum class CoordField { X, Y, X2, Y2 }

    private class Marker(
        val order: Int,
        val badge: MarkerBadge,
        val view: View,
        val lp: WindowManager.LayoutParams,
        val coordField: CoordField,
        val fingerIndex: Int = 0,
    )

    private val markers = mutableListOf<Marker>()
    private val lines = mutableListOf<Pair<Pair<Float, Float>, Pair<Float, Float>>>()
    private val lineOrders = mutableMapOf<Int, Int>()
    private var onMovedRef: ((Int, CoordField, Float, Float) -> Unit)? = null
    private var onTapRef: ((Int) -> Unit)? = null
    private var lineLayer: View? = null

    val isShown: Boolean get() = markers.isNotEmpty()

    fun show(script: TapScript, onMoved: (order: Int, field: CoordField, x: Float, y: Float) -> Unit, onTap: ((Int) -> Unit)? = null) {
        clear()
        onMovedRef = onMoved
        onTapRef = onTap
        script.points.forEach { point -> addPointMarkers(point) }
        showLineLayer()
    }

    fun refresh(script: TapScript) {
        if (!isShown) return
        show(script, onMovedRef ?: { _, _, _, _ -> }, onTapRef)
    }

    fun clear() {
        markers.forEach { m -> runCatching { wm.removeView(m.view) } }
        markers.clear()
        lines.clear()
        lineOrders.clear()
        lineLayer?.let { runCatching { wm.removeView(it) } }
        lineLayer = null
        onMovedRef = null
    }

    // ---- 事件 → 可视点 ----

    private fun addPointMarkers(point: TapPoint) {
        when (point.type) {
            ActionType.SWIPE -> {
                val endX = if (point.x2 > 10f) point.x2 else point.x + 200f
                val endY = if (point.y2 > 10f) point.y2 else point.y + 200f
                addMarker(point.order, MarkerBadge.SWIPE_START, point.x, point.y, CoordField.X)
                addMarker(point.order, MarkerBadge.SWIPE_END, endX, endY, CoordField.X2)
                lines += (point.x to point.y) to (endX to endY)
                lineOrders[point.order] = lines.size - 1
            }
            ActionType.MULTI_CLICK -> {
                val n = point.fingerCount.coerceIn(2, 5)
                val spread = 14f * appContext.resources.displayMetrics.density
                for (i in 0 until n) {
                    val angle = Math.PI.toFloat() * i / n
                    addMarker(
                        point.order, MarkerBadge.MULTI,
                        point.x + kotlin.math.cos(angle) * spread,
                        point.y + kotlin.math.sin(angle) * spread,
                        CoordField.X, fingerIndex = i + 1,
                    )
                }
            }
            else -> {
                if (point.type.hasPosition()) {
                    addMarker(point.order, badgeFor(point.type), point.x, point.y, CoordField.X)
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

    // ---- 单个标记窗口 ----

    private fun addMarker(
        order: Int,
        badge: MarkerBadge,
        x: Float,
        y: Float,
        coordField: CoordField,
        fingerIndex: Int = 0,
    ) {
        val view = MarkerView(appContext, order + 1, badge, fingerIndex)
        val size = view.sizePx

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = (x - size / 2f).toInt()
            this.y = (y - size / 2f).toInt()
        }

        attachDrag(view, lp, order, coordField)

        runCatching { wm.addView(view, lp) }
            .onFailure {
                android.util.Log.e("TapPilotMarker", "addView marker#%d failed".format(order), it)
                return
            }
        markers.add(Marker(order, badge, view, lp, coordField, fingerIndex))
    }

    /** 拖动标记 = 平移窗口；松手回调。短按 = 打开参数编辑。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(view: View, lp: WindowManager.LayoutParams, order: Int, field: CoordField) {
        var downRawX = 0f; var downRawY = 0f
        var startLpX = 0; var startLpY = 0
        var dragging = false
        val slop = 4f * appContext.resources.displayMetrics.density

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX; downRawY = event.rawY
                    startLpX = lp.x; startLpY = lp.y
                    dragging = false
                    (view as? MarkerView)?.pressHighlight = true
                    view.invalidate()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (kotlin.math.abs(event.rawX - downRawX) > slop ||
                            kotlin.math.abs(event.rawY - downRawY) > slop)
                    ) dragging = true
                    if (dragging) {
                        val dm = appContext.resources.displayMetrics
                        lp.x = (startLpX + (event.rawX - downRawX)).toInt()
                            .coerceIn(0, dm.widthPixels - view.width)
                        lp.y = (startLpY + (event.rawY - downRawY)).toInt()
                            .coerceIn(0, dm.heightPixels - view.height)
                        runCatching { wm.updateViewLayout(view, lp) }
                            .onFailure { android.util.Log.e("TapPilotMarker", "update marker failed", it) }
                        // 拖动中连线实时跟随
                        updateLineFor(order, field, lp.x + view.width / 2f, lp.y + view.height / 2f)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    (view as? MarkerView)?.pressHighlight = false
                    view.invalidate()
                    if (event.actionMasked == MotionEvent.ACTION_UP && dragging) {
                        val nx = lp.x + view.width / 2f
                        val ny = lp.y + view.height / 2f
                        updateLineFor(order, field, nx, ny)
                        onMovedRef?.invoke(order, field, nx, ny)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        onTapRef?.invoke(order)
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** 拖动后同步连线端点。 */
    private fun updateLineFor(order: Int, field: CoordField, x: Float, y: Float) {
        val idx = lineOrders[order] ?: return
        val (a, b) = lines.getOrNull(idx) ?: return
        lines[idx] = when (field) {
            CoordField.X, CoordField.Y -> (x to y) to b
            CoordField.X2, CoordField.Y2 -> a to (x to y)
        }
        (lineLayer as? LineCanvas)?.redraw(lines)
    }

    // ---- 连线层（不可触摸） ----

    private fun showLineLayer() {
        if (lines.isEmpty()) return
        if (lineLayer != null) {
            (lineLayer as LineCanvas).redraw(lines)
            return
        }
        val dm = appContext.resources.displayMetrics
        val view = LineCanvas(appContext, lines)
        val lp = WindowManager.LayoutParams(
            dm.widthPixels, dm.heightPixels,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { wm.addView(view, lp) }
            .onFailure { android.util.Log.e("TapPilotMarker", "addView line layer failed", it) }
        lineLayer = view
    }

    private class LineCanvas(context: Context, lines: List<Pair<Pair<Float, Float>, Pair<Float, Float>>>) : View(context) {
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f * resources.displayMetrics.density
            color = 0x667A9B6E.toInt()
            strokeCap = Paint.Cap.ROUND
        }
        private var current = lines

        fun redraw(lines: List<Pair<Pair<Float, Float>, Pair<Float, Float>>>) {
            current = lines
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            current.forEach { (a, b) ->
                canvas.drawLine(a.first, a.second, b.first, b.second, linePaint)
            }
        }
    }

    // ---- 标记视图 ----

    private class MarkerView(context: Context, val number: Int, val badge: MarkerBadge, val fingerIndex: Int) : View(context) {
        private val density = resources.displayMetrics.density
        val sizePx: Int = (44 * density).toInt()

        private val strokeColor = context.getColor(R.color.hub_icon)
        private val fillColor = context.getColor(R.color.marker_fill)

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

        var pressHighlight: Boolean = false

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(sizePx, sizePx)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val c = sizePx / 2f
            val r = sizePx * 0.34f

            // 徽标白底先画（最底层，不遮序号）——用户规格
            drawBadgeBg(canvas, c, c, r)

            // 半透明纸底
            circlePaint.color = fillColor
            canvas.drawCircle(c, c, r, circlePaint)
            // 3/4 圆弧（跳过右下 1/4，给徽标白底让位）
            if (pressHighlight) ringPaint.strokeWidth = 3.5f * density else ringPaint.strokeWidth = 2f * density
            ringPaint.color = if (pressHighlight) Color.rgb(0xB0, 0x3A, 0x2E) else strokeColor
            val rectF = android.graphics.RectF(c - r, c - r, c + r, c + r)
            canvas.drawArc(rectF, 90f, 270f, false, ringPaint)

            // 十字刻线
            val inner = r * 0.55f; val outer = r * 1.25f
            canvas.drawLine(c, c - outer, c, c - inner, tickPaint)
            canvas.drawLine(c, c + inner, c, c + outer, tickPaint)
            canvas.drawLine(c - outer, c, c - inner, c, tickPaint)
            canvas.drawLine(c + inner, c, c + outer, c, tickPaint)

            // 序号
            val y = c - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(number.toString(), c, y, textPaint)

            // 右下角文字徽标文字（背景已先画）
            drawBadgeText(canvas, c, c, r)
        }

        private fun badgeText(): String? = when (badge) {
            MarkerBadge.DOUBLE -> "双"
            MarkerBadge.LONG -> "长"
            MarkerBadge.SWIPE_START -> "起"
            MarkerBadge.SWIPE_END -> "终"
            MarkerBadge.AREA -> "区"
            MarkerBadge.MULTI -> "${fingerIndex}指"
            else -> null
        }

        /** 徽标白底（最底层画，不遮序号）。 */
        private fun drawBadgeBg(canvas: Canvas, cx: Float, cy: Float, r: Float) {
            val text = badgeText() ?: return
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = strokeColor; textAlign = Paint.Align.CENTER
                textSize = 8f * density; isFakeBoldText = true
            }
            val bx = cx + r * 0.45f
            val by = cy + r * 0.45f
            val textW = tp.measureText(text)
            val textH = tp.descent() - tp.ascent()
            val pad = 1.5f * density
            canvas.drawRect(
                bx - textW / 2f - pad, by - textH / 2f - pad,
                bx + textW / 2f + pad, by + textH / 2f + pad,
                badgeBgPaint,
            )
        }

        /** 徽标文字（顶层画，在圆和序号之上）。 */
        private fun drawBadgeText(canvas: Canvas, cx: Float, cy: Float, r: Float) {
            val text = badgeText() ?: return
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = strokeColor; textAlign = Paint.Align.CENTER
                textSize = 8f * density; isFakeBoldText = true
            }
            val bx = cx + r * 0.45f
            val by = cy + r * 0.45f
            val textH = tp.descent() - tp.ascent()
            canvas.drawText(text, bx, by + textH / 3f, tp)
        }
    }

    /** 运行态切换：运行时标记不可触摸（手势穿透）。 */
    fun setRunMode(running: Boolean) {
        markers.forEach { m ->
            val lp = m.lp
            val wantTouch = !running
            val currentlyTouchable = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
            if (wantTouch == currentlyTouchable) return@forEach
            if (wantTouch) lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { wm.updateViewLayout(m.view, lp) }
                .onFailure { android.util.Log.e("TapPilotMarker", "setRunMode update failed", it) }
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
