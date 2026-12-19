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
    /** 命中防护统一入口：命中返回 true（调用方应跳过本次手势并直接回调完成）。 */
    private fun blocked(x: Float, y: Float): Boolean = selfHitGuard?.invoke(x, y) == true

    fun tap(
        x: Float,
        y: Float,
        pressDuration: Long = DEFAULT_PRESS_MS,
        jitterRadiusPx: Int = 0,
        random: Random = Random.Default,
        callback: ((completed: Boolean) -> Unit)? = null,
    ) {
        awaitUserRelease()
        val rx = x + jitter(jitterRadiusPx, random)
        val ry = y + jitter(jitterRadiusPx, random)
        if (blocked(rx, ry)) {
            callback?.invoke(false)
            return
        }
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
        awaitUserRelease()
        val rx1 = x1 + jitter(jitterRadiusPx, random)
        val ry1 = y1 + jitter(jitterRadiusPx, random)
        val rx2 = x2 + jitter(jitterRadiusPx, random)
        val ry2 = y2 + jitter(jitterRadiusPx, random)
        if (blocked(rx1, ry1) || blocked(rx2, ry2)) {
            callback?.invoke(false)
            return
        }
        val path = Path().apply {
            moveTo(rx1, ry1)
            lineTo(rx2, ry2)
        }
        dispatchStroke(path, durationMs, callback)
    }

    /** 双击：单个 gesture 内两个 stroke（第二个按 startTime 偏移），避免回调线程 sleep。 */
    fun doubleTap(
        x: Float, y: Float,
        pressDuration: Long = DEFAULT_PRESS_MS,
        gapMs: Long = DOUBLE_CLICK_GAP_MS,
        jitterRadiusPx: Int = 0,
        random: Random = Random.Default,
        callback: ((completed: Boolean) -> Unit)? = null,
    ) {
        awaitUserRelease()
        val rx = x + jitter(jitterRadiusPx, random)
        val ry = y + jitter(jitterRadiusPx, random)
        if (blocked(rx, ry)) {
            callback?.invoke(false)
            return
        }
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

    /** 多指点击：同一坐标多条 stroke 同时按下（每指一段微小位移，符合系统对多指手势的要求）。 */
    fun multiTap(
        x: Float,
        y: Float,
        fingers: Int = 2,
        pressDuration: Long = DEFAULT_PRESS_MS,
        jitterRadiusPx: Int = 0,
        random: Random = Random.Default,
        callback: ((completed: Boolean) -> Unit)? = null,
    ) {
        val n = fingers.coerceIn(2, 5) // 系统手势上限 5 指
        awaitUserRelease()
        val rx0 = x + jitter(jitterRadiusPx, random)
        val ry0 = y + jitter(jitterRadiusPx, random)
        if (blocked(rx0, ry0)) {
            callback?.invoke(false)
            return
        }
        val strokes = (0 until n).map { i ->
            val rx = x + jitter(jitterRadiusPx, random)
            val ry = y + jitter(jitterRadiusPx, random)
            // 各指带 1px 微移，避免零距离多点被系统去重
            val path = Path().apply {
                moveTo(rx, ry)
                lineTo(rx + 0.5f * (i + 1), ry + 0.5f * (i + 1))
            }
            GestureDescriptionFactory.stroke(path, i * 10L, pressDuration.coerceAtLeast(1L))
        }
        dispatchStrokes(strokes, callback)
    }

    /** 系统返回键。 */
    fun back(callback: ((Boolean) -> Unit)? = null) {
        val ok = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        callback?.invoke(ok)
    }

    /** 回到桌面（HOME）。 */
    fun home(callback: ((Boolean) -> Unit)? = null) {
        val ok = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        callback?.invoke(ok)
    }

    private fun dispatchStrokes(
        strokes: List<android.accessibilityservice.GestureDescription.StrokeDescription>,
        callback: ((Boolean) -> Unit)?,
    ) {
        val gesture = GestureDescriptionFactory.build(strokes)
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

        /**
         * 自伤防护（v0.3.1）：运行中由 FloatHubController 设置——脚本手势命中控制条区域时跳过下发，
         * 防止循环脚本点开自己的面板/按钮造成「点停止无效/失控」。null = 不拦截。
         */
        @Volatile
        var selfHitGuard: ((x: Float, y: Float) -> Boolean)? = null

        /**
         * 用户触摸让路（v0.3.1）：脚本注入的 dispatchGesture 与用户按住控制条的真实触摸流会互相冲突，
         * 系统会把其一 CANCEL（实测：运行中长按展开必失败、点停止间歇失效）。
         * 控制条 ACTION_DOWN 置 true，抬起置 false；脚本每次下发手势前先等用户松手。
         */
        @Volatile
        var userTouching = false

        /** 等待用户松手，最长 maxWaitMs（防泄漏死等），返回是否已无用户触摸。 */
        fun awaitUserRelease(maxWaitMs: Long = 15_000): Boolean {
            val deadline = android.os.SystemClock.elapsedRealtime() + maxWaitMs
            while (userTouching && android.os.SystemClock.elapsedRealtime() < deadline) {
                try {
                    Thread.sleep(20)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            return !userTouching
        }

        /** 区域内随机点：[minX,maxX]×[minY,maxY] 均匀分布。 */
        fun randomInRect(
            x1: Float, y1: Float, x2: Float, y2: Float,
            random: Random = Random.Default,
        ): Pair<Float, Float> {
            val minX = minOf(x1, x2)
            val maxX = maxOf(x1, x2)
            val minY = minOf(y1, y2)
            val maxY = maxOf(y1, y2)
            val px = minX + (maxX - minX) * random.nextFloat()
            val py = minY + (maxY - minY) * random.nextFloat()
            return px to py
        }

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
