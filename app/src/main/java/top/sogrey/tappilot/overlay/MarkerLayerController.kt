package top.sogrey.tappilot.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Path
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript

/**
 * 事件位置标记层（D4-4）：
 * - 每个带坐标的事件在屏幕上其 (x,y) 处绘制「序号十字准星」标记，可拖动微调；
 * - 滑动事件显示起点（三角徽标）+ 终点（方块徽标）两个点，中间连线；
 * - 多指点击按手指数散开多个点，右下角显示手指序号（1..N）；
 * - 徽标占标记右下角约 1/4 区域、白底描边，任意背景上可读；
 * - 由控制条「显示」开关显隐；添加事件后默认展示。
 */
class MarkerLayerController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    /** 一个可视点：事件序号 + 徽标角色（起点/终点/单点/多指第 i 指）。 */
    private class Marker(
        val order: Int,
        val badge: MarkerBadge,
        val view: View,
        val lp: WindowManager.LayoutParams,
        /** 拖动时回写事件的哪个坐标字段（x/y/x2/y2）。 */
        val coordField: CoordField,
    )

    private enum class MarkerBadge { CLICK, SWIPE_START, SWIPE_END, AREA, DOUBLE, LONG, MULTI, NONE }
    /** 拖动时回写事件的哪个坐标字段（X/Y/X2/Y2），公开供宿主引用。 */
    enum class CoordField { X, Y, X2, Y2 }

    private val markers = mutableListOf<Marker>()
    private val lines = mutableListOf<Pair<Pair<Float, Float>, Pair<Float, Float>>>()
    /** 滑动事件 order → 连线索引（拖动时同步端点用）。 */
    private val lineOrders = mutableMapOf<Int, Int>()
    private var onMovedRef: ((Int, CoordField, Float, Float) -> Unit)? = null
    private var onTapRef: ((Int) -> Unit)? = null
    private var lineLayer: View? = null

    val isShown: Boolean get() = markers.isNotEmpty()

    /** 按脚本当前事件集重建标记。 */
    fun show(script: TapScript, onMoved: (order: Int, field: CoordField, x: Float, y: Float) -> Unit, onTap: ((Int) -> Unit)? = null) {
        clear()
        onMovedRef = onMoved
        onTapRef = onTap
        script.points.forEach { point -> addPointMarkers(point) }
        showLineLayer()
    }

    /** 事件集变化（增删改/排序）后刷新标记。没显示时不动。 */
    fun refresh(script: TapScript) {
        if (!isShown) return
        show(script, onMovedRef ?: { _, _, _, _ -> }, onTapRef)
    }

    fun clear() {
        markers.forEach { m -> runCatching { wm.removeView(m.view) } }
        markers.clear()
        lines.clear()
        lineLayer?.let { runCatching { wm.removeView(it) } }
        lineLayer = null
        onMovedRef = null
    }

    /**
     * 运行态切换（v0.3.2）：脚本运行时标记不可触摸——注入手势必须穿透到下层应用，
     * 不能打到点位图标上（用户实测遮挡）；空闲态恢复可拖拽微调。
     */
    fun setRunMode(running: Boolean) {
        markers.forEach { m ->
            val lp = m.lp
            val wantTouch = !running // 期望：可触摸（空闲） vs 不可触摸（运行）
            val currentlyTouchable = (lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
            if (wantTouch == currentlyTouchable) return@forEach
            if (wantTouch) lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            runCatching { wm.updateViewLayout(m.view, lp) }
                .onFailure { android.util.Log.e("TapPilotMarker", "setRunMode update failed", it) }
        }
    }

    // ---- 事件 → 可视点 ----

    private fun addPointMarkers(point: TapPoint) {
        when (point.type) {
            ActionType.SWIPE -> {
                // 默认终点在屏幕内合适位置（起点右下偏移），避免跑出屏幕
                val endX = if (point.x2 > 10f) point.x2 else point.x + 200f
                val endY = if (point.y2 > 10f) point.y2 else point.y + 200f
                addMarker(point.order, MarkerBadge.SWIPE_START, point.x, point.y, CoordField.X, CoordField.Y)
                addMarker(point.order, MarkerBadge.SWIPE_END, endX, endY, CoordField.X2, CoordField.Y2)
                lines += (point.x to point.y) to (endX to endY)
                lineOrders[point.order] = lines.size - 1
            }
            ActionType.MULTI_CLICK -> {
                // 多指：围绕中心散开 N 个点，右下角显示手指序号（用户规格，参考同类项目）
                val n = point.fingerCount.coerceIn(2, 5)
                val spread = 14f * appContext.resources.displayMetrics.density
                for (i in 0 until n) {
                    val angle = Math.PI.toFloat() * i / n
                    val ox = point.x + kotlin.math.cos(angle) * spread
                    val oy = point.y + kotlin.math.sin(angle) * spread
                    addMarker(point.order, MarkerBadge.MULTI, ox, oy, CoordField.X, CoordField.Y, fingerIndex = i + 1)
                }
            }
            else -> {
                if (point.type.hasPosition()) {
                    addMarker(point.order, badgeFor(point.type), point.x, point.y, CoordField.X, CoordField.Y)
                }
            }
        }
    }

    private fun badgeFor(type: ActionType): MarkerBadge = when (type) {
        ActionType.SWIPE -> MarkerBadge.NONE // 滑动已拆双点
        ActionType.DOUBLE_CLICK -> MarkerBadge.DOUBLE
        ActionType.LONG_PRESS -> MarkerBadge.LONG
        ActionType.MULTI_CLICK -> MarkerBadge.NONE // 多指已拆多点
        ActionType.AREA_CLICK -> MarkerBadge.AREA
        else -> MarkerBadge.CLICK
    }

    private fun addMarker(
        order: Int,
        badge: MarkerBadge,
        x: Float,
        y: Float,
        fieldX: CoordField,
        fieldY: CoordField,
        fingerIndex: Int = 0,
    ) {
        val view = MarkerView(appContext, order + 1, badge, fingerIndex)
        val size = view.sizePx

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = (x - size / 2f).toInt()
            this.y = (y - size / 2f).toInt()
        }

        attachDrag(view, lp, order, fieldX, fieldY)

        runCatching { wm.addView(view, lp) }
            .onFailure {
                android.util.Log.e("TapPilotMarker", "addView marker#%d failed".format(order), it)
                return
            }
        markers.add(Marker(order, badge, view, lp, fieldX))
    }

    /**
     * 拖动标记后同步对应连线端点（用户规格：拖点位连线跟着更新）。
     * fieldX=X/Y = 起点端点；X2/Y2 = 终点端点。
     */
    private fun updateLineFor(order: Int, fieldX: CoordField, fieldY: CoordField, x: Float, y: Float) {
        val idx = lineOrders[order] ?: return
        val (a, b) = lines[idx]
        lines[idx] = when (fieldX) {
            CoordField.X -> (x to y) to b
            CoordField.Y -> (a.first to y) to b
            CoordField.X2 -> a to (x to b.second)
            CoordField.Y2 -> a to (b.first to y)
        }
        (lineLayer as? LineCanvas)?.redraw(lines)
    }

    /** 拖动标记 = 平移窗口；松手把窗口中心换算回事件坐标并回调。短按 = 打开该事件参数编辑。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(view: View, lp: WindowManager.LayoutParams, order: Int, fieldX: CoordField, fieldY: CoordField) {
        var downRawX = 0f
        var downRawY = 0f
        var startLpX = 0
        var startLpY = 0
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
                        // 拖动中连线实时跟随（用户规格：连线始终起点指向终点）
                        updateLineFor(order, fieldX, fieldY, lp.x + view.width / 2f, lp.y + view.height / 2f)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    (view as? MarkerView)?.pressHighlight = false
                    view.invalidate()
                    if (event.actionMasked == MotionEvent.ACTION_UP && dragging) {
                        val nx = lp.x + view.width / 2f
                        val ny = lp.y + view.height / 2f
                        // 拖完即更新对应连线端点（用户规格：拖点位连线跟着更新）
                        updateLineFor(order, fieldX, fieldY, nx, ny)
                        onMovedRef?.invoke(order, fieldX, nx, ny)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        onTapRef?.invoke(order)
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ---- 连线层（滑动起点→终点） ----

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
            color = 0x667A9B6E.toInt() // 半透明橄榄绿：加宽 + 透明度提高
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

    // ---- 标记视图：序号十字准星 + 右下角徽标 ----

    private class MarkerView(context: Context, val number: Int, val badge: MarkerBadge, val fingerIndex: Int) : View(context) {

        private val density = resources.displayMetrics.density
        val sizePx: Int = (44 * density).toInt()

        private val strokeColor = context.getColor(R.color.hub_icon)
        private val fillColor = context.getColor(R.color.marker_fill)

        private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL_AND_STROKE
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
            color = strokeColor
        }
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = strokeColor
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            textAlign = Paint.Align.CENTER
            textSize = 13 * density
            isFakeBoldText = true
        }
        // 徽标：白底圆 + 描边 + icon（占右下角约 1/4，任意背景可读）
        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xE6FFFFFF.toInt()
        }
        private val badgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * density
            color = strokeColor
        }
        private val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = strokeColor
        }

        /** 按下时高亮（加粗环线），提示拖动中。 */
        var pressHighlight: Boolean = false

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(sizePx, sizePx)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val c = sizePx / 2f
            val r = sizePx * 0.34f

            // 半透明纸底 + 墨绿环
            circlePaint.color = fillColor
            canvas.drawCircle(c, c, r, circlePaint)
            if (pressHighlight) ringPaint.strokeWidth = 3.5f * density else ringPaint.strokeWidth = 2 * density
            ringPaint.color = if (pressHighlight) Color.rgb(0xB0, 0x3A, 0x2E) else strokeColor
            canvas.drawCircle(c, c, r, ringPaint)

            // 十字刻线（贯穿圆，延伸出 1/8 直径）
            val inner = r * 0.55f
            val outer = r * 1.25f
            canvas.drawLine(c, c - outer, c, c - inner, tickPaint)
            canvas.drawLine(c, c + inner, c, c + outer, tickPaint)
            canvas.drawLine(c - outer, c, c - inner, c, tickPaint)
            canvas.drawLine(c + inner, c, c + outer, c, tickPaint)

            // 圆环描边：跳过右下 1/4 段（约 20°~70°），给徽标让位——避免图案重叠（用户规格）
            val rect = android.graphics.RectF(c - r, c - r, c + r, c + r)
            if (pressHighlight) ringPaint.strokeWidth = 3.5f * density else ringPaint.strokeWidth = 2 * density
            ringPaint.color = if (pressHighlight) Color.rgb(0xB0, 0x3A, 0x2E) else strokeColor
            canvas.drawArc(rect, 70f, 310f, false, ringPaint)

            // 序号
            val y = c - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(number.toString(), c, y, textPaint)

            // 右下角徽标（占约 1/4 区域，带白底）
            drawBadge(canvas, c, r)
        }

        /** 徽标：右下角 1/4 区域、白底圆（双击除外——只要两个点）、icon 化。 */
        private fun drawBadge(canvas: Canvas, c: Float, r: Float) {
            val b = when (badge) {
                MarkerBadge.NONE, MarkerBadge.CLICK -> return
                else -> c + r * 0.55f
            }
            val br = r * 0.62f // 徽标半径：约 1/4 面积
            if (badge != MarkerBadge.DOUBLE) {
                // 白底 + 描边（双击只要两个点，不要多余的圈）
                canvas.drawCircle(b, b, br, badgeBgPaint)
                canvas.drawCircle(b, b, br, badgeRingPaint)
            }
            when (badge) {
                MarkerBadge.SWIPE_START -> {
                    // 实心小三角（起点）
                    val path = Path().apply {
                        moveTo(b - br * 0.5f, b - br * 0.45f)
                        lineTo(b + br * 0.55f, b)
                        lineTo(b - br * 0.5f, b + br * 0.45f)
                        close()
                    }
                    canvas.drawPath(path, badgeFillPaint)
                }
                MarkerBadge.SWIPE_END, MarkerBadge.AREA -> {
                    // 实心小方块（终点 / 区域）
                    canvas.drawRect(b - br * 0.45f, b - br * 0.45f, b + br * 0.45f, b + br * 0.45f, badgeFillPaint)
                }
                MarkerBadge.DOUBLE -> {
                    // 双点小徽标（用户规格：不要白底圆，只留两个点）
                    canvas.drawCircle(b - br * 0.32f, b, br * 0.24f, badgeFillPaint)
                    canvas.drawCircle(b + br * 0.32f, b, br * 0.24f, badgeFillPaint)
                }
                MarkerBadge.LONG -> {
                    // 长按：竖线 + 底线（pause icon）
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 1.6f * density
                        strokeCap = Paint.Cap.ROUND
                        color = strokeColor
                    }
                    canvas.drawLine(b, b - br * 0.45f, b, b + br * 0.1f, p)
                    canvas.drawLine(b, b + br * 0.45f, b, b + br * 0.1f, p)
                    canvas.drawLine(b - br * 0.35f, b + br * 0.45f, b + br * 0.35f, b + br * 0.45f, p)
                }
                MarkerBadge.MULTI -> {
                    // 多指：手指序号
                    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = strokeColor
                        textAlign = Paint.Align.CENTER
                        textSize = 10f * density
                        isFakeBoldText = true
                    }
                    canvas.drawText(fingerIndex.toString(), b, b + 3.5f * density, tp)
                }
                MarkerBadge.NONE, MarkerBadge.CLICK -> Unit
            }
        }
    }

    companion object {
        /** 事件是否在屏幕上有可标记位置。 */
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
