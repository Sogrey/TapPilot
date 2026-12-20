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
 * 事件位置标记层（D4-4）：
 * - 每个带坐标的事件在屏幕上其 (x,y) 处绘制一个「序号圆标 + 十字刻线」标记；
 * - 标记可拖动，松手即把新位置回写该事件（手动微调点位）；
 * - 由控制条「显示」开关显隐；添加事件后默认展示。
 *
 * 实现要点：每个标记是独立的 TYPE_APPLICATION_OVERLAY 窗口，
 * 窗口仅覆盖标记自身大小（拖动只作用于标记，不挡屏幕其余区域）；
 * FLAG_LAYOUT_IN_SCREEN 使窗口坐标即绝对屏幕坐标，与脚本记录的点位一致。
 */
class MarkerLayerController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private class Marker(
        val order: Int,
        val type: ActionType,
        val view: View,
        val lp: WindowManager.LayoutParams,
    )

    private val markers = mutableListOf<Marker>()
    private var onMovedRef: ((Int, Float, Float) -> Unit)? = null
    private var onTapRef: ((Int) -> Unit)? = null

    val isShown: Boolean get() = markers.isNotEmpty()

    /** 按脚本当前事件集重建标记。 */
    fun show(script: TapScript, onMoved: (order: Int, x: Float, y: Float) -> Unit, onTap: ((Int) -> Unit)? = null) {
        clear()
        onMovedRef = onMoved
        onTapRef = onTap
        script.points
            .filter { it.type.hasPosition() }
            .forEach { point -> addMarker(point, script) }
    }

    /** 事件集变化（增删改/排序）后刷新标记：位置序号与脚本同步。没显示时不动。 */
    fun refresh(script: TapScript) {
        if (!isShown) return
        show(script, onMovedRef ?: { _, _, _ -> })
    }

    fun clear() {
        markers.forEach { m -> runCatching { wm.removeView(m.view) } }
        markers.clear()
        onMovedRef = null
    }

    // ---- 单个标记 ----

    private fun addMarker(point: TapPoint, script: TapScript) {
        val view = MarkerView(appContext, point.order + 1, point.type, point.fingerCount)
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
            x = (point.x - size / 2f).toInt()
            y = (point.y - size / 2f).toInt()
        }

        attachDrag(view, lp, point.order)

        runCatching { wm.addView(view, lp) }
            .onFailure {
                android.util.Log.e("TapPilotMarker", "addView marker#%d failed".format(point.order), it)
                return
            }
        markers.add(Marker(point.order, point.type, view, lp))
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

    /** 拖动标记 = 平移窗口；松手把窗口中心换算回事件坐标并回调。短按（非拖动）= 打开该事件参数编辑。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(view: View, lp: WindowManager.LayoutParams, order: Int) {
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
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    (view as? MarkerView)?.pressHighlight = false
                    view.invalidate()
                    if (event.actionMasked == MotionEvent.ACTION_UP && dragging) {
                        onMovedRef?.invoke(
                            order,
                            lp.x + view.width / 2f,
                            lp.y + view.height / 2f,
                        )
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        // 短按点位图标 = 打开该事件参数编辑（v0.3.2 用户规格）
                        onTapRef?.invoke(order)
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ---- 标记视图：序号圆标 + 十字刻线 ----

    private class MarkerView(context: Context, val number: Int, val type: ActionType, val fingerCount: Int) : View(context) {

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
        private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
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

            // 序号
            val y = c - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(number.toString(), c, y, textPaint)

            // 右下角类型标识（用户规格：不同事件类型一眼区别，参考同类项目图标设计）
            drawTypeBadge(canvas, c, r)
        }

        /** 右下角小标识区分事件类型：双圈=双击 / 「长」=长按 / 小三角=滑动 / 「N指」=多指 / 小方块=区域。 */
        private fun drawTypeBadge(canvas: Canvas, c: Float, r: Float) {
            val bx = c + r * 0.85f
            val by = c + r * 0.85f
            val s = 3.2f * density
            when (type) {
                ActionType.DOUBLE_CLICK -> {
                    val savedWidth = ringPaint.strokeWidth
                    ringPaint.strokeWidth = 1.2f * density
                    ringPaint.color = strokeColor
                    canvas.drawCircle(bx, by, s, ringPaint)
                    canvas.drawCircle(bx, by, s * 0.55f, ringPaint)
                    ringPaint.strokeWidth = savedWidth
                }
                ActionType.LONG_PRESS -> {
                    badgeTextPaint.textSize = 9f * density
                    badgeTextPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText("长", bx, by + 3f * density, badgeTextPaint)
                }
                ActionType.SWIPE -> {
                    val path = android.graphics.Path().apply {
                        moveTo(bx - s, by - s * 0.6f)
                        lineTo(bx + s, by)
                        lineTo(bx - s, by + s * 0.6f)
                        close()
                    }
                    badgeFillPaint.color = strokeColor
                    canvas.drawPath(path, badgeFillPaint)
                }
                ActionType.MULTI_CLICK -> {
                    badgeTextPaint.textSize = 8f * density
                    badgeTextPaint.textAlign = Paint.Align.CENTER
                    canvas.drawText("${fingerCount}指", bx, by + 3f * density, badgeTextPaint)
                }
                ActionType.AREA_CLICK -> {
                    badgeFillPaint.color = strokeColor
                    canvas.drawRect(bx - s, by - s, bx + s, by + s, badgeFillPaint)
                }
                ActionType.CLICK, ActionType.DELAY, ActionType.BACK, ActionType.HOME -> {
                    // 单击无标识；DELAY/BACK/HOME 无坐标不显示
                }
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
