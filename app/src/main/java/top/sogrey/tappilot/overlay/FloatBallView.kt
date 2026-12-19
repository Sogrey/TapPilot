package top.sogrey.tappilot.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import top.sogrey.tappilot.service.RunState

/**
 * 悬浮球：实心圆底 + 十字准星内圈（呼应应用图标）。
 * 运行态变红（警示语义），空闲为橄榄绿。
 */
class FloatBallView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var runState: RunState = RunState.IDLE
        set(value) {
            field = value
            invalidate()
        }

    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.5f)
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - dp(2f)

        val running = runState == RunState.RUNNING || runState == RunState.PAUSED
        circlePaint.color = if (runState == RunState.RUNNING) 0xFFB03A2E.toInt() else 0xFF5B6B4A.toInt()
        crossPaint.color = 0xFFF4F1E8.toInt()

        canvas.drawCircle(cx, cy, r, circlePaint)

        val arm = r * 0.45f
        canvas.drawLine(cx, cy - arm, cx, cy + arm, crossPaint)
        canvas.drawLine(cx - arm, cy, cx + arm, cy, crossPaint)

        if (runState == RunState.PAUSED) {
            crossPaint.strokeWidth = dp(2f)
            canvas.drawLine(cx - arm * 0.5f, cy - arm, cx - arm * 0.5f, cy + arm, crossPaint)
            canvas.drawLine(cx + arm * 0.5f, cy - arm, cx + arm * 0.5f, cy + arm, crossPaint)
        }
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
