package top.sogrey.tappilot.service

import top.sogrey.tappilot.data.model.LoopMode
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

                val delay = (point.delayMs + jitterInterval(script)).coerceAtLeast(0)
                sleepInterruptibly(delay)
                awaitIfPaused()
                if (stopRequested) break@outer

                var gestureDone = false
                player.tap(
                    x = point.x,
                    y = point.y,
                    pressDuration = script.pressDurationMs,
                    jitterRadiusPx = script.jitterRadiusPx,
                    random = random,
                ) { gestureDone = true }
                // 等待手势回调，防堆积；超时兜底 500ms
                waitUntil({ gestureDone || stopRequested }, timeoutMs = 500)
                onEachTap?.invoke(index, point.x, point.y)
            }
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
