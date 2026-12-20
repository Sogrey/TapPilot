package top.sogrey.tappilot.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript
import top.sogrey.tappilot.ui.EventForm
import top.sogrey.tappilot.ui.EventListAdapter

/**
 * 悬浮流程面板（D4-3）：脚本事件的有序编辑主战场。
 *
 * 一个 overlay 窗口两个互斥视图：
 * - 列表视图：拖拽排序（长按条目）/ 上移 / 下移 / 删除 / 点击条目进编辑；
 * - 编辑视图：EventForm（类型 + 参数 + 坐标长按准星选点）。
 *
 * 修改只发生在内存（onChanged 回调），落库交给控制条「保存」（D4-5）。
 */
class FlowPanelController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val themed = android.view.ContextThemeWrapper(appContext, R.style.Theme_TapPilot)
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var panel: View? = null
    private var lp: WindowManager.LayoutParams? = null
    private var working: TapScript? = null
    private var onChanged: ((TapScript) -> Unit)? = null

    /** 编辑中的事件列表（内存态）。 */
    private val events = mutableListOf<TapPoint>()
    private var adapter: EventListAdapter? = null
    private var editingIndex = -1
    private var currentForm: EventForm? = null
    private var onEventAdded: (() -> Unit)? = null
    private var typePicker: LinearLayout? = null
    private var editSwitcher: LinearLayout? = null
    private var switcherPrev: android.widget.Button? = null
    private var switcherTitle: android.widget.TextView? = null
    private var switcherNext: android.widget.Button? = null

    val isShown: Boolean get() = panel != null

    /** 打开（或复用）面板。startInAddMode=true 先展示事件类型选择（v0.3.2 用户规格），不直接进表单。 */
    fun show(
        script: TapScript,
        startInAddMode: Boolean,
        onChanged: (TapScript) -> Unit,
        onEventAdded: (() -> Unit)? = null,
    ) {
        working = script
        this.onChanged = onChanged
        this.onEventAdded = onEventAdded
        if (!isShown) addPanel()
        events.clear()
        events.addAll(script.points)
        adapter?.submitList(events.toList())
        panel?.findViewById<TextView>(R.id.text_flow_script_name)?.text = script.name
        panel?.findViewById<View>(R.id.text_flow_empty)?.visibility =
            if (events.isEmpty()) View.VISIBLE else View.GONE
        if (startInAddMode) showTypePicker() else showList()
    }

    /** 外部入口：打开流程面板并直接进入指定事件的参数编辑（点位图标短按触发）。 */
    fun editEvent(order: Int) {
        if (order !in events.indices) return
        startEdit(order)
    }

    fun dismiss() {
        clearForm()
        setFocusable(false)
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        lp = null
        typePicker = null // 必须复位：否则重建面板时 addTypePicker 早退，新面板拿不到类型选择器（v0.3.2 空白根因）
    }

    // ---- 窗口 ----

    private fun addPanel() {
        if (!android.provider.Settings.canDrawOverlays(appContext)) return
        val view = runCatching {
            LayoutInflater.from(themed).inflate(R.layout.view_flow_panel, null)
        }.onFailure {
            android.util.Log.e("TapPilotFlow", "inflate flow panel failed", it)
        }.getOrNull() ?: return

        val dm = realMetrics()
        val window = WindowManager.LayoutParams(
            (dm.widthPixels * 0.78f).toInt(),
            (dm.heightPixels * 0.7f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        bindPanel(view)
        bindTitleDrag(view)

        lp = window
        panel = view
        runCatching { wm.addView(view, window) }
            .onFailure { android.util.Log.e("TapPilotFlow", "addView flow panel failed", it) }
    }

    private fun bindPanel(view: View) {
        adapter = EventListAdapter(
            onEdit = { index -> startEdit(index) },
            onMoveUp = { index -> manuallyMove(index, -1) },
            onMoveDown = { index -> manuallyMove(index, +1) },
            onDelete = { index ->
                events.removeAt(index)
                commit()
            },
        ).also { ad ->
            view.findViewById<RecyclerView>(R.id.flow_recycler)?.apply {
                layoutManager = LinearLayoutManager(view.context)
                adapter = ad
                attachDragSort(this)
            }
        }

        view.findViewById<View>(R.id.btn_flow_close)?.setOnClickListener { dismiss() }
        view.findViewById<View>(R.id.btn_flow_add)?.setOnClickListener { showTypePicker() }
        view.findViewById<Button>(R.id.btn_flow_cancel)?.setOnClickListener { showList() }
        view.findViewById<Button>(R.id.btn_flow_ok)?.setOnClickListener { confirmEdit() }
        addTypePicker(view)
    }

    /** 类型选择视图（v0.3.2）：【添加】先选事件类型，选完进表单（坐标默认屏幕中心，拖点位图标调整）。 */
    private fun addTypePicker(view: View) {
        // 已有且仍挂在层级上才复用；脱离（旧面板被移除）必须重建，否则新面板空白
        if (typePicker != null && typePicker!!.parent != null) return
        val density = view.resources.displayMetrics.density
        val picker = LinearLayout(view.context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (density * 6).toInt(), 0, 0)
        }
        ActionType.entries.forEach { type ->
            picker.addView(android.widget.Button(view.context).apply {
                text = type.label
                setOnClickListener { startAddEvent(type) }
            })
        }
        (view as? ViewGroup)?.addView(picker)
        typePicker = picker
    }

    /**
     * 选定类型即创建事件（v0.3.2 用户规格）：面板直接关闭，屏幕上出现点位图标
     * 由用户拖拽定坐标；点图标后再弹参数窗（类型不再显示）。
     */
    private fun startAddEvent(type: ActionType) {
        val current = working ?: return
        val point = EventForm.defaultForNew(viewContextForForm(), type, current.globalIntervalMs)
        events.add(point.copy(order = events.size))
        commit()
        runCatching { onEventAdded?.invoke() }
            .onFailure { android.util.Log.e("TapPilotFlow", "onEventAdded callback failed", it) }
        dismiss()
    }

    private fun showTypePicker() {
        val p = panel ?: return
        editingIndex = -1
        clearForm()
        setFocusable(false)
        setPanelTitle(appContext.getString(R.string.type_picker_title))
        p.findViewById<View>(R.id.layout_flow_edit)?.visibility = View.GONE
        p.findViewById<View>(R.id.layout_flow_list)?.visibility = View.GONE
        p.findViewById<View>(R.id.btn_flow_add)?.visibility = View.GONE
        typePicker?.visibility = View.VISIBLE
    }

    /** 面板标题随视图切换（用户规格：类型选择界面不能顶着「流程列表」标题）。 */
    private fun setPanelTitle(text: String) {
        panel?.findViewById<TextView>(R.id.text_flow_title)?.text = text
    }

    /** 长按条目拖拽排序。 */
    private fun attachDragSort(recycler: RecyclerView) {
        ItemTouchHelper(object : ItemTouchHelper.Callback() {
            override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int =
                makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)

            override fun onMove(
                rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder,
            ): Boolean {
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                events.add(to, events.removeAt(from))
                adapter?.notifyItemMoved(from, to)
                commit(notifyList = false)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun isLongPressDragEnabled(): Boolean = true

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                // 拖放结束：统一重排序号并刷新列表快照（拖拽途中不 submitList 避免与 diff 冲突）
                commit()
            }
        }).attachToRecyclerView(recycler)
    }

    /** 标题栏拖动整块面板。 */
    @SuppressLint("ClickableViewAccessibility")
    private fun bindTitleDrag(view: View) {
        val title = view.findViewById<View>(R.id.text_flow_title) ?: return
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        title.setOnTouchListener { v, event ->
            val l = lp ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = l.x; startY = l.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (kotlin.math.abs(event.rawX - downX) > v.width / 4f ||
                            kotlin.math.abs(event.rawY - downY) > 12f)
                    ) dragging = true
                    if (dragging) {
                        l.gravity = Gravity.TOP or Gravity.START
                        l.x = startX + (event.rawX - downX).toInt()
                        l.y = startY + (event.rawY - downY).toInt()
                        runCatching { wm.updateViewLayout(view, l) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    // ---- 列表 / 编辑切换 ----

    private fun showList() {
        val p = panel ?: return
        editingIndex = -1
        clearForm()
        setFocusable(false)
        setPanelTitle(appContext.getString(R.string.flow_panel_title))
        typePicker?.visibility = View.GONE
        p.findViewById<View>(R.id.layout_flow_edit)?.visibility = View.GONE
        p.findViewById<View>(R.id.layout_flow_list)?.visibility = View.VISIBLE
        p.findViewById<View>(R.id.btn_flow_add)?.visibility = View.VISIBLE
    }

    private fun startEdit(index: Int) {
        val current = working ?: return
        val p = panel ?: return
        if (index !in events.indices) return
        editingIndex = index

        // 编辑既有事件：类型已定，只配行为参数（showTypeSelector=false）
        val form = EventForm.build(viewContextForForm(), events[index], current.globalIntervalMs, showTypeSelector = false)
        currentForm = form

        // 面板标题即「编辑事件 N」（内部标题行冗余，不再重复设置）
        setPanelTitle(appContext.getString(R.string.dlg_event_title_edit, index + 1))
        p.findViewById<View>(R.id.text_flow_edit_title)?.visibility = View.GONE
        // 左上角事件切换器（用户规格：编辑中可切换流程列表中其他事件继续编辑）
        ensureEditSwitcher(p)
        switcherTitle?.text = appContext.getString(R.string.dlg_event_title_edit, index + 1) +
            " · " + events[index].type.label
        p.findViewById<android.view.ViewGroup>(R.id.flow_form_host)?.apply {
            removeAllViews()
            addView(
                form.view,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        typePicker?.visibility = View.GONE
        p.findViewById<View>(R.id.layout_flow_edit)?.visibility = View.VISIBLE
        p.findViewById<View>(R.id.layout_flow_list)?.visibility = View.GONE
        p.findViewById<View>(R.id.btn_flow_add)?.visibility = View.GONE
        setFocusable(true)
    }

    /**
     * 事件切换（用户规格，参考同类项目编辑窗左上角切换器）：
     * 自动保存当前编辑 → 切到上一个/下一个事件继续编辑（循环）。
     */
    private fun switchEvent(delta: Int) {
        val form = currentForm ?: return
        if (editingIndex !in events.indices) return
        events[editingIndex] = form.readPoint(editingIndex).copy(order = editingIndex)
        val target = (editingIndex + delta).mod(events.size)
        startEdit(target)
        commit()
    }

    /** 编辑窗顶部切换行：上/下一个事件切换 + 当前事件标题。 */
    private fun ensureEditSwitcher(p: View) {
        val root = p.findViewById<android.view.ViewGroup>(R.id.layout_flow_edit) ?: return
        if (editSwitcher != null) return
        val density = p.resources.displayMetrics.density
        val row = LinearLayout(p.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (density * 4).toInt())
        }
        switcherPrev = android.widget.Button(p.context).apply {
            text = "‹ " + p.context.getString(R.string.edit_event_prev)
            setOnClickListener { switchEvent(-1) }
        }
        switcherTitle = android.widget.TextView(p.context).apply {
            textSize = 14f
            setTextColor(p.context.getColor(R.color.hub_icon))
            setPadding((density * 8).toInt(), 0, (density * 8).toInt(), 0)
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxLines = 1
        }
        switcherNext = android.widget.Button(p.context).apply {
            text = p.context.getString(R.string.edit_event_next) + " ›"
            setOnClickListener { switchEvent(1) }
        }
        row.addView(switcherPrev, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(switcherTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(switcherNext, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(row, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        editSwitcher = row
    }

    private fun confirmEdit() {
        val form = currentForm ?: return showList()
        val point = form.readPoint(editingIndex)
        if (editingIndex in events.indices) {
            events[editingIndex] = point.copy(order = editingIndex)
        }
        commit()
        showList()
    }

    /** 会话脚本被外部修改（如标记拖动改坐标）：同步到列表（正在编辑时不强行覆盖）。 */
    fun syncFromOutside(script: TapScript) {
        working = script
        if (!isShown || editingIndex >= 0) return
        events.clear()
        events.addAll(script.points)
        adapter?.submitList(events.toList())
        panel?.findViewById<TextView>(R.id.text_flow_script_name)?.text = script.name
        panel?.findViewById<View>(R.id.text_flow_empty)?.visibility =
            if (events.isEmpty()) View.VISIBLE else View.GONE
    }
    private fun clearForm() {
        panel?.findViewById<android.view.ViewGroup>(R.id.flow_form_host)?.removeAllViews()
        currentForm = null
    }

    private fun manuallyMove(index: Int, delta: Int) {
        val target = index + delta
        if (target < 0 || target >= events.size) return
        events[index] = events[target].also { events[target] = events[index] }
        commit()
    }

    /** 事件集变更：重排序号 → 刷列表 → 通知宿主（控制条会同步运行态脚本）。 */
    private fun commit(notifyList: Boolean = true) {
        for (i in events.indices) events[i] = events[i].copy(order = i)
        val updated = working?.copy(points = events.toList()) ?: return
        working = updated
        if (notifyList) adapter?.submitList(events.toList())
        panel?.findViewById<View>(R.id.text_flow_empty)?.visibility =
            if (events.isEmpty()) View.VISIBLE else View.GONE
        runCatching { onChanged?.invoke(updated) }
            .onFailure { android.util.Log.e("TapPilotFlow", "onChanged callback failed", it) }
    }

    /** 表单宿主上下文：面板本身已用 ThemedContext，直接复用。 */
    private fun viewContextForForm(): Context = themed

    /** 编辑视图含 EditText：动态切 window 焦点标志（编辑 focusable，列表 not-focusable）。 */
    private fun setFocusable(focusable: Boolean) {
        val p = panel ?: return
        val l = lp ?: return
        val nf = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        l.flags = if (focusable) l.flags and nf.inv() else l.flags or nf
        runCatching { wm.updateViewLayout(p, l) }
            .onFailure { android.util.Log.e("TapPilotFlow", "update flags failed", it) }
    }

    private fun realMetrics(): DisplayMetrics {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return dm
    }

    companion object {
        @Volatile
        private var instance: FlowPanelController? = null

        fun get(context: Context): FlowPanelController =
            instance ?: synchronized(this) {
                instance ?: FlowPanelController(context).also { instance = it }
            }
    }
}
