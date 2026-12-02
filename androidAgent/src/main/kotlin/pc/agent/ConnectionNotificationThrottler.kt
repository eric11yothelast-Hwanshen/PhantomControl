package pc.agent

/**
 * 連線中斷通知節流與去重控制器（G3）：
 * - 僅在「已連線 → 斷線／異常」的狀態轉換時觸發通知，避免重連迴圈中重複轟炸。
 * - 即使反覆斷線，預設同一冷卻視窗（24 小時）內最多發送一次斷線通知。
 * - 純 Kotlin 實作，不依賴 Android Framework，可直接以 JVM 單元測試驗證。
 */
class ConnectionNotificationThrottler(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private var wasConnected: Boolean = false
    private var lastDisconnectNotifiedAtMs: Long = Long.MIN_VALUE

    /**
     * 當連線狀態改變時呼叫。回傳 `true` 表示應該發送一次斷線提醒通知。
     */
    fun onStateChanged(state: ConnectionState): Boolean {
        return when (state) {
            is ConnectionState.Connected -> {
                wasConnected = true
                false
            }

            is ConnectionState.Disconnected,
            is ConnectionState.AuthFailed,
            is ConnectionState.Reconnecting,
            -> {
                if (!wasConnected) {
                    return false
                }
                wasConnected = false
                val now = clockMs()
                val elapsed = if (lastDisconnectNotifiedAtMs == Long.MIN_VALUE) {
                    Long.MAX_VALUE
                } else {
                    now - lastDisconnectNotifiedAtMs
                }
                if (elapsed >= cooldownMs) {
                    lastDisconnectNotifiedAtMs = now
                    true
                } else {
                    false
                }
            }

            is ConnectionState.Connecting,
            is ConnectionState.Authenticating,
            -> false
        }
    }

    fun reset() {
        wasConnected = false
        lastDisconnectNotifiedAtMs = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 24L * 60L * 60L * 1_000L
        const val CHANNEL_ID: String = "pc_connection_alerts"
        const val NOTIFICATION_ID: Int = 48072
    }
}
