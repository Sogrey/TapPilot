package top.sogrey.tappilot.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Path
import kotlin.math.abs
import kotlin.random.Random

/**
 * 手势执行引擎：把一次点击封装为 dispatchGesture 的短按 stroke。
 * 抖动逻辑抽出为纯函数，便于 JVM 单测（见 JitterTest）。
 */
class GesturePlayer(private val service: AccessibilityService) {

    fun tap(
        x: Float,
        y: Float,
        pressDuration: Long = DEFAULT_PRESS_MS,
        jitterRadiusPx: Int = 0,
        random: Random = Random.Default,
        callback: ((completed: Boolean) -> Unit)? = null,
    ) {
        val rx = x + jitter(jitterRadiusPx, random)
        val ry = y + jitter(jitterRadiusPx, random)
        dispatchTap(rx, ry, pressDuration, callback)
    }

    /** 滑动：起点→终点的连续手势。 */
    fun swipe(
        x1: Float, y1: Float, x2: Float, y2: Float,
        durationMs: Long = DEFAULT_SWIPE_MS,
        jitterRadiusPx: Int = 0,
        random: Random = Random.Default,
        callback: ((completed: Boolean) -> Unit)? = null,
    ) {
        val rx1 = x1 + jitter(jitterRadiusPx, random)
        val ry1 = y1 + jitter(jitterRadiusPx, random)
        val rx2 = x2 + jitter(jitterRadiusPx, random)
        val ry2 = y2 + jitter(jitterRadiusPx, random)
        val path = Path().apply {
            moveTo(rx1, ry1)
            lineTo(rx2, ry2)
        }
        dispatchStroke(path, durationMs, callback)
    }

    /** 双击：单个 gesture 内两个 stroke（第二个按 startTime 偏移），避免回调线程 sleep。 */
    fun doubleTap(
        x: Float,
        y: Float,
        pressDuration: Long = DEFAULT_PRESS_MS,
        gapMs: Long = DOUBLE_CLICK_GAP_MS,
        jitterRadiusPx: Int = 0,
        random: Random = Random.Default,
        callback: ((completed: Boolean) -> Unit)? = null,
    ) {
        val rx = x + jitter(jitterRadiusPx, random)
        val ry = y + jitter(jitterRadiusPx, random)
        val p1 = Path().apply { moveTo(rx, ry) }
        val p2 = Path().apply { moveTo(rx, ry) }
        val stroke1 = GestureDescriptionFactory.stroke(p1, 0L, pressDuration.coerceAtLeast(1L))
        val stroke2 = GestureDescriptionFactory.stroke(
            p2, pressDuration + gapMs, pressDuration.coerceAtLeast(1L),
        )
        val gesture = GestureDescriptionFactory.build(listOf(stroke1, stroke2))
        service.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    callback?.invoke(true)
                }

                override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    callback?.invoke(false)
                }
            },
            null,
        )
    }

    private fun dispatchTap(x: Float, y: Float, pressDuration: Long, callback: ((Boolean) -> Unit)?) {
        val path = Path().apply { moveTo(x, y) }
        dispatchStroke(path, pressDuration, callback)
    }

    private fun dispatchStroke(path: Path, duration: Long, callback: ((Boolean) -> Unit)?) {
        val stroke = GestureDescriptionFactory.stroke(path, 0L, duration.coerceAtLeast(1L))
        val gesture = GestureDescriptionFactory.build(listOf(stroke))
        service.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    callback?.invoke(true)
                }

                override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    callback?.invoke(false)
                }
            },
            null,
        )
    }

    companion object {
        const val DEFAULT_PRESS_MS = 50L
        const val DEFAULT_SWIPE_MS = 300L
        const val LONG_PRESS_MS = 500L
        const val DOUBLE_CLICK_GAP_MS = 80L // 双击两触间隔

        /** 均匀抖动：[-range, +range]，range <= 0 时不偏移。 */
        fun jitter(range: Int, random: Random = Random.Default): Float =
            if (range <= 0) 0f else ((random.nextDouble() - 0.5) * 2 * range).toFloat()

        /** 抖动半径合法性：非负且不超过屏幕安全边界（超界点击会被系统丢弃）。 */
        fun isJitterRadiusSafe(radius: Int, x: Float, y: Float, screenW: Int, screenH: Int): Boolean =
            radius >= 0 && x - radius >= 0f && y - radius >= 0f &&
                x + radius <= screenW.toFloat() && y + radius <= screenH.toFloat()

        private object GestureDescriptionFactory {
            // minSdk=26（API 24+），StrokeDescription 无条件可用
            fun stroke(path: Path, startTime: Long, duration: Long) =
                android.accessibilityservice.GestureDescription.StrokeDescription(path, startTime, duration)

            fun build(strokes: List<android.accessibilityservice.GestureDescription.StrokeDescription>) =
                android.accessibilityservice.GestureDescription.Builder()
                    .apply { strokes.forEach { addStroke(it) } }
                    .build()
        }

        fun maxOffset(range: Int): Int = abs(range)
    }
}
