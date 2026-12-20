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
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import top.sogrey.tappilot.R

/**
 * 十字准星选点层（参考原包 GetPointView 结构：getPoint 与触控分离防遮挡）。
 *
 * 形态：全屏 30% 黑遮罩，中央十字准星（跟随手指上方 72px，不被手指遮挡），
 * 顶部实时坐标，底部 ✕ 取消 / ✓ 确认。确认坐标 = 准星中心。
 */
class PointPickerController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    /** 一次选点回调；坐标为准星中心（屏幕真实像素）。 */
    private var onPicked: ((Float, Float) -> Unit)? = null
    private var overlay: FrameLayout? = null

    val isShown: Boolean get() = overlay != null

    fun pick(onPicked: (Float, Float) -> Unit) {
        if (isShown) return
        if (!android.provider.Settings.canDrawOverlays(appContext)) return
        this.onPicked = onPicked

        val dm = realMetrics()
        val crosshair = CrosshairView(appContext).apply {
            setCenter(dm.widthPixels / 2f, dm.heightPixels / 2f)
        }

        val coordText = TextView(appContext).apply {
            text = "(${dm.widthPixels / 2}, ${dm.heightPixels / 2})"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(24, 40, 24, 24)
        }

        val btnOk = Button(appContext).apply { text = "确定" }
        val btnCancel = Button(appContext).apply { text = "取消" }
        val btnRow = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(btnCancel)
            addView(btnOk)
        }

        val root = FrameLayout(appContext).apply {
            setBackgroundColor(0x4D000000) // 30% 黑（深浅通用遮罩）
        }
        root.addView(crosshair, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(coordText, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.addView(btnRow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = 120
        })

        // 拖动：准星始终在手指上方 FINGER_OFFSET 像素（防遮挡），实时坐标
        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    val cx = event.rawX
                    val cy = (event.rawY - FINGER_OFFSET_DP * appContext.resources.displayMetrics.density)
                        .coerceIn(0f, dm.heightPixels.toFloat())
                    crosshair.setCenter(cx, cy)
                    coordText.text = "(${cx.toInt()}, ${cy.toInt()})"
                    true
                }
                else -> false
            }
        }
        btnOk.setOnClickListener {
            val (x, y) = crosshair.center()
            dismiss()
            onPicked(x, y)
        }
        btnCancel.setOnClickListener { dismiss() }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        root.layoutParams = lp
        overlay = root
        runCatching { wm.addView(root, lp) }
    }

    fun dismiss() {
        overlay?.let { runCatching { wm.removeView(it) } }
        overlay = null
        onPicked = null
    }

    /** 十字准星视图：仅绘制，坐标状态外部读写。 */
    private class CrosshairView(context: Context) : View(context) {

        private var cx = 0f
        private var cy = 0f

        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getColor(R.color.picker_cross)
            strokeWidth = 3f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
        }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = context.getColor(R.color.hub_icon_stop)
            strokeWidth = 2.5f * resources.displayMetrics.density
        }

        fun setCenter(x: Float, y: Float) {
            cx = x; cy = y
            invalidate()
        }

        fun center(): Pair<Float, Float> = cx to cy

        override fun onDraw(canvas: Canvas) {
            val r = 24f * resources.displayMetrics.density
            // 圆环
            canvas.drawCircle(cx, cy, r, ring)
            // 十字线（全屏贯穿，便于对齐）
            canvas.drawLine(0f, cy, width.toFloat(), cy, line)
            canvas.drawLine(cx, 0f, cx, height.toFloat(), line)
            // 中心点
            canvas.drawCircle(cx, cy, 4f * resources.displayMetrics.density, ring.apply {
                style = Paint.Style.FILL
            })
            ring.style = Paint.Style.STROKE
        }
    }

    private fun realMetrics(): android.util.DisplayMetrics {
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return dm
    }

    companion object {
        private const val FINGER_OFFSET_DP = 32f

        @Volatile
        private var instance: PointPickerController? = null

        fun get(context: Context): PointPickerController =
            instance ?: synchronized(this) {
                instance ?: PointPickerController(context).also { instance = it }
            }
    }
}
