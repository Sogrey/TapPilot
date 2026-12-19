package top.sogrey.tappilot.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * 无障碍主服务：唯一的职责是"在用户显式启动脚本时下发手势"。
 * canRetrieveWindowContent=false，不读屏、不监听内容（隐私红线）。
 *
 * 注：AccessibilityService.onBind 是 final，客户端访问走静态 instance。
 */
class TapPilotService : AccessibilityService() {

    lateinit var gesturePlayer: GesturePlayer
        private set

    lateinit var scriptRunner: ScriptRunner
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!::gesturePlayer.isInitialized) {
            gesturePlayer = GesturePlayer(this)
            scriptRunner = ScriptRunner(gesturePlayer)
        }
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        scriptRunner.stop()
        // 仅当 instance 还指向自己时才清空：防止重绑竞态把新实例清掉
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        scriptRunner.stop()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        /** UI/悬浮窗层读取当前连接实例；为 null 表示无障碍未连接。 */
        @Volatile
        var instance: TapPilotService? = null
            private set
    }
}
