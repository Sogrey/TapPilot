package top.sogrey.tappilot.service

/**
 * 运行状态机（纯 Kotlin，可 JVM 单测）。
 * 合法迁移：
 *   IDLE -> RUNNING
 *   RUNNING -> PAUSED | STOPPED
 *   PAUSED -> RUNNING | STOPPED
 *   STOPPED -> IDLE（复位）
 */
enum class RunState { IDLE, RUNNING, PAUSED, STOPPED }

class RunStateMachine(initial: RunState = RunState.IDLE) {

    @Volatile
    var state: RunState = initial
        private set

    val isRunning: Boolean get() = state == RunState.RUNNING

    fun start(): Boolean = transition(RunState.IDLE, RunState.RUNNING)

    fun pause(): Boolean = transition(RunState.RUNNING, RunState.PAUSED)

    fun resume(): Boolean = transition(RunState.PAUSED, RunState.RUNNING)

    fun stop(): Boolean = when (state) {
        RunState.RUNNING, RunState.PAUSED -> transitionTo(RunState.STOPPED)
        RunState.STOPPED -> true
        RunState.IDLE -> false
    }

    fun reset(): Boolean = transition(RunState.STOPPED, RunState.IDLE)

    private fun transition(from: RunState, to: RunState): Boolean {
        synchronized(this) {
            if (state != from) return false
            state = to
            return true
        }
    }

    private fun transitionTo(to: RunState): Boolean {
        synchronized(this) {
            if (state == RunState.IDLE) return false
            state = to
            return true
        }
    }
}
