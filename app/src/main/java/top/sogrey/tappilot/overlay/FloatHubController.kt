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
import kotlinx.coroutines.launch
import kotlin.math.abs
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.Repos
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
 * - 「关闭」= 停止运行 + 收起控制条 / 标记层 / 流程面板。
 *
 * 标记层（D4-4）：「显示」开关控制；添加事件后默认开启；标记可拖动改坐标。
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
    private var markerVisible = false       // 「显示」开关：事件位置标记层

    /**
     * 运行中锁定（v0.3.1）：脚本自己的手势可能落在控制条坐标上，把面板点开、把状态切乱，
     * 造成「点停止无效/失控」。运行中：除「运行/停止」一格外全部按钮禁用；
     * 新一轮手势若命中 rail 区域则跳过（防自伤）。
     */
    @Volatile private var runningLocked = false
    private var railBounds = android.graphics.Rect()  // 命中检测用（屏幕坐标系）

    /** 编辑会话脚本（流程面板/标记拖动改动后同步，运行与保存都用它当最新快照）。 */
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
        refreshMarkers()
    }

    fun hide() {
        MarkerLayerController.get(appContext).clear()
        FlowPanelController.get(appContext).dismiss()
        TapPilotService.instance?.scriptRunner?.removeStateListener(stateListener)
        removeRail()
    }

    // ---- 状态响应 ----

    private fun onRunnerStateChanged(state: RunState) {
        runningLocked = state == RunState.RUNNING || state == RunState.PAUSED
        // 脚本运行时点位标记不可触摸：注入手势穿透到下层应用，不打到图标上（v0.3.2）
        MarkerLayerController.get(appContext).setRunMode(runningLocked)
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
        applyRunningLock()
    }

    /** 运行中锁定：除运行/停止格外全部禁用 + 记录 rail 命中区。 */
    private fun applyRunningLock() {
        val r = rail ?: return
        val lock = runningLocked
        if (expanded) {
            listOf(R.id.btn_hub_add, R.id.btn_hub_show, R.id.btn_hub_flow,
                R.id.btn_hub_settings, R.id.btn_hub_close, R.id.btn_hub_collapse).forEach { id ->
                r.findViewById<View>(id)?.run { isEnabled = !lock; alpha = if (lock) 0.4f else 1f }
            }
        }
        updateRailBounds()
        top.sogrey.tappilot.service.GesturePlayer.selfHitGuard = if (lock) {{ x, y -> railBounds.contains(x.toInt(), y.toInt()) }} else null
    }

    /** rail 实时屏坐标。
     *  注意必须布局完成后调用：addView 后立即 getLocationOnScreen 拿到的是空 rect
     *  （v0.3.1 实测：selfHitGuard 因此从未拦截过任何手势，护栏形同虚设）。 */
    private fun updateRailBounds() {
        val r = rail ?: return
        val loc = IntArray(2)
        r.getLocationOnScreen(loc)
        railBounds.set(loc[0], loc[1], loc[0] + r.width, loc[1] + r.height)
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
        refreshShowButton()
        // 布局完成后再取坐标，selfHitGuard 命中区才是真实值（直接调拿到的是空 rect）
        view.post { applyRunningLock() }
    }

    private fun bindCollapsed(view: View) {
        view.setOnClickListener { onRunAction() }
    }

    /** 展开态 7 格点击绑定（v0.3.2：去掉「保存」，修改实时自动落库）。 */
    private fun bindExpanded(view: View) {
        view.findViewById<View>(R.id.btn_hub_action)?.setOnClickListener { onRunAction() }
        view.findViewById<View>(R.id.btn_hub_add)?.setOnClickListener { openFlowPanel(addMode = true) }
        view.findViewById<View>(R.id.btn_hub_show)?.setOnClickListener { onToggleMarkers() }
        view.findViewById<View>(R.id.btn_hub_flow)?.setOnClickListener { openFlowPanel(addMode = false) }
        view.findViewById<View>(R.id.btn_hub_settings)?.setOnClickListener { onSettingsAction() }
        view.findViewById<View>(R.id.btn_hub_close)?.setOnClickListener { onCloseAction() }
        view.findViewById<View>(R.id.btn_hub_collapse)?.setOnClickListener {
            userCollapsed = true
            addRail(expandedState = false)
        }
    }

    private fun expandByUser() {
        userCollapsed = false
        addRail(expandedState = true)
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

    // ---- 流程面板 ----

    /** 「添加」/「流程列表」入口：打开悬浮流程面板（无脚本会话时提示）。 */
    private fun openFlowPanel(addMode: Boolean) {
        val script = currentScript()
        if (script == null) {
            Toast.makeText(appContext, R.string.hub_no_script, Toast.LENGTH_SHORT).show()
            return
        }
        FlowPanelController.get(appContext).show(
            script,
            startInAddMode = addMode,
            onChanged = { updated ->
                working = updated
                lastScript = updated
                persistScript(updated)
                refreshMarkers()
            },
            onEventAdded = {
                // 用户规格：添加事件后默认在屏幕上绘制标记层
                markerVisible = true
                refreshShowButton()
                refreshMarkers()
            },
        )
    }

    /** 会话脚本（含未保存的编辑态）。 */
    private fun currentScript(): TapScript? = working ?: lastScript

    /**
     * 实时自动保存（v0.3.2 用户规格）：所有悬浮层修改——流程面板事件增删改、
     * 点位拖动、脚本设置——均即时落库，不再需要「保存」按钮。
     */
    private fun persistScript(s: TapScript) {
        if (s.id == 0L) return // 未落库的新建脚本不落
        scope.launch {
            runCatching { Repos.repository(appContext).update(s) }
                .onFailure { android.util.Log.e("TapPilotHub", "persist failed", it) }
        }
    }

    // ---- 标记层（D4-4） ----

    /** 「显示」：事件位置标记层显隐；图标着色指示开关状态。 */
    private fun onToggleMarkers() {
        val script = currentScript()
        if (script == null) {
            Toast.makeText(appContext, R.string.hub_no_script, Toast.LENGTH_SHORT).show()
            return
        }
        markerVisible = !markerVisible
        if (markerVisible) {
            showMarkers(script)
        } else {
            MarkerLayerController.get(appContext).clear()
            refreshShowButton()
        }
    }

    /** 标记层刷新：不可见时不动；可见时按当前脚本重建。 */
    private fun refreshMarkers() {
        if (!markerVisible) return
        val script = currentScript() ?: return
        showMarkers(script)
    }

    private fun showMarkers(script: TapScript) {
        MarkerLayerController.get(appContext).show(
            script,
            onMoved = { order, field, x, y -> onMarkerMoved(order, field, x, y) },
            onTap = { order -> onMarkerTap(order) },
        )
        // 画布窗口可能盖住控制条——重新挂载控制条提升到 z-order 顶部
        if (rail != null) {
            val r = rail!!
            runCatching { wm.removeView(r) }
            addRail(expandedState = expanded)
        }
        refreshShowButton() // 在新 rail 上刷新图标
    }

    /** 点位图标短按：打开流程面板并进入该事件参数编辑。 */
    private fun onMarkerTap(order: Int) {
        val script = currentScript() ?: return
        if (order !in script.points.indices) return
        FlowPanelController.get(appContext).show(
            script,
            startInAddMode = false,
            onChanged = { updated ->
                working = updated
                lastScript = updated
                persistScript(updated)
            },
        )
        FlowPanelController.get(appContext).editEvent(order)
    }

    /**
     * 标记拖动：新坐标回写对应字段（滑动终点/多指点位都按各自字段），
     * 同步会话脚本与流程面板列表。
     */
    private fun onMarkerMoved(order: Int, field: top.sogrey.tappilot.overlay.MarkerLayerController.CoordField, x: Float, y: Float) {
        val updated = currentScript()?.let { s ->
            if (order !in s.points.indices) return@let null
            val points = s.points.toMutableList()
            val p = points[order]
            points[order] = when (field) {
                top.sogrey.tappilot.overlay.MarkerLayerController.CoordField.X -> p.copy(x = x, y = y)
                top.sogrey.tappilot.overlay.MarkerLayerController.CoordField.Y -> p.copy(y = y)
                top.sogrey.tappilot.overlay.MarkerLayerController.CoordField.X2 -> p.copy(x2 = x, y2 = y)
                top.sogrey.tappilot.overlay.MarkerLayerController.CoordField.Y2 -> p.copy(y2 = y)
            }
            s.copy(points = points)
        } ?: return
        working = updated
        lastScript = updated
        persistScript(updated)
        FlowPanelController.get(appContext).syncFromOutside(updated)
    }

    /** 「显示」按钮染色：开→橄榄绿。 */
    private fun refreshShowButton() {
        val r = rail ?: return
        if (!expanded) return
        val color = appContext.getColor(if (markerVisible) R.color.perm_ok else R.color.hub_icon)
        r.findViewById<ImageView>(R.id.img_hub_show)?.apply {
            setColorFilter(color)
            setImageResource(if (markerVisible) R.drawable.ic_visibility else R.drawable.ic_visibility_off)
        }
        r.findViewById<TextView>(R.id.text_hub_show)?.setTextColor(color)
    }

    // ---- 设置 / 保存 / 关闭（D4-5） ----

    /** 「设置」：打开脚本级设置面板（用户规格：仅此脚本有效）；确认即实时落库。 */
    private fun onSettingsAction() {
        val script = currentScript()
        if (script == null) {
            Toast.makeText(appContext, R.string.hub_no_script, Toast.LENGTH_SHORT).show()
            return
        }
        SettingsPanelController.get(appContext).show(script) { updated ->
            working = updated
            lastScript = updated
            persistScript(updated)
        }
    }

    /** 占位提示。 */
    private fun wip(resId: Int) {
        Toast.makeText(appContext, resId, Toast.LENGTH_SHORT).show()
    }

    /** 「关闭」：停止运行并移除全部悬浮 UI（控制条/标记/面板）。Toast 反馈让操作可感知。 */
    private fun onCloseAction() {
        TapPilotService.instance?.scriptRunner?.stop()
        hide()
        Toast.makeText(appContext, R.string.hub_closed, Toast.LENGTH_SHORT).show()
    }

    // ---- 拖拽 ----

    /** 仅纵向拖动，x 固定贴右缘；记住位置供展开/收起切换复用。 */
    private fun moveRail(view: View, dy: Int) {
        val lp = railLp ?: return
        val dm = realMetrics()
        lp.y = (lp.y + dy).coerceIn(0, (dm.heightPixels - view.height).coerceAtLeast(0))
        lastY = lp.y
        wm.updateViewLayout(view, lp)
        // 运行中拖动后同步拦截区，否则脚本手势可能命中新位置（旧 bounds 失效）
        if (runningLocked) view.post { updateRailBounds() }
    }

    /**
     * 统一的触摸处理：拖动纵向移动 + 单击派发 + 长按回调。
     *
     * 展开态每个格子都 clickable，会吃掉父容器的触摸事件，所以必须给「根视图 + 可点击的子项」都挂上，
     * 否则从按钮上按下就拖不动。
     *
     * 只给 isClickable 的子项挂：收起态的 icon/label 不可点击，事件自然回落到根视图；
     * 若给它们也挂监听，ACTION_UP 时 v.isClickable=false 会吞掉点击——
     * icon/label 几乎占满整格，等于收起态点不到任何东西（v0.3.1 实测「点停止无效」的根因）。
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun installTouch(root: View, onLongPress: (() -> Unit)?) {
        installTouchOn(root, onLongPress)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i)
                if (child.isClickable) installTouchOn(child, onLongPress)
            }
        }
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
                    // 用户正在触摸控制条：脚本手势让路（防注入冲突，见 GesturePlayer.userTouching）
                    top.sogrey.tappilot.service.GesturePlayer.userTouching = true
                    lastY = event.rawY.also { downY = it }
                    downAt = SystemClock.elapsedRealtime()
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - lastY).toInt()
                    lastY = event.rawY
                    val dx = (event.rawX - 0f).toInt()
                    if (abs(event.rawY - downY) > slop) moved = true
                    if (moved) rail?.let { moveRail(it, dy) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    top.sogrey.tappilot.service.GesturePlayer.userTouching = false
                    if (event.actionMasked == MotionEvent.ACTION_UP && !moved) {
                        // 运行中锁定：禁用按钮不吃点击（v0.3.1 失控修复的一部分）
                        if (!v.isEnabled && v is ViewGroup) return@setOnTouchListener true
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
        top.sogrey.tappilot.service.GesturePlayer.selfHitGuard = null
        top.sogrey.tappilot.service.GesturePlayer.userTouching = false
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

        /** 保存等异步动作用（无生命周期依赖，短任务即发即忘）。 */
        private val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob(),
        )

        @Volatile
        private var instance: FloatHubController? = null

        fun get(context: Context): FloatHubController =
            instance ?: synchronized(this) {
                instance ?: FloatHubController(context).also { instance = it }
            }
    }
}
