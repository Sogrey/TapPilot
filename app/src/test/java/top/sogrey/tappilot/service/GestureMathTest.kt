package top.sogrey.tappilot.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 区域随机点与多指参数的纯函数测试。 */
class GestureMathTest {

    @Test
    fun `randomInRect stays inside rect`() {
        repeat(10_000) { seed ->
            val (x, y) = GesturePlayer.randomInRect(100f, 200f, 500f, 800f, Random(seed))
            assertTrue("x=$x out", x in 100f..500f)
            assertTrue("y=$y out", y in 200f..800f)
        }
    }

    @Test
    fun `randomInRect handles reversed corners`() {
        // 用户可能从右下往左上框选
        repeat(1000) { seed ->
            val (x, y) = GesturePlayer.randomInRect(500f, 800f, 100f, 200f, Random(seed))
            assertTrue(x in 100f..500f)
            assertTrue(y in 200f..800f)
        }
    }

    @Test
    fun `randomInRect degenerate rect returns corner`() {
        val (x, y) = GesturePlayer.randomInRect(100f, 100f, 100f, 100f, Random(1))
        assertEquals(100f, x)
        assertEquals(100f, y)
    }
}
