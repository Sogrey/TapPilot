package top.sogrey.tappilot.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.RadioGroup
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.LoopMode
import top.sogrey.tappilot.data.model.TapScript

/**
 * 悬浮脚本设置面板（D4-5，用户规格：设置仅对当前脚本有效）。
 * 字段与项目编辑页一致：名称 / 循环模式 / 循环次数 / 全局间隔 / 抖动半径 / 间隔抖动。
 * 确认后回调更新脚本（不落库，落库由控制条「保存」做）。
 */
class SettingsPanelController private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var panel: View? = null
    private var lp: WindowManager.LayoutParams? = null
    private var working: TapScript? = null
    private var onConfirmRef: ((TapScript) -> Unit)? = null

    val isShown: Boolean get() = panel != null

    fun show(script: TapScript, onConfirm: (TapScript) -> Unit) {
        working = script
        onConfirmRef = onConfirm
        if (panel == null) addPanel()
        bindValues(script)
    }

    fun dismiss() {
        setFocusable(false)
        panel?.let { runCatching { wm.removeView(it) } }
        panel = null
        lp = null
    }

    private fun addPanel() {
        if (!android.provider.Settings.canDrawOverlays(appContext)) return
        val view = runCatching {
            val themed = android.view.ContextThemeWrapper(appContext, R.style.Theme_TapPilot)
            LayoutInflater.from(themed).inflate(R.layout.view_settings_panel, null)
        }.onFailure {
            android.util.Log.e("TapPilotSettings", "inflate settings panel failed", it)
        }.getOrNull() ?: return

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        view.findViewById<View>(R.id.btn_set_close)?.setOnClickListener { dismiss() }
        view.findViewById<View>(R.id.btn_set_cancel)?.setOnClickListener { dismiss() }
        view.findViewById<View>(R.id.btn_set_ok)?.setOnClickListener { confirm() }

        this.lp = lp
        panel = view
        runCatching { wm.addView(view, lp) }
            .onFailure { android.util.Log.e("TapPilotSettings", "addView settings panel failed", it) }
    }

    private fun bindValues(s: TapScript) {
        val p = panel ?: return
        p.findViewById<EditText>(R.id.edit_set_name)?.setText(s.name)
        p.findViewById<RadioGroup>(R.id.group_set_loop)?.check(
            when (s.loopMode) {
                LoopMode.SINGLE -> R.id.radio_set_single
                LoopMode.SEQUENCE -> R.id.radio_set_sequence
                LoopMode.INFINITE -> R.id.radio_set_infinite
            }
        )
        p.findViewById<EditText>(R.id.edit_set_loop_count)?.setText(s.loopCount.toString())
        p.findViewById<EditText>(R.id.edit_set_interval)?.setText(s.globalIntervalMs.toString())
        p.findViewById<EditText>(R.id.edit_set_jitter_radius)?.setText(s.jitterRadiusPx.toString())
        p.findViewById<EditText>(R.id.edit_set_jitter_interval)?.setText(s.jitterIntervalMs.toString())
        setFocusable(true)
    }

    private fun confirm() {
        val s = working ?: return dismiss()
        val p = panel ?: return dismiss()
        val name = p.findViewById<EditText>(R.id.edit_set_name)?.text?.toString()?.trim().orEmpty()
            .ifEmpty { s.name }
        val loopMode = when (p.findViewById<RadioGroup>(R.id.group_set_loop)?.checkedRadioButtonId) {
            R.id.radio_set_sequence -> LoopMode.SEQUENCE
            R.id.radio_set_infinite -> LoopMode.INFINITE
            else -> LoopMode.SINGLE
        }

        fun l(id: Int, def: Long): Long =
            p.findViewById<EditText>(id)?.text?.toString()?.toLongOrNull() ?: def

        val updated = s.copy(
            name = name,
            loopMode = loopMode,
            loopCount = l(R.id.edit_set_loop_count, s.loopCount.toLong()).toInt().coerceAtLeast(1),
            globalIntervalMs = l(R.id.edit_set_interval, s.globalIntervalMs),
            jitterRadiusPx = l(R.id.edit_set_jitter_radius, s.jitterRadiusPx.toLong()).toInt().coerceAtLeast(0),
            jitterIntervalMs = l(R.id.edit_set_jitter_interval, s.jitterIntervalMs),
        )
        runCatching { onConfirmRef?.invoke(updated) }
            .onFailure { android.util.Log.e("TapPilotSettings", "onConfirm failed", it) }
        dismiss()
    }

    /** 面板含 EditText：需要键盘输入时切焦点标志。 */
    private fun setFocusable(focusable: Boolean) {
        val p = panel ?: return
        val l = lp ?: return
        val nf = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        l.flags = if (focusable) l.flags and nf.inv() else l.flags or nf
        runCatching { wm.updateViewLayout(p, l) }
            .onFailure { android.util.Log.e("TapPilotSettings", "update flags failed", it) }
    }

    companion object {
        @Volatile
        private var instance: SettingsPanelController? = null

        fun get(context: Context): SettingsPanelController =
            instance ?: synchronized(this) {
                instance ?: SettingsPanelController(context).also { instance = it }
            }
    }
}
