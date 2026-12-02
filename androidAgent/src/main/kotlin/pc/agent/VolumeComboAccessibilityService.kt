package pc.agent

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * 可選、預設關閉的極輕量音量鍵組合無障礙服務：
 * - 僅覆寫 [onKeyEvent] 偵測同時按下音量上＋音量下組合鍵
 * - 不讀取畫面內容、不監聽任何 UI 無障礙事件
 * - 未於系統無障礙設定啟用時靜默不作用
 */
class VolumeComboAccessibilityService : AccessibilityService() {

    private var volUpPressed: Boolean = false
    private var volDownPressed: Boolean = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 刻意留空：本服務不觀察任何畫面或 UI 事件
    }

    override fun onInterrupt() {
        volUpPressed = false
        volDownPressed = false
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val isDown = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> volUpPressed = isDown
            KeyEvent.KEYCODE_VOLUME_DOWN -> volDownPressed = isDown
            else -> return false
        }

        if (volUpPressed && volDownPressed) {
            volUpPressed = false
            volDownPressed = false
            onVolumeComboListener?.invoke(System.currentTimeMillis())
            return true
        }
        return false
    }

    companion object {
        @Volatile
        var onVolumeComboListener: ((deviceTs: Long) -> Unit)? = null
    }
}
