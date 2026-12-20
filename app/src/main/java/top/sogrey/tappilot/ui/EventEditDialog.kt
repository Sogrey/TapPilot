package top.sogrey.tappilot.ui

import android.content.Context
import androidx.appcompat.app.AlertDialog
import top.sogrey.tappilot.R
import top.sogrey.tappilot.data.model.TapPoint

/**
 * 事件配置对话框（应用内编辑页用）。
 * 表单构造与收集统一走 [EventForm]（悬浮流程面板共用同一套）。
 */
object EventEditDialog {

    fun show(
        context: Context,
        index: Int,
        initial: TapPoint?,
        defaultDelayMs: Long,
        onConfirm: (point: TapPoint, index: Int) -> Unit,
    ) {
        // 新建事件才显示类型选择；编辑既有事件类型已定（顶部以「类型：X」提示）
        val form = EventForm.build(context, initial, defaultDelayMs, showTypeSelector = initial == null)
        AlertDialog.Builder(context)
            .setTitle(
                if (initial == null) context.getString(R.string.dlg_event_title_new)
                else context.getString(R.string.dlg_event_title_edit, index + 1)
            )
            .setView(form.view)
            .setPositiveButton(R.string.confirm) { _, _ ->
                onConfirm(form.readPoint(index), index)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
