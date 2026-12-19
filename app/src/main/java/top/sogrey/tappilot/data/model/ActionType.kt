package top.sogrey.tappilot.data.model

/**
 * 事件类型（D4 扩展至 9 种，对齐同类项目动作库 + 用户规格）。
 * 枚举 name 存 DB；v1/v2 库中的旧值 CLICK/DOUBLE_CLICK/LONG_PRESS/SWIPE/DELAY 语义不变，
 * 新增成员零迁移（type 为 TEXT 列，未知值读取时回退 CLICK）。
 */
enum class ActionType(val label: String) {
    CLICK("点击"),            // 单击：坐标 + 点击时长
    DOUBLE_CLICK("双击"),     // 快速连点两次
    LONG_PRESS("长按"),       // 长按：坐标 + 按压时长
    SWIPE("滑动"),            // 起点(x,y) → 终点(x2,y2) + 时长
    MULTI_CLICK("多指点击"),  // 多根手指同点位一起按下（x/y + 指数 fingerCount）
    AREA_CLICK("区域点击"),   // (x,y)-(x2,y2) 矩形内随机取点点击
    DELAY("空白间隔"),        // 不操作，纯延迟间隔
    BACK("返回键"),           // 系统返回
    HOME("桌面键"),           // 回到桌面
}
