package top.sogrey.tappilot.data.model

/**
 * 事件类型（V1 支持 5 种，参考同类项目动作库裁剪）。
 * 枚举 name 存 DB；label 显示用。
 */
enum class ActionType(val label: String) {
    CLICK("点击"),          // 单击：坐标 + 点击时长
    DOUBLE_CLICK("双击"),   // 快速连点两次
    LONG_PRESS("长按"),     // 长按：坐标 + 按压时长（复用 pressDurationMs 可加长）
    SWIPE("滑动"),          // 滑动：起点(x,y) → 终点(x2,y2) + 时长
    DELAY("延时"),          // 纯延时（无手势）
}
