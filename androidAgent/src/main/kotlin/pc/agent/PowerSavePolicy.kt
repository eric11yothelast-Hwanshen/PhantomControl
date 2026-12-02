package pc.agent

/**
 * Android 端熄屏省電策略（I1）：
 * - 當「熄屏省電模式」開啟（預設開）、螢幕熄滅且「背景保持連線前景服務」未開啟時，
 *   將遙測與心跳週期放大為 3 倍，顯著降低背景喚醒與 Wi-Fi 射頻耗電。
 * - 前景服務開啟或螢幕亮起時維持原間隔。
 */
object PowerSavePolicy {
    const val SCREEN_OFF_INTERVAL_MULTIPLIER: Long = 3L
    private const val MIN_INTERVAL_MS: Long = 200L

    fun effectiveIntervalMs(
        baseIntervalMs: Long,
        screenOff: Boolean,
        foregroundServiceEnabled: Boolean,
        powerSaveEnabled: Boolean,
    ): Long {
        val safeBase = baseIntervalMs.coerceAtLeast(MIN_INTERVAL_MS)
        return if (powerSaveEnabled && screenOff && !foregroundServiceEnabled) {
            safeBase * SCREEN_OFF_INTERVAL_MULTIPLIER
        } else {
            safeBase
        }
    }
}
