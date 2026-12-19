package top.sogrey.tappilot.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunStateMachineTest {

    @Test
    fun `full lifecycle IDLE to RUNNING to PAUSED to RUNNING to STOPPED to IDLE`() {
        val m = RunStateMachine()
        assertTrue(m.start())
        assertTrue(m.isRunning)
        assertTrue(m.pause())
        assertEquals(RunState.PAUSED, m.state)
        assertTrue(m.resume())
        assertTrue(m.isRunning)
        assertTrue(m.stop())
        assertTrue(m.reset())
        assertEquals(RunState.IDLE, m.state)
    }

    @Test
    fun `illegal transitions are rejected`() {
        val m = RunStateMachine()
        assertFalse(m.pause())   // IDLE 不能暂停
        assertFalse(m.resume())  // IDLE 不能继续
        assertFalse(m.stop())    // IDLE 不能停止
        assertFalse(m.reset())   // IDLE 不能复位
        assertEquals(RunState.IDLE, m.state)
    }

    @Test
    fun `stop from PAUSED goes to STOPPED and cannot pause again`() {
        val m = RunStateMachine()
        m.start()
        m.pause()
        assertTrue(m.stop())
        assertFalse(m.pause())
        assertFalse(m.resume())
        assertTrue(m.reset())
    }

    @Test
    fun `double start is idempotent rejection`() {
        val m = RunStateMachine()
        assertTrue(m.start())
        assertFalse(m.start())
    }
}
