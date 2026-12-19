package top.sogrey.tappilot.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import kotlin.math.abs
import top.sogrey.tappilot.R
import top.sogrey.tappilot.service.RunState
import top.sogrey.tappilot.service.TapPilotService

/**
 * 悬浮窗控制器（结构参考原包 view/c：单一管理类持有 WindowManager/LayoutParams/Views）。
 * 形态：悬浮球（默认）⇄ 控制条（点击球展开）。
 * 球可拖动；运行态红色、暂停橙、空闲橄榄绿（StateListener 驱动，见 ScriptRunner）。
 */
class FloatHubController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var ball: FloatBallView? = null
    private var ballLp: WindowManager.LayoutParams? = null
    private var bar: View? = null
    private var barLp: WindowManager.LayoutParams? = null

    private val stateListener: (RunState) -> Unit = { state ->
        ball?.post { ball?.runState = state }
        bar?.post { refreshBarState(state) }
    }

    val isShown: Boolean get() = ball != null || bar != null

    fun show() {
        if (isShown) return
        if (!android.provider.Settings.canDrawOverlays(appContext)) return
        addBall()
        TapPilotService.instance?.scriptRunner?.addStateListener(stateListener)
    }

    fun hide() {
        TapPilotService.instance?.scriptRunner?.removeStateListener(stateListener)
        removeBar()
        removeBall()
    }

    // ---- 悬浮球 ----

    private fun addBall() {
        val size = dp(52f).toInt()
        val dm = realMetrics()
        val view = FloatBallView(appContext)
        view.runState = TapPilotService.instance?.scriptRunner?.state() ?: RunState.IDLE
        attachDrag(view) { dx, dy -> moveView(ballLp, view, dx, dy) }
        view.setOnClickListener { expandBar() }

        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - size - dp(20f).toInt()
            y = (dm.heightPixels * 0.42f).toInt()
        }
        ball = view
        ballLp = lp
        wm.addView(view, lp)
    }

    /** 展开为控制条：原位置替换视图。 */
    private fun expandBar() {
        if (bar != null) return
        val anchorLp = ballLp ?: return
        // Material 组件不能用裸 applicationContext inflate（ThemeEnforcement 会抛异常），
        // 必须显式包一层主题；runCatching 防展开失败拖垮进程
        val view = runCatching {
            val themed = android.view.ContextThemeWrapper(appContext, R.style.Theme_TapPilot)
            android.view.LayoutInflater.from(themed).inflate(R.layout.view_control_bar, null)
        }.onFailure {
            android.util.Log.e("TapPilotHub", "inflate bar failed", it)
        }.getOrNull() ?: return
        android.util.Log.d("TapPilotHub", "inflate bar ok", )
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = anchorLp.x.coerceAtMost(realMetrics().widthPixels - dp(140f).toInt())
            y = anchorLp.y
        }
        attachDrag(view) { dx, dy -> moveView(barLp, view, dx, dy) }
        view.findViewById<android.widget.Button>(R.id.btn_hub_pause)?.setOnClickListener {
            val runner = TapPilotService.instance?.scriptRunner
            when (runner?.state()) {
                RunState.RUNNING -> runner.pause()
                RunState.PAUSED -> runner.resume()
                else -> Unit
            }
        }
        view.findViewById<android.widget.Button>(R.id.btn_hub_stop)?.setOnClickListener {
            TapPilotService.instance?.scriptRunner?.stop()
        }
        view.findViewById<android.widget.Button>(R.id.btn_hub_collapse)?.setOnClickListener {
            // 收起：在控制条位置重新放球
            removeBar()
            addBallAt(lp.x, lp.y)
        }

        bar = view
        barLp = lp
        runCatching { wm.addView(view, lp) }
            .onFailure { android.util.Log.e("TapPilotHub", "addView bar failed", it) }
            .onSuccess { android.util.Log.d("TapPilotHub", "addView bar ok lp=(${lp.x},${lp.y})") }
        refreshBarState(TapPilotService.instance?.scriptRunner?.state() ?: RunState.IDLE)
        removeBall()
    }

    private fun addBallAt(x: Int, y: Int) {
        if (!isShown) {
            addBall()
            return
        }
        val size = dp(52f).toInt()
        val view = FloatBallView(appContext)
        view.runState = TapPilotService.instance?.scriptRunner?.state() ?: RunState.IDLE
        attachDrag(view) { dx, dy -> moveView(ballLp, view, dx, dy) }
        view.setOnClickListener { expandBar() }
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x.coerceIn(0, realMetrics().widthPixels - size)
            this.y = y.coerceIn(0, realMetrics().heightPixels - size)
        }
        ball = view
        ballLp = lp
        wm.addView(view, lp)
    }

    private fun refreshBarState(state: RunState) {
        val b = bar ?: return
        b.findViewById<android.widget.TextView>(R.id.text_hub_title)?.setText(
            if (state == RunState.IDLE) R.string.hub_title_idle else R.string.hub_title_running
        )
        b.findViewById<android.widget.Button>(R.id.btn_hub_pause)?.setText(
            if (state == RunState.PAUSED) R.string.hub_resume else R.string.hub_pause
        )
    }

    // ---- 窗口操作 ----

    private fun moveView(lp: WindowManager.LayoutParams?, view: View, dx: Int, dy: Int) {
        if (lp == null) return
        val dm = realMetrics()
        lp.x = (lp.x + dx).coerceIn(0, dm.widthPixels - view.width)
        lp.y = (lp.y + dy).coerceIn(0, dm.heightPixels - view.height)
        wm.updateViewLayout(view, lp)
    }

    /** 通用拖拽 + 单击判定：位移 < 8dp 视为点击。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(view: View, onMove: (Int, Int) -> Unit) {
        var downX = 0f
        var downY = 0f
        var lastX = 0f
        var lastY = 0f
        var moved = false
        val slop = dp(8f)
        var clickCandidate = false
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX.also { downX = it }
                    lastY = event.rawY.also { downY = it }
                    moved = false
                    clickCandidate = v.isClickable
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - lastX).toInt()
                    val dy = (event.rawY - lastY).toInt()
                    lastX = event.rawX
                    lastY = event.rawY
                    if (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop) {
                        moved = true
                        clickCandidate = false
                    }
                    if (moved) onMove(dx, dy)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP && !moved && clickCandidate) {
                        view.performClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun removeBall() {
        ball?.let { runCatching { wm.removeView(it) } }
        ball = null
        ballLp = null
    }

    private fun removeBar() {
        bar?.let { runCatching { wm.removeView(it) } }
        bar = null
        barLp = null
    }

    private fun realMetrics(): DisplayMetrics {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return dm
    }

    private fun dp(v: Float): Float = v * appContext.resources.displayMetrics.density

    companion object {
        @Volatile
        private var instance: FloatHubController? = null

        fun get(context: Context): FloatHubController =
            instance ?: synchronized(this) {
                instance ?: FloatHubController(context).also { instance = it }
            }
    }
}
