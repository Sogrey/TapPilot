package top.sogrey.tappilot.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.TapScript
import top.sogrey.tappilot.service.RunState
import top.sogrey.tappilot.service.TapPilotService
/**
 * 悬浮控制器（贴右边缘单列窄条，参考同类项目侧边控制栏）。
 *
 * 展开态 8 格（用户规格）：运行/停止（共用一格，按状态切换）、添加、显示、流程列表、设置、保存、关闭、收起。
 * 收起态只有一格运行/停止。
 *
 * 交互语义（用户规格）：
 * - 收起是用户手动选择的形态：收起后点运行→变停止，点停止后保持收起，不自动展开；
 * - 长按收起态 → 展开；
 * - 展开态点「运行」→ 开始运行并自动收起；运行结束若用户未手动收起过则自动展开；
 * - 「关闭」= 停止运行 + 收起控制条。
 */
class FloatHubController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rail: View? = null          // 当前展示的窄条（收起或展开）
    private var railLp: WindowManager.LayoutParams? = null
    private var expanded = false            // 当前 rail 是展开态？
    private var userCollapsed = false       // 用户手动收起过（决定停止后是否自动展开）
    private var lastScript: TapScript? = null // 收起态「运行」按钮要重跑的脚本
    private var lastY = -1                  // 记住拖动后的纵向位置，展开/收起切换不跳位
    private var markerVisible = false       // 「显示」开关状态（D4-4 接入标记层后生效）

    /** 编辑会话脚本（流程面板增删改后同步，运行用它当最新快照）。 */
    private var working: TapScript? = null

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
        working = script
        userCollapsed = false
        if (!android.provider.Settings.canDrawOverlays(appContext)) return
        if (!isShown) {
            addRail(expandedState = true)
        }
        TapPilotService.instance?.scriptRunner?.addStateListener(stateListener)
    }

    fun hide() {
        FlowPanelController.get(appContext).dismiss()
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
                if (!userCollapsed) {
                    if (!expanded) addRail(expandedState = true) else refreshRunAction(state)
                } else {
                    refreshRunAction(RunState.IDLE)
                }
            }
        }
    }

    /** 运行/停止共用格：idle→运行图标；running/paused→停止图标（收起态与展开态同步刷新）。 */
    private fun refreshRunAction(state: RunState) {
        val r = rail ?: return
        val running = state == RunState.RUNNING || state == RunState.PAUSED
        if (expanded) {
            r.findViewById<ImageView>(R.id.img_hub_action)?.apply {
                setImageResource(if (running) R.drawable.ic_stop else R.drawable.ic_play)
                setColorFilter(appContext.getColor(if (running) R.color.hub_icon_stop else R.color.hub_icon))
            }
            r.findViewById<TextView>(R.id.text_hub_action)?.apply {
                setText(if (running) R.string.hub_stop else R.string.hub_run)
                setTextColor(appContext.getColor(if (running) R.color.hub_icon_stop else R.color.hub_icon))
            }
        } else {
            r.findViewById<ImageView>(R.id.img_collapsed_action)?.apply {
                setImageResource(if (running) R.drawable.ic_stop else R.drawable.ic_play)
                setColorFilter(appContext.getColor(if (running) R.color.hub_icon_stop else R.color.hub_icon))
            }
            r.findViewById<TextView>(R.id.text_collapsed_action)?.apply {
                setText(if (running) R.string.hub_stop else R.string.hub_run)
                setTextColor(appContext.getColor(if (running) R.color.hub_icon_stop else R.color.hub_icon))
            }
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
            y = if (lastY >= 0) lastY else (realMetrics().heightPixels * 0.30f).toInt()
        }

        when (expandedState) {
            true -> bindExpanded(view)
            false -> bindCollapsed(view)
        }

        // 收起态：长按展开（用户规格）
        installTouch(view) { if (!expandedState) expandByUser() }

        rail = view
        railLp = lp
        expanded = expandedState
        runCatching { wm.addView(view, lp) }
            .onFailure { android.util.Log.e("TapPilotHub", "addView rail failed", it) }
        refreshRunAction(TapPilotService.instance?.scriptRunner?.state() ?: RunState.IDLE)
    }

    private fun bindCollapsed(view: View) {
        view.setOnClickListener { onRunAction() }
    }

    /** 展开态 8 格点击绑定。 */
    private fun bindExpanded(view: View) {
        view.findViewById<View>(R.id.btn_hub_action)?.setOnClickListener { onRunAction() }
        view.findViewById<View>(R.id.btn_hub_add)?.setOnClickListener { openFlowPanel(addMode = true) }
        view.findViewById<View>(R.id.btn_hub_show)?.setOnClickListener { onToggleMarkers() }
        view.findViewById<View>(R.id.btn_hub_flow)?.setOnClickListener { openFlowPanel(addMode = false) }
        view.findViewById<View>(R.id.btn_hub_settings)?.setOnClickListener { wip(R.string.hub_wip_settings) }
        view.findViewById<View>(R.id.btn_hub_save)?.setOnClickListener { wip(R.string.hub_wip_save) }
        view.findViewById<View>(R.id.btn_hub_close)?.setOnClickListener { onCloseAction() }
        view.findViewById<View>(R.id.btn_hub_collapse)?.setOnClickListener {
            userCollapsed = true
            addRail(expandedState = false)
        }
    }

    /** 「显示」：事件位置标记层显隐（标记层 D4-4 接入，当前先提示开关状态）。 */
    private fun onToggleMarkers() {
        markerVisible = !markerVisible
        wip(if (markerVisible) R.string.hub_marker_on else R.string.hub_marker_off)
    }

    /** 「关闭」：停止运行并收起控制条（用户规格：关闭脚本 + 关闭控制条）。 */
    private fun onCloseAction() {
        TapPilotService.instance?.scriptRunner?.stop()
        hide()
    }

    private fun expandByUser() {
        userCollapsed = false
        addRail(expandedState = true)
    }

    /** 「添加」/「流程列表」入口：打开悬浮流程面板（无脚本会话时提示）。 */
    private fun openFlowPanel(addMode: Boolean) {
        val script = working ?: lastScript
        if (script == null) {
            Toast.makeText(appContext, R.string.hub_no_script, Toast.LENGTH_SHORT).show()
            return
        }
        FlowPanelController.get(appContext).show(script, startInAddMode = addMode) { updated ->
            working = updated
            lastScript = updated
        }
    }

    /** 运行/停止共用动作：运行中→停止；否则→启动记录的脚本。 */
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
        val script = working ?: lastScript
        if (script == null || script.points.isEmpty()) {
            Toast.makeText(appContext, R.string.hub_no_script, Toast.LENGTH_SHORT).show()
            return
        }
        runner.start(script)
        // 状态监听里会自动收起
    }

    private fun wip(resId: Int) {
        Toast.makeText(appContext, resId, Toast.LENGTH_SHORT).show()
    }

    /** 仅纵向拖动，x 固定贴右缘；记住位置供展开/收起切换复用。 */
    private fun moveRail(view: View, dy: Int) {
        val lp = railLp ?: return
        val dm = realMetrics()
        lp.y = (lp.y + dy).coerceIn(0, (dm.heightPixels - view.height).coerceAtLeast(0))
        lastY = lp.y
        wm.updateViewLayout(view, lp)
    }

    /**
     * 统一的触摸处理：拖动纵向移动 + 单击派发 + 长按回调。
     *
     * 展开态每个格子都 clickable，会吃掉父容器的触摸事件，所以必须给「根视图 + 直接子项」都挂上，
     * 否则从按钮上按下就拖不动。
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun installTouch(root: View, onLongPress: (() -> Unit)?) {
        val targets = mutableListOf(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) targets.add(root.getChildAt(i))
        }
        targets.forEach { installTouchOn(it, onLongPress) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun installTouchOn(view: View, onLongPress: (() -> Unit)?) {
        var lastY = 0f
        var downY = 0f
        var downAt = 0L
        var moved = false
        val slop = dp(8f)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastY = event.rawY.also { downY = it }
                    downAt = SystemClock.elapsedRealtime()
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - lastY).toInt()
                    lastY = event.rawY
                    if (abs(event.rawY - downY) > slop) moved = true
                    if (moved) rail?.let { moveRail(it, dy) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP && !moved) {
                        val held = SystemClock.elapsedRealtime() - downAt
                        if (onLongPress != null && held >= LONG_PRESS_MS) {
                            onLongPress.invoke()
                        } else if (v.isClickable) {
                            v.performClick()
                        }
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
        private const val LONG_PRESS_MS = 450L

        @Volatile
        private var instance: FloatHubController? = null

        fun get(context: Context): FloatHubController =
            instance ?: synchronized(this) {
                instance ?: FloatHubController(context).also { instance = it }
            }
    }
}
