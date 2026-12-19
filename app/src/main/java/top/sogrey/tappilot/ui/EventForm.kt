package top.sogrey.tappilot.ui

import android.content.Context
import android.text.InputType
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.TapPoint

/**
 * 事件参数表单（应用内对话框与悬浮流程面板共用）。
 *
 * 由 EventEditDialog（Activity 对话框）与 FlowPanelController（overlay 面板）构建：
 * - 表单视图：类型（竖排单选）+ 按类型字段（坐标可长按准星选点）+ 延时；
 * - readPoint(index)：收集当前输入生成 TapPoint。
 */
class EventForm private constructor(
    private val context: Context,
    private val start: TapPoint,
) {

    /** 装进宿主容器的根视图（ScrollView）。 */
    val view: View

    private var currentType = start.type
    private val typeGroup: RadioGroup
    private val fieldContainer: LinearLayout

    init {
        val pad = (context.resources.displayMetrics.density * 20).toInt()
        val density = context.resources.displayMetrics.density
        fun sectionTitle(text: String) = android.widget.TextView(context).apply {
            this.text = text
            textSize = 12f
            setTextColor(0xFF666666.toInt())
            setPadding(0, (density * 10).toInt(), 0, (density * 4).toInt())
        }

        // 类型选择：竖排（RadioGroup 横排不折行，9 项会溢出屏幕）
        typeGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
        }
        ActionType.entries.forEach { type ->
            typeGroup.addView(RadioButton(context).apply {
                text = type.label
                id = ViewIds.forType(type)
                isChecked = type == start.type
            })
        }

        fieldContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        rebuildFields(currentType)

        typeGroup.setOnCheckedChangeListener { _, checkedId ->
            currentType = ViewIds.toType(checkedId)
            rebuildFields(currentType)
        }

        view = ScrollView(context).apply {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, 0)
                addView(sectionTitle(context.getString(R.string.field_type_label)))
                addView(typeGroup)
                addView(sectionTitle(context.getString(R.string.field_param_label)))
                addView(fieldContainer)
            })
        }
    }

    private fun rebuildFields(type: ActionType) {
        fieldContainer.removeAllViews()
        fun addField(labelText: String, unitText: String, tag: String, value: String, pickable: Boolean = false, numeric: Boolean = true) {
            // Material Outlined 风格（v0.3.1 与悬浮设置面板统一）：XML item_form_outlined_field，
            // 描边圆角框 + 浮动标签（标签带单位），与截取的设置面板视觉一致
            val density = context.resources.displayMetrics.density
            val layout = android.view.LayoutInflater.from(context)
                .inflate(R.layout.item_form_outlined_field, fieldContainer, false) as com.google.android.material.textfield.TextInputLayout
            layout.hint = if (unitText.isEmpty()) labelText else "$labelText $unitText"
            val edit = (layout.findViewById<EditText>(R.id.edit_field))!!.apply {
                setText(value)
                this.tag = tag
                if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
                setSingleLine()
                textSize = 15f
            }
            fieldContainer.addView(layout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (density * 4).toInt(); bottomMargin = (density * 4).toInt()
            })
            if (pickable) {
                // 长按输入框 → 十字准星选点 → 按字段归属回填（起点或终点）
                // 应用内对话框先退后台；overlay 场景（无 Activity）应用本已在目标界面，直接选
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
                    }, if (context is android.app.Activity) 400L else 150L)
                    true
                }
            }
        }

        when (type) {
            ActionType.CLICK, ActionType.DOUBLE_CLICK, ActionType.LONG_PRESS -> {
                addField(context.getString(R.string.field_x), "px", Tags.X, start.x.toInt().toString(), pickable = true)
                addField(context.getString(R.string.field_y), "px", Tags.Y, start.y.toInt().toString(), pickable = true)
                addField(context.getString(R.string.field_press_ms), "ms", Tags.PRESS, start.pressMs.toString())
            }
            ActionType.SWIPE, ActionType.AREA_CLICK -> {
                // 滑动：起终点；区域点击：矩形对角点（两字段复用）
                addField(context.getString(R.string.field_x), "px", Tags.X, start.x.toInt().toString(), pickable = true)
                addField(context.getString(R.string.field_y), "px", Tags.Y, start.y.toInt().toString(), pickable = true)
                addField(context.getString(R.string.field_x2), "px", Tags.X2, start.x2.toInt().toString(), pickable = true)
                addField(context.getString(R.string.field_y2), "px", Tags.Y2, start.y2.toInt().toString(), pickable = true)
                if (type == ActionType.SWIPE) {
                    addField(context.getString(R.string.field_swipe_ms), "ms", Tags.SWIPE, start.swipeMs.toString())
                } else {
                    addField(context.getString(R.string.field_press_ms), "ms", Tags.PRESS, start.pressMs.toString())
                }
            }
            ActionType.MULTI_CLICK -> {
                addField(context.getString(R.string.field_x), "px", Tags.X, start.x.toInt().toString(), pickable = true)
                addField(context.getString(R.string.field_y), "px", Tags.Y, start.y.toInt().toString(), pickable = true)
                addField(context.getString(R.string.field_fingers), "2-5", Tags.FINGERS, start.fingerCount.toString())
                addField(context.getString(R.string.field_press_ms), "ms", Tags.PRESS, start.pressMs.toString())
            }
            ActionType.DELAY, ActionType.BACK, ActionType.HOME -> Unit
        }
        addField(context.getString(R.string.field_delay_ms), "ms", Tags.DELAY, start.delayMs.toString())
    }

    private fun fValue(tag: String, def: Float): Float =
        fieldContainer.findViewWithTag<EditText>(tag)?.text?.toString()?.toFloatOrNull() ?: def

    private fun lValue(tag: String, def: Long): Long =
        fieldContainer.findViewWithTag<EditText>(tag)?.text?.toString()?.toLongOrNull() ?: def

    /** 收集当前输入生成 TapPoint。 */
    fun readPoint(index: Int): TapPoint = when (currentType) {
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

    companion object {
        /** 构建表单。initial=null 时以屏幕中心、CLICK、默认延时起步。 */
        fun build(context: Context, initial: TapPoint?, defaultDelayMs: Long): EventForm {
            val start = initial ?: defaultPoint(context, defaultDelayMs)
            return EventForm(context, start)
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
}
