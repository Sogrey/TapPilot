package top.sogrey.tappilot.data.model

/** 循环模式：单点循环 / 序列循环 / 无限循环。 */
enum class LoopMode(val label: String) {
    SINGLE("单点循环"),
    SEQUENCE("序列循环"),
    INFINITE("无限循环"),
}

/** 一个事件点位（px 坐标，按启动时的实际分辨率记录）。 */
data class TapPoint(
    val order: Int,
    val x: Float,
    val y: Float,
    /** SWIPE 终点 / AREA_CLICK 矩形对角。 */
    val x2: Float = 0f,
    val y2: Float = 0f,
    /** 事件类型，默认 CLICK（兼容旧数据）。 */
    val type: ActionType = ActionType.CLICK,
    /** 按压时长（CLICK 默认 50ms，LONG_PRESS 建议 500+）。 */
    val pressMs: Long = 50L,
    /** 滑动时长（SWIPE 专属）。 */
    val swipeMs: Long = 300L,
    /** 多指点击的手指数量（MULTI_CLICK，默认 2）。 */
    val fingerCount: Int = 2,
    /** 本事件执行完到下一事件的延时。 */
    val delayMs: Long,
)

/** 脚本聚合根。id=0 表示尚未落库。 */
data class TapScript(
    val id: Long = 0,
    val name: String,
    val loopMode: LoopMode = LoopMode.SINGLE,
    val loopCount: Int = 1,
    val globalIntervalMs: Long = 800,
    val pressDurationMs: Long = 50,
    val jitterRadiusPx: Int = 0,
    val jitterIntervalMs: Long = 0,
    val points: List<TapPoint> = emptyList(),
)

/** TapPoint 的参数摘要（列表/悬浮显示用）。 */
fun TapPoint.summary(): String = when (type) {
    ActionType.CLICK -> "点击(${x.toInt()},${y.toInt()})"
    ActionType.DOUBLE_CLICK -> "双击(${x.toInt()},${y.toInt()})"
    ActionType.LONG_PRESS -> "长按(${x.toInt()},${y.toInt()}) ${pressMs}ms"
    ActionType.SWIPE -> "滑动(${x.toInt()},${y.toInt()})→(${x2.toInt()},${y2.toInt()}) ${swipeMs}ms"
    ActionType.MULTI_CLICK -> "${fingerCount}指点击(${x.toInt()},${y.toInt()})"
    ActionType.AREA_CLICK -> "区域(${x.toInt()},${y.toInt()})-(${x2.toInt()},${y2.toInt()})"
    ActionType.DELAY -> "空白间隔 ${delayMs}ms"
    ActionType.BACK -> "返回键"
    ActionType.HOME -> "桌面键"
}
