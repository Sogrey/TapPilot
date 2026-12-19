package top.sogrey.tappilot.data.model

/** 循环模式：单点循环 / 序列循环 / 无限循环。 */
enum class LoopMode(val label: String) {
    SINGLE("单点循环"),
    SEQUENCE("序列循环"),
    INFINITE("无限循环"),
}

/** 一个点击点位（px 坐标，按启动时的实际分辨率记录）。 */
data class TapPoint(
    val order: Int,
    val x: Float,
    val y: Float,
    val delayMs: Long, // 前一点到此点的延时
)

/** 脚本聚合根。D2 接 Room 后映射为 ScriptEntity + PointEntity。 */
data class TapScript(
    val name: String,
    val loopMode: LoopMode = LoopMode.SINGLE,
    val loopCount: Int = 1,
    val globalIntervalMs: Long = 800,
    val pressDurationMs: Long = 50,
    val jitterRadiusPx: Int = 0,
    val jitterIntervalMs: Long = 0,
    val points: List<TapPoint> = emptyList(),
)
