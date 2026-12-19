package top.sogrey.tappilot.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class JitterTest {

    @Test
    fun `zero range returns no offset`() {
        repeat(1000) {
            assertEquals(0f, GesturePlayer.jitter(0, Random(it)))
            assertEquals(0f, GesturePlayer.jitter(-3, Random(it)))
        }
    }

    @Test
    fun `jitter stays within range for many samples`() {
        val range = 40
        repeat(10_000) { seed ->
            val v = GesturePlayer.jitter(range, Random(seed))
            assertTrue("$v out of range", v >= -range && v <= range)
        }
    }

    @Test
    fun `fixed seed produces deterministic offset`() {
        val a = GesturePlayer.jitter(10, Random(42))
        val b = GesturePlayer.jitter(10, Random(42))
        assertEquals(a, b)
    }

    @Test
    fun `jitter radius safety checks screen bounds`() {
        // 点位贴边时，超出屏幕的抖动半径不安全
        assertFalse(GesturePlayer.isJitterRadiusSafe(20, x = 10f, y = 100f, screenW = 1080, screenH = 2400))
        assertFalse(GesturePlayer.isJitterRadiusSafe(20, x = 500f, y = 2390f, screenW = 1080, screenH = 2400))
        assertTrue(GesturePlayer.isJitterRadiusSafe(20, x = 500f, y = 1200f, screenW = 1080, screenH = 2400))
        assertTrue(GesturePlayer.isJitterRadiusSafe(0, x = 0f, y = 0f, screenW = 1080, screenH = 2400))
    }
}
