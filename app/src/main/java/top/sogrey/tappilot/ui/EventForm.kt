package top.sogrey.tappilot.ui

import android.content.Context
import android.text.InputType
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.RadioButton
import android.widget.ScrollView
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.TapPoint

/**
 * 事件参数表单（应用内对话框与悬浮流程面板共用）。
 *
 * v0.3.2 用户规格：坐标不在此表单输入——由点位图标拖拽决定（MarkerLayer）。
 * showTypeSelector=false（编辑既有事件）：类型已定，只配行为参数。
 */
class EventForm private constructor(
    private val context: Context,
    private val start: TapPoint,
    private val showTypeSelector: Boolean = true,
) {

    /** 装进宿主容器的根视图（ScrollView）。 */
    val view: View

    private val currentType = start.type
    private val fieldContainer: LinearLayout

    init {
        val pad = (context.resources.displayMetrics.density * 20).toInt()
        val density = context.resources.displayMetrics.density
        fun sectionTitle(text: String) = android.widget.TextView(context).apply {
            this.text = text
            textSize = 12f
            // 主题适配（深色模式可读）
            setTextColor(context.getColor(R.color.text_secondary))
            setPadding(0, (density * 10).toInt(), 0, (density * 4).toInt())
        }

        fieldContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        rebuildFields(currentType)

        val formContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            if (showTypeSelector) {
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
                typeGroup.setOnCheckedChangeListener { _, checkedId ->
                    rebuildFields(ViewIds.toType(checkedId))
                }
                addView(sectionTitle(context.getString(R.string.field_type_label)))
                addView(typeGroup)
            } else {
                // 编辑既有事件：类型已定，顶部明确告诉用户当前是什么事件（用户规格）
                addView(android.widget.TextView(context).apply {
                    text = context.getString(R.string.form_type_prefix) + start.type.label
                    textSize = 15f
                    setTextColor(context.getColor(R.color.hub_icon))
                    setPadding(0, 0, 0, (density * 6).toInt())
                })
            }
            addView(sectionTitle(context.getString(R.string.field_param_label)))
            addView(fieldContainer)
        }

        view = ScrollView(context).apply {
            addView(formContent)
        }
    }

    private fun rebuildFields(type: ActionType) {
        fieldContainer.removeAllViews()
        fun addField(labelText: String, unitText: String, tag: String, value: String, numeric: Boolean = true) {
            // Material Outlined 风格（与悬浮设置面板统一）：XML item_form_outlined_field
            val density = context.resources.displayMetrics.density
            val layout = android.view.LayoutInflater.from(context)
                .inflate(R.layout.item_form_outlined_field, fieldContainer, false) as com.google.android.material.textfield.TextInputLayout
            layout.hint = if (unitText.isEmpty()) labelText else "$labelText $unitText"
            val edit = (layout.findViewById<EditText>(R.id.edit_field))!!.apply {
                setText(value)
                this.tag = tag
                if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
                setSingleLine()
            }
            fieldContainer.addView(layout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (density * 4).toInt(); bottomMargin = (density * 4).toInt()
            })
        }

        when (type) {
            ActionType.CLICK, ActionType.DOUBLE_CLICK, ActionType.LONG_PRESS -> {
                addField(context.getString(R.string.field_press_ms), "ms", Tags.PRESS, start.pressMs.toString())
            }
            ActionType.SWIPE -> {
                addField(context.getString(R.string.field_swipe_ms), "ms", Tags.SWIPE, start.swipeMs.toString())
            }
            ActionType.MULTI_CLICK -> {
                addField(context.getString(R.string.field_fingers), "2-5", Tags.FINGERS, start.fingerCount.toString())
                addField(context.getString(R.string.field_press_ms), "ms", Tags.PRESS, start.pressMs.toString())
            }
            ActionType.AREA_CLICK -> {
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

    /** 收集当前输入生成 TapPoint（坐标沿用拖拽后的现值，不在此修改）。 */
    fun readPoint(index: Int): TapPoint = when (currentType) {
        ActionType.CLICK, ActionType.DOUBLE_CLICK, ActionType.LONG_PRESS -> TapPoint(
            order = index.coerceAtLeast(0),
            x = start.x,
            y = start.y,
            type = currentType,
            pressMs = lValue(Tags.PRESS, start.pressMs),
            delayMs = lValue(Tags.DELAY, start.delayMs),
        )
        ActionType.SWIPE -> TapPoint(
            order = index.coerceAtLeast(0),
            x = start.x,
            y = start.y,
            x2 = start.x2,
            y2 = start.y2,
            type = currentType,
            swipeMs = lValue(Tags.SWIPE, start.swipeMs),
            delayMs = lValue(Tags.DELAY, start.delayMs),
        )
        ActionType.AREA_CLICK -> TapPoint(
            order = index.coerceAtLeast(0),
            x = start.x,
            y = start.y,
            x2 = start.x2,
            y2 = start.y2,
            type = currentType,
            pressMs = lValue(Tags.PRESS, start.pressMs),
            delayMs = lValue(Tags.DELAY, start.delayMs),
        )
        ActionType.MULTI_CLICK -> TapPoint(
            order = index.coerceAtLeast(0),
            x = start.x,
            y = start.y,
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
        /** 构建表单。showTypeSelector=false（编辑既有事件）：类型已定，只配行为参数。 */
        fun build(
            context: Context,
            initial: TapPoint?,
            defaultDelayMs: Long,
            showTypeSelector: Boolean = false,
        ): EventForm {
            val start = initial ?: defaultPoint(context, defaultDelayMs)
            return EventForm(context, start, showTypeSelector)
        }

        /** 新增事件初始点：屏幕中心 + 指定类型 + 默认参数（v0.3.2，坐标由拖拽调整）。 */
        fun defaultForNew(context: Context, type: ActionType, defaultDelayMs: Long): TapPoint =
            defaultPoint(context, defaultDelayMs).copy(type = type)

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
            const val PRESS = "press"
            const val SWIPE = "swipe"
            const val FINGERS = "fingers"
            const val DELAY = "delay"
        }
    }
}
