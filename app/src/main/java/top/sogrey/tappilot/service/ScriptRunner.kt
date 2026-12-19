package top.sogrey.tappilot.service

import top.sogrey.tappilot.data.model.ActionType
import top.sogrey.tappilot.data.model.LoopMode
import top.sogrey.tappilot.data.model.TapPoint
import top.sogrey.tappilot.data.model.TapScript
import kotlin.random.Random

/**
 * 脚本调度器：单线程顺序执行（设计决策：顺序而非并行，接近真人操作语义）。
 * 暂停 = 线程等待在 pauseLatch 上；停止 = 置位标志 + 中断 sleep。
 * 每次手势等待回调完成后再进入下一点，避免手势堆积。
 */
class ScriptRunner(
    private val player: GesturePlayer,
    private val machine: RunStateMachine = RunStateMachine(),
    private val random: Random = Random.Default,
    private val onComplete: () -> Unit = {},
) {

    @Volatile
    private var stopRequested = false

    @Volatile
    private var paused = false

    private var worker: Thread? = null

    /** 状态变更监听（悬浮球颜色联动等 UI 用）。 */
    private val stateListeners = mutableListOf<(RunState) -> Unit>()

    fun addStateListener(listener: (RunState) -> Unit) {
        synchronized(stateListeners) { stateListeners.add(listener) }
        listener(machine.state)
    }

    fun removeStateListener(listener: (RunState) -> Unit) {
        synchronized(stateListeners) { stateListeners.remove(listener) }
    }

    private fun notifyState() {
        val snapshot = synchronized(stateListeners) { stateListeners.toList() }
        android.util.Log.d("TapPilotRunner", "notifyState: state=${machine.state} listeners=${snapshot.size}")
        snapshot.forEach { it(machine.state) }
    }

    fun state(): RunState = machine.state
    val isRunning: Boolean get() = machine.isRunning

    @Synchronized
    fun start(script: TapScript, onEachTap: ((Int, Float, Float) -> Unit)? = null): Boolean {
        if (!machine.start()) return false
        notifyState()
        stopRequested = false
        paused = false
        worker = Thread {
            runCatching { run(script, onEachTap) }
                .onFailure {
                    android.util.Log.e("TapPilotRunner", "script run failed", it)
                    if (!stopRequested) machine.stop()
                }
            if (machine.stop() || machine.state == RunState.STOPPED) machine.reset()
            notifyState()
            onComplete()
        }.apply {
            name = "TapPilot-ScriptRunner"
            start()
        }
        return true
    }

    fun pause(): Boolean {
        if (!machine.pause()) return false
        notifyState()
        paused = true
        return true
    }

    fun resume(): Boolean {
        if (!machine.resume()) return false
        notifyState()
        paused = false
        return true
    }

    @Synchronized
    fun stop(): Boolean {
        val stopped = machine.stop()
        notifyState()
        stopRequested = true
        paused = false
        return stopped
    }

    private fun run(script: TapScript, onEachTap: ((Int, Float, Float) -> Unit)?) {
        val loops = when (script.loopMode) {
            LoopMode.INFINITE -> Int.MAX_VALUE
            else -> script.loopCount.coerceAtLeast(1)
        }
        outer@ for (loop in 0 until loops) {
            for ((index, point) in script.points.withIndex()) {
                awaitIfPaused()
                if (stopRequested) break@outer

                if (point.type == ActionType.DELAY) {
                    // DELAY 事件本身就是延时，不下发手势
                    sleepInterruptibly(point.delayMs.coerceAtLeast(0))
                    onEachTap?.invoke(index, point.x, point.y)
                    continue
                }

                // 事件前延时沿用 delayMs 语义（前一点到此点的间隔；首事件不延时）
                val preDelay = if (index == 0 && loop == 0) 0L else point.delayMs
                val delay = (preDelay + jitterInterval(script)).coerceAtLeast(0)
                sleepInterruptibly(delay)
                awaitIfPaused()
                if (stopRequested) break@outer

                var gestureDone = false
                executePoint(script, point) { completed -> gestureDone = completed }
                // 等待手势回调，防堆积；超时按按压/滑动时长兜底
                waitUntil(
                    { gestureDone || stopRequested },
                    timeoutMs = point.pressMs + point.swipeMs + 1000,
                )
                onEachTap?.invoke(index, point.x, point.y)
            }
        }
    }

    /** 按事件类型分发手势。 */
    private fun executePoint(script: TapScript, point: TapPoint, onDone: (Boolean) -> Unit) {
        when (point.type) {
            ActionType.CLICK -> player.tap(
                x = point.x, y = point.y,
                pressDuration = point.pressMs,
                jitterRadiusPx = script.jitterRadiusPx, random = random,
                callback = onDone,
            )
            ActionType.DOUBLE_CLICK -> player.doubleTap(
                x = point.x, y = point.y,
                pressDuration = point.pressMs,
                jitterRadiusPx = script.jitterRadiusPx, random = random,
                callback = onDone,
            )
            ActionType.LONG_PRESS -> player.tap(
                x = point.x, y = point.y,
                pressDuration = point.pressMs.coerceAtLeast(GesturePlayer.LONG_PRESS_MS),
                jitterRadiusPx = script.jitterRadiusPx, random = random,
                callback = onDone,
            )
            ActionType.SWIPE -> player.swipe(
                x1 = point.x, y1 = point.y, x2 = point.x2, y2 = point.y2,
                durationMs = point.swipeMs,
                jitterRadiusPx = script.jitterRadiusPx, random = random,
                callback = onDone,
            )
            ActionType.MULTI_CLICK -> player.multiTap(
                x = point.x, y = point.y,
                fingers = point.fingerCount,
                pressDuration = point.pressMs,
                jitterRadiusPx = script.jitterRadiusPx, random = random,
                callback = onDone,
            )
            ActionType.AREA_CLICK -> {
                // 区域点击：矩形内每次随机取点再点击
                val (rx, ry) = GesturePlayer.randomInRect(point.x, point.y, point.x2, point.y2, random)
                player.tap(
                    x = rx, y = ry,
                    pressDuration = point.pressMs,
                    callback = onDone,
                )
            }
            ActionType.BACK -> player.back(onDone)
            ActionType.HOME -> player.home(onDone)
            ActionType.DELAY -> onDone(true) // 已提前处理，理论不达
        }
    }

    private fun jitterInterval(script: TapScript): Long {
        val range = script.jitterIntervalMs
        if (range <= 0) return 0
        return ((random.nextDouble() - 0.5) * 2 * range).toLong()
    }

    private fun awaitIfPaused() {
        // Kotlin 不能直接调用 Object.wait，改用短周期轮询（50ms 粒度足够）
        while (paused && !stopRequested) {
            Thread.sleep(50)
        }
    }

    private fun sleepInterruptibly(ms: Long) {
        var remaining = ms
        while (remaining > 0 && !stopRequested) {
            val step = minOf(remaining, 100)
            Thread.sleep(step)
            remaining -= step
        }
    }

    private fun waitUntil(condition: () -> Boolean, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
    }
}
