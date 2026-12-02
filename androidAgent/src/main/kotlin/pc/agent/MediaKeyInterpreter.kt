package pc.agent

/**
 * 藍牙／實體媒體鍵手勢類型。
 */
enum class KeyGesture {
    SINGLE_CLICK,
    DOUBLE_CLICK,
    LONG_PRESS,
}

/**
 * 已判定的按鍵手勢事件。
 */
data class InterpretedKeyGesture(
    val keyCode: String,
    val gesture: KeyGesture,
    val eventTs: Long,
)

/**
 * 純函數風格的媒體鍵狀態機（可注入時鐘進行單元測試）：
 * - 按住超過 [longPressThresholdMs]（預設 1000ms）→ [KeyGesture.LONG_PRESS]
 * - 兩次短按間隔 <= [doubleClickWindowMs]（預設 500ms）→ [KeyGesture.DOUBLE_CLICK]
 * - 單次短按逾時未見第二擊（呼叫 [flushPending]）→ [KeyGesture.SINGLE_CLICK]
 */
class MediaKeyInterpreter(
    private val doubleClickWindowMs: Long = DEFAULT_DOUBLE_CLICK_WINDOW_MS,
    private val longPressThresholdMs: Long = DEFAULT_LONG_PRESS_THRESHOLD_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private var downKeyCode: String? = null
    private var downTimestampMs: Long = 0L

    private var pendingSingleKeyCode: String? = null
    private var pendingSingleUpMs: Long = 0L

    fun onKeyDown(keyCode: String): InterpretedKeyGesture? {
        if (downKeyCode != null) return null
        downKeyCode = keyCode
        downTimestampMs = clockMs()
        return null
    }

    fun onKeyUp(keyCode: String): InterpretedKeyGesture? {
        val now = clockMs()
        val pressedKey = downKeyCode
        val pressedAt = downTimestampMs
        downKeyCode = null

        if (pressedKey != null && pressedKey == keyCode) {
            val heldDuration = now - pressedAt
            if (heldDuration >= longPressThresholdMs) {
                pendingSingleKeyCode = null
                return InterpretedKeyGesture(keyCode, KeyGesture.LONG_PRESS, now)
            }
        }

        val prevKey = pendingSingleKeyCode
        if (prevKey != null && prevKey == keyCode && (now - pendingSingleUpMs) <= doubleClickWindowMs) {
            pendingSingleKeyCode = null
            return InterpretedKeyGesture(keyCode, KeyGesture.DOUBLE_CLICK, now)
        }

        pendingSingleKeyCode = keyCode
        pendingSingleUpMs = now
        return null
    }

    /**
     * 檢查待定單擊是否已超過雙擊等待視窗；超過則送出 [KeyGesture.SINGLE_CLICK]。
     */
    fun flushPending(): InterpretedKeyGesture? {
        val key = pendingSingleKeyCode ?: return null
        val now = clockMs()
        if (now - pendingSingleUpMs >= doubleClickWindowMs) {
            pendingSingleKeyCode = null
            return InterpretedKeyGesture(key, KeyGesture.SINGLE_CLICK, now)
        }
        return null
    }

    fun reset() {
        downKeyCode = null
        downTimestampMs = 0L
        pendingSingleKeyCode = null
        pendingSingleUpMs = 0L
    }

    companion object {
        const val DEFAULT_DOUBLE_CLICK_WINDOW_MS: Long = 500L
        const val DEFAULT_LONG_PRESS_THRESHOLD_MS: Long = 1_000L
    }
}
