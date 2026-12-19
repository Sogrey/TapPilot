package top.sogrey.tappilot.ui

import android.content.Context
import android.text.InputType
import android.util.DisplayMetrics
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.TapPoint

/**
 * 事件配置对话框（参考同类项目的事件参数页：类型 + 按类型字段 + 坐标）。
 * 新建（index < 0 且 point 为默认值）或编辑（index >= 0）。
 */
object EventEditDialog {

    fun show(
        context: Context,
        index: Int,
        initial: TapPoint?,
        defaultDelayMs: Long,
        onConfirm: (point: TapPoint, index: Int) -> Unit,
    ) {
        val isNew = initial == null
        val start = initial ?: defaultPoint(context, defaultDelayMs)

        var currentType = start.type

        // ---- 表单控件 ----
        val pad = (context.resources.displayMetrics.density * 20).toInt()

        // 类型选择：竖排（RadioGroup 横排不折行，9 项会溢出屏幕）
        val typeGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
        }
        ActionType.entries.forEach { type ->
            typeGroup.addView(RadioButton(context).apply {
                text = type.label
                id = ViewIds.forType(type)
                isChecked = type == start.type
            })
        }

        val fieldContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        fun field(hintText: String, tag: String, value: String, numeric: Boolean = true, pickable: Boolean = false): TextInputEditText {
            val edit = TextInputEditText(context).apply {
                if (pickable) setHint(String.format("%s（长按选点）", hintText)) else setHint(hintText)
                setText(value)
                this.tag = tag
                if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
                setSingleLine()
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            fieldContainer.addView(edit, lp)
            if (pickable) {
                // 长按输入框 → 退后台 → 十字准星选点 → 按字段归属回填（起点或终点）
                edit.setOnLongClickListener {
                    (context as? android.app.Activity)?.moveTaskToBack(true)
                    val forEnd = tag == Tags.X2 || tag == Tags.Y2
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        top.sogrey.tappilot.overlay.PointPickerController.get(context).pick { x, y ->
                            val tX = if (forEnd) Tags.X2 else Tags.X
                            val tY = if (forEnd) Tags.Y2 else Tags.Y
                            fieldContainer.findViewWithTag<EditText>(tX)?.setText(x.toInt().toString())
                            fieldContainer.findViewWithTag<EditText>(tY)?.setText(y.toInt().toString())
                        }
                    }, 400)
                    true
                }
            }
            return edit
        }

        fun rebuildFields(type: ActionType) {
            fieldContainer.removeAllViews()
            when (type) {
                ActionType.CLICK, ActionType.DOUBLE_CLICK, ActionType.LONG_PRESS -> {
                    field(context.getString(R.string.field_x), Tags.X, start.x.toInt().toString(), pickable = true)
                    field(context.getString(R.string.field_y), Tags.Y, start.y.toInt().toString(), pickable = true)
                    field(context.getString(R.string.field_press_ms), Tags.PRESS, start.pressMs.toString())
                }
                ActionType.SWIPE, ActionType.AREA_CLICK -> {
                    // 滑动：起终点；区域点击：矩形对角点（两字段复用）
                    field(context.getString(R.string.field_x), Tags.X, start.x.toInt().toString(), pickable = true)
                    field(context.getString(R.string.field_y), Tags.Y, start.y.toInt().toString(), pickable = true)
                    field(context.getString(R.string.field_x2), Tags.X2, start.x2.toInt().toString(), pickable = true)
                    field(context.getString(R.string.field_y2), Tags.Y2, start.y2.toInt().toString(), pickable = true)
                    if (type == ActionType.SWIPE) {
                        field(context.getString(R.string.field_swipe_ms), Tags.SWIPE, start.swipeMs.toString())
                    } else {
                        field(context.getString(R.string.field_press_ms), Tags.PRESS, start.pressMs.toString())
                    }
                }
                ActionType.MULTI_CLICK -> {
                    field(context.getString(R.string.field_x), Tags.X, start.x.toInt().toString(), pickable = true)
                    field(context.getString(R.string.field_y), Tags.Y, start.y.toInt().toString(), pickable = true)
                    field(context.getString(R.string.field_fingers), Tags.FINGERS, start.fingerCount.toString())
                    field(context.getString(R.string.field_press_ms), Tags.PRESS, start.pressMs.toString())
                }
                ActionType.DELAY, ActionType.BACK, ActionType.HOME -> Unit
            }
            field(context.getString(R.string.field_delay_ms), Tags.DELAY, start.delayMs.toString())
        }

        rebuildFields(currentType)

        typeGroup.setOnCheckedChangeListener { _, checkedId ->
            currentType = ViewIds.toType(checkedId)
            rebuildFields(currentType)
        }

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(typeGroup)
            addView(fieldContainer)
        }

        val scroll = ScrollView(context).apply { addView(body) }

        AlertDialog.Builder(context)
            .setTitle(
                if (isNew) context.getString(R.string.dlg_event_title_new)
                else context.getString(R.string.dlg_event_title_edit, index + 1)
            )
            .setView(scroll)
            .setPositiveButton(R.string.confirm) { _, _ ->
                fun fValue(tag: String, def: Float): Float =
                    fieldContainer.findViewWithTag<EditText>(tag)?.text?.toString()?.toFloatOrNull() ?: def

                fun lValue(tag: String, def: Long): Long =
                    fieldContainer.findViewWithTag<EditText>(tag)?.text?.toString()?.toLongOrNull() ?: def

                val point = when (currentType) {
                    ActionType.CLICK, ActionType.DOUBLE_CLICK, ActionType.LONG_PRESS -> TapPoint(
                        order = index.coerceAtLeast(0),
                        x = fValue(Tags.X, start.x),
                        y = fValue(Tags.Y, start.y),
                        type = currentType,
                        pressMs = lValue(Tags.PRESS, start.pressMs),
                        delayMs = lValue(Tags.DELAY, start.delayMs),
                    )
                    ActionType.SWIPE -> TapPoint(
                        order = index.coerceAtLeast(0),
                        x = fValue(Tags.X, start.x),
                        y = fValue(Tags.Y, start.y),
                        x2 = fValue(Tags.X2, start.x2),
                        y2 = fValue(Tags.Y2, start.y2),
                        type = currentType,
                        swipeMs = lValue(Tags.SWIPE, start.swipeMs),
                        delayMs = lValue(Tags.DELAY, start.delayMs),
                    )
                    ActionType.AREA_CLICK -> TapPoint(
                        order = index.coerceAtLeast(0),
                        x = fValue(Tags.X, start.x),
                        y = fValue(Tags.Y, start.y),
                        x2 = fValue(Tags.X2, start.x2),
                        y2 = fValue(Tags.Y2, start.y2),
                        type = currentType,
                        pressMs = lValue(Tags.PRESS, start.pressMs),
                        delayMs = lValue(Tags.DELAY, start.delayMs),
                    )
                    ActionType.MULTI_CLICK -> TapPoint(
                        order = index.coerceAtLeast(0),
                        x = fValue(Tags.X, start.x),
                        y = fValue(Tags.Y, start.y),
                        type = currentType,
                        fingerCount = lValue(Tags.FINGERS, start.fingerCount.toLong()).toInt().coerceIn(2, 5),
                        pressMs = lValue(Tags.PRESS, start.pressMs),
                        delayMs = lValue(Tags.DELAY, start.delayMs),
                    )
                    ActionType.DELAY, ActionType.BACK, ActionType.HOME -> TapPoint(
                        order = index.coerceAtLeast(0),
                        x = 0f, y = 0f,
                        type = currentType,
                        delayMs = lValue(Tags.DELAY, start.delayMs),
                    )
                }
                onConfirm(point, index)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun defaultPoint(context: Context, delayMs: Long): TapPoint {
        val dm = DisplayMetrics()
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return TapPoint(
            order = 0,
            x = dm.widthPixels / 2f,
            y = dm.heightPixels / 2f,
            type = ActionType.CLICK,
            delayMs = delayMs,
        )
    }

    private object ViewIds {
        private val map = mutableMapOf<Int, ActionType>()
        private var next = 1000

        fun forType(type: ActionType): Int {
            // 稳定 id：枚举序号 + 1000
            val id = 1000 + type.ordinal
            map[id] = type
            return id
        }

        fun toType(id: Int): ActionType = map[id] ?: ActionType.CLICK
    }

    private object Tags {
        const val X = "x"
        const val Y = "y"
        const val X2 = "x2"
        const val Y2 = "y2"
        const val PRESS = "press"
        const val SWIPE = "swipe"
        const val FINGERS = "fingers"
        const val DELAY = "delay"
    }
}
