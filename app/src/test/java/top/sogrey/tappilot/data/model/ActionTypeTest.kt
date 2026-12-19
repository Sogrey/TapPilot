package top.sogrey.tappilot.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionTypeTest {

    @Test
    fun `all nine v1 types present and distinct labels`() {
        val types = ActionType.entries.map { it.label }
        assertEquals(
            listOf("点击", "双击", "长按", "滑动", "多指点击", "区域点击", "空白间隔", "返回键", "桌面键"),
            types,
        )
    }

    @Test
    fun `enum names are stable for db storage`() {
        // DB 以 name 存储，改名即是数据迁移事故——锁死
        assertEquals(
            listOf(
                "CLICK", "DOUBLE_CLICK", "LONG_PRESS", "SWIPE", "MULTI_CLICK",
                "AREA_CLICK", "DELAY", "BACK", "HOME",
            ),
            ActionType.entries.map { it.name },
        )
    }

    @Test
    fun `TapPoint summary formats per type`() {
        val click = TapPoint(order = 0, x = 540f, y = 960f, delayMs = 100)
        assertEquals("点击(540,960)", click.summary())

        val swipe = TapPoint(
            order = 1, x = 540f, y = 1600f, x2 = 540f, y2 = 800f,
            type = ActionType.SWIPE, swipeMs = 300, delayMs = 0,
        )
        assertEquals("滑动(540,1600)→(540,800) 300ms", swipe.summary())

        val delay = TapPoint(order = 2, x = 0f, y = 0f, type = ActionType.DELAY, delayMs = 1500)
        assertEquals("空白间隔 1500ms", delay.summary())

        val multi = TapPoint(order = 4, x = 100f, y = 200f, type = ActionType.MULTI_CLICK, fingerCount = 3, delayMs = 0)
        assertEquals("3指点击(100,200)", multi.summary())

        val area = TapPoint(
            order = 5, x = 10f, y = 20f, x2 = 110f, y2 = 220f,
            type = ActionType.AREA_CLICK, delayMs = 0,
        )
        assertEquals("区域(10,20)-(110,220)", area.summary())

        val back = TapPoint(order = 6, x = 0f, y = 0f, type = ActionType.BACK, delayMs = 0)
        assertEquals("返回键", back.summary())
        val home = TapPoint(order = 7, x = 0f, y = 0f, type = ActionType.HOME, delayMs = 0)
        assertEquals("桌面键", home.summary())

        val longPress = TapPoint(
            order = 3, x = 100f, y = 200f, type = ActionType.LONG_PRESS,
            pressMs = 800, delayMs = 0,
        )
        assertEquals("长按(100,200) 800ms", longPress.summary())
    }

    @Test
    fun `legacy two-arg construction defaults to CLICK`() {
        // v1 调用点不变仍能编译且语义为 CLICK
        val p = TapPoint(order = 0, x = 1f, y = 2f, delayMs = 50)
        assertEquals(ActionType.CLICK, p.type)
        assertEquals(0f, p.x2)
        assertEquals(0f, p.y2)
    }
}
