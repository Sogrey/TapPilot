package top.sogrey.tappilot.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.Repos
import top.sogrey.tappilot.data.model.TapScript
import top.sogrey.tappilot.service.RunState
import top.sogrey.tappilot.service.TapPilotService

/**
 * 悬浮控制器（贴边窄条形态，参考同类项目侧边控制栏）。
 *
 * 交互语义（用户规格）：
 * - 收起态：只有一个「运行」按钮；点击开始运行并切换为「停止」；点「停止」停止执行，
 *   保持收起（因为收起是用户手动选择的，不再自动展开）。
 * - 展开态点「运行」→ 开始运行并自动收起；运行结束 → 若用户未曾手动收起则自动展开。
 * - 用户点「收起」后，此后运行结束不再自动展开，直到用户再次手动展开。
 */
class FloatHubController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rail: View? = null          // 当前展示的窄条（收起或展开）
    private var railLp: WindowManager.LayoutParams? = null
    private var expanded = false            // 当前 rail 是展开态？
    private var userCollapsed = false       // 用户手动收起过（决定停止后是否自动展开）
    private var lastScript: TapScript? = null // 收起态「运行」按钮要重跑的脚本

    private val stateListener: (RunState) -> Unit = { state ->
        rail?.post { onRunnerStateChanged(state) }
    }

    val isShown: Boolean get() = rail != null

    /** 显示悬浮条（应用内启动脚本后调用）。 */
    fun show() {
        if (isShown) return
        if (!android.provider.Settings.canDrawOverlays(appContext)) return
        addRail(expandedState = true)
        TapPilotService.instance?.scriptRunner?.addStateListener(stateListener)
    }

    /** 应用内带脚本启动：记录脚本，以展开态显示；运行后由状态监听自动收起。 */
    fun showWithScript(script: TapScript) {
        lastScript = script
        userCollapsed = false
        if (!android.provider.Settings.canDrawOverlays(appContext)) return
        if (!isShown) {
            addRail(expandedState = true)
        }
        TapPilotService.instance?.scriptRunner?.addStateListener(stateListener)
    }

    fun hide() {
        TapPilotService.instance?.scriptRunner?.removeStateListener(stateListener)
        removeRail()
    }

    // ---- 状态响应 ----

    private fun onRunnerStateChanged(state: RunState) {
        when (state) {
            RunState.RUNNING, RunState.PAUSED -> {
                // 运行中：确保收起（若在展开态启动，自动收起不算用户选择）
                if (expanded) {
                    userCollapsed = false
                    addRail(expandedState = false)
                }
                refreshRunAction(state)
            }
            RunState.IDLE, RunState.STOPPED -> {
                // 结束：用户手动收起过 → 保持收起；否则回到展开态
                if (!userCollapsed && expanded) {
                    // 已经是展开态
                } else if (!userCollapsed) {
                    addRail(expandedState = true)
                } else {
                    refreshRunAction(RunState.IDLE)
                }
            }
        }
    }

    /** 收起态唯一按钮：idle→运行图标；running→停止图标；paused→停止图标。 */
    private fun refreshRunAction(state: RunState) {
        val r = rail ?: return
        val isCollapsed = !expanded
        val running = state == RunState.RUNNING || state == RunState.PAUSED
        if (isCollapsed) {
            r.findViewById<ImageView>(R.id.img_collapsed_action)?.setImageResource(
                if (running) R.drawable.ic_stop else R.drawable.ic_play
            )
            r.findViewById<ImageView>(R.id.img_collapsed_action)?.setColorFilter(
                appContext.getColor(if (running) R.color.hub_icon_stop else R.color.hub_icon)
            )
            r.findViewById<TextView>(R.id.text_collapsed_action)?.setText(
                if (running) R.string.hub_stop else R.string.hub_run
            )
            r.findViewById<TextView>(R.id.text_collapsed_action)?.setTextColor(
                appContext.getColor(if (running) R.color.hub_icon_stop else R.color.hub_icon)
            )
        } else {
            r.findViewById<ImageView>(R.id.img_hub_run)?.setImageResource(
                if (running) R.drawable.ic_stop else R.drawable.ic_play
            )
            r.findViewById<ImageView>(R.id.img_hub_run)?.setColorFilter(
                appContext.getColor(if (running) R.color.hub_icon_stop else R.color.hub_icon)
            )
            r.findViewById<TextView>(R.id.text_collapsed_action) // expanded 布局运行按钮无独立文本变化
            // 暂停/继续
            val paused = state == RunState.PAUSED
            r.findViewById<ImageView>(R.id.img_hub_pause)?.setImageResource(
                if (paused) R.drawable.ic_play else R.drawable.ic_pause
            )
        }
    }

    // ---- 窗口操作 ----

    private fun addRail(expandedState: Boolean) {
        removeRail()
        val view = runCatching {
            val themed = android.view.ContextThemeWrapper(appContext, R.style.Theme_TapPilot)
            val layout = if (expandedState) R.layout.view_hub_expanded else R.layout.view_hub_collapsed
            android.view.LayoutInflater.from(themed).inflate(layout, null)
        }.onFailure {
            android.util.Log.e("TapPilotHub", "inflate rail failed", it)
        }.getOrNull() ?: return

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END   // 贴右边缘
            x = 0                                   // END 贴边
            y = (realMetrics().heightPixels * 0.30f).toInt()
        }

        when (expandedState) {
            true -> bindExpanded(view)
            false -> bindCollapsed(view)
        }

        attachDrag(view) { dx, dy -> moveView(railLp, view, dx, dy) }

        rail = view
        railLp = lp
        expanded = expandedState
        runCatching { wm.addView(view, lp) }
            .onFailure { android.util.Log.e("TapPilotHub", "addView rail failed", it) }
        refreshRunAction(TapPilotService.instance?.scriptRunner?.state() ?: RunState.IDLE)
    }

    private fun bindCollapsed(view: View) {
        view.setOnClickListener { onCollapsedAction() }
    }

    private fun bindExpanded(view: View) {
        view.findViewById<View>(R.id.img_hub_run)?.setOnClickListener { onRunAction() }
        view.findViewById<View>(R.id.img_hub_pause)?.setOnClickListener {
            val runner = TapPilotService.instance?.scriptRunner
            when (runner?.state()) {
                RunState.RUNNING -> runner.pause()
                RunState.PAUSED -> runner.resume()
                else -> Unit
            }
        }
        view.findViewById<View>(R.id.img_hub_stop)?.setOnClickListener {
            TapPilotService.instance?.scriptRunner?.stop()
        }
        view.findViewById<View>(R.id.img_hub_collapse)?.setOnClickListener {
            userCollapsed = true
            addRail(expandedState = false)
        }
    }

    /** 收起态唯一动作：idle→启动上次脚本；running/paused→停止。 */
    private fun onCollapsedAction() {
        val runner = TapPilotService.instance?.scriptRunner
        if (runner == null) {
            Toast.makeText(appContext, R.string.hub_no_service, Toast.LENGTH_SHORT).show()
            return
        }
        when (runner.state()) {
            RunState.RUNNING, RunState.PAUSED -> {
                runner.stop()
                // 用户规格：手动收起后停止不再自动展开
            }
            else -> startLastScript(runner)
        }
    }

    /** 展开态「运行」：启动脚本；运行中则等同停止。 */
    private fun onRunAction() {
        val runner = TapPilotService.instance?.scriptRunner
        if (runner == null) {
            Toast.makeText(appContext, R.string.hub_no_service, Toast.LENGTH_SHORT).show()
            return
        }
        when (runner.state()) {
            RunState.RUNNING, RunState.PAUSED -> runner.stop()
            else -> startLastScript(runner)
        }
    }

    private fun startLastScript(runner: top.sogrey.tappilot.service.ScriptRunner) {
        val script = lastScript
        if (script == null || script.points.isEmpty()) {
            Toast.makeText(appContext, R.string.hub_no_script, Toast.LENGTH_SHORT).show()
            return
        }
        runner.start(script)
        // 状态监听里会自动收起
    }

    private fun moveView(lp: WindowManager.LayoutParams?, view: View, dx: Int, dy: Int) {
        if (lp == null) return
        val dm = realMetrics()
        lp.y = (lp.y + dy).coerceIn(0, dm.heightPixels - view.height)
        lp.x = (lp.x - dx).coerceIn(0, dm.widthPixels - view.width) // END 布局：x 为距右缘距离
        wm.updateViewLayout(view, lp)
    }

    /** 通用拖拽（贴边条默认不可拖出边缘区，仅纵向） + 单击判定。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(view: View, onMove: (Int, Int) -> Unit) {
        var lastY = 0f
        var downY = 0f
        var moved = false
        val slop = dp(8f)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastY = event.rawY.also { downY = it }
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - lastY).toInt()
                    val dx = (event.rawX - 0f).toInt()
                    lastY = event.rawY
                    if (abs(event.rawY - downY) > slop) moved = true
                    if (moved) onMove(dx, dy)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP && !moved && v.isClickable) {
                        view.performClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun removeRail() {
        rail?.let { runCatching { wm.removeView(it) } }
        rail = null
        railLp = null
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
