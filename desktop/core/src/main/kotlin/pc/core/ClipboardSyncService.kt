package pc.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.ClipboardSetArgs
import pc.shared.protocol.ClipboardSetListenerArgs
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.EventClipboardChanged
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 剪貼簿同步方向標記。
 */
enum class ClipboardDirection(val label: String) {
    DEVICE_TO_DESKTOP("來自手機"),
    DESKTOP_TO_DEVICE("送往手機"),
}

/**
 * 剪貼簿同步方向日誌條目。
 */
data class ClipboardSyncEntry(
    val direction: ClipboardDirection,
    val deviceId: String,
    val textPreview: String,
    val timestampMs: Long,
)

/**
 * 剪貼簿同步服務即時狀態。
 */
data class ClipboardSyncState(
    val enabled: Boolean = false,
    val targetDeviceIds: Set<String> = emptySet(),
    val entries: List<ClipboardSyncEntry> = emptyList(),
)

/**
 * 系統級剪貼簿雙向同步服務（`desktop:core`）：
 * - 目標裝置清單為空時預設同步至全部上線裝置。
 * - 衝突策略：最新時間戳贏（Latest-Wins）並附帶方向標記。
 * - 回聲抑制（Echo Suppression）：送出 `clipboard.set` 後 300ms 內忽略來自該裝置相同文字 hash 的變更事件，防止無限迴圈。
 */
class ClipboardSyncService(
    private val gateway: SceneCommandGateway,
    private val writeDesktopClipboard: (String) -> Unit = {},
    private val echoWindowMs: Long = DEFAULT_ECHO_WINDOW_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class EchoStamp(val hash: String, val sentAtMs: Long)

    private val recentSentToDevice = ConcurrentHashMap<String, EchoStamp>()
    private val _state = MutableStateFlow(ClipboardSyncState())
    val state: StateFlow<ClipboardSyncState> = _state.asStateFlow()

    @Volatile
    private var lastAcceptedTsMs: Long = 0L

    @Volatile
    private var lastWrittenToDesktopHash: String? = null

    @Volatile
    private var lastWrittenToDesktopAtMs: Long = 0L

    /**
     * 開啟或關閉雙向剪貼簿同步，並對所有上線裝置派發 `clipboard.setListener`。
     */
    suspend fun setEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(enabled = enabled)
        val args = EnvelopeCodec.json.encodeToJsonElement(
            ClipboardSetListenerArgs(enabled = enabled),
        ).jsonObject
        for (devId in resolveTargetDevices()) {
            runCatching { gateway.dispatch(devId, CommandRegistry.CLIPBOARD_SET_LISTENER, args) }
        }
    }

    fun setTargetDevices(deviceIds: Set<String>) {
        _state.value = _state.value.copy(targetDeviceIds = deviceIds)
    }

    /**
     * 當桌面端偵測到本機剪貼簿變更時呼叫：送往全部目標上線裝置，並寫入回聲抑制表。
     */
    suspend fun onDesktopClipboardChanged(text: String, changeTsMs: Long = clockMs()): Boolean {
        if (!_state.value.enabled) return false
        val hash = sha256(text)

        // 若剛由手機同步寫入桌面剪貼簿且內容相同，於 300ms 內抑制回聲
        if (hash == lastWrittenToDesktopHash && (changeTsMs - lastWrittenToDesktopAtMs) <= echoWindowMs) {
            return false
        }

        // 衝突策略：若已有更新的時間戳被接受，忽略較舊事件
        if (changeTsMs < lastAcceptedTsMs) {
            return false
        }
        lastAcceptedTsMs = changeTsMs

        val targets = resolveTargetDevices()
        if (targets.isEmpty()) return false

        val args = EnvelopeCodec.json.encodeToJsonElement(ClipboardSetArgs(text = text)).jsonObject
        for (devId in targets) {
            recentSentToDevice[devId] = EchoStamp(hash = hash, sentAtMs = changeTsMs)
            runCatching { gateway.dispatch(devId, CommandRegistry.CLIPBOARD_SET, args) }
            appendLog(
                ClipboardSyncEntry(
                    direction = ClipboardDirection.DESKTOP_TO_DEVICE,
                    deviceId = devId,
                    textPreview = text.take(120),
                    timestampMs = changeTsMs,
                ),
            )
        }
        return true
    }

    /**
     * 當收到來自 Android 裝置的 `event.clipboardChanged` 時呼叫：
     * - 檢查 300ms 內同裝置同 hash 回聲抑制
     * - 套用最新者贏策略更新桌面剪貼簿並轉送其他目標裝置
     */
    suspend fun onDeviceClipboardChanged(event: EventClipboardChanged): Boolean {
        if (!_state.value.enabled) return false
        val targets = _state.value.targetDeviceIds
        if (targets.isNotEmpty() && event.deviceId !in targets) return false

        val now = clockMs()
        val effectiveTs = if (event.deviceTs > 0L) event.deviceTs else now
        val hash = sha256(event.text)

        // 1. 回聲抑制：300ms 內送往該裝置相同 hash 的事件直接忽略
        val echo = recentSentToDevice[event.deviceId]
        if (echo != null && echo.hash == hash && (now - echo.sentAtMs) <= echoWindowMs) {
            return false
        }

        // 2. 衝突策略（最新者贏）：若本事件比最近已接受的變更更舊，忽略
        if (effectiveTs < lastAcceptedTsMs) {
            return false
        }
        lastAcceptedTsMs = effectiveTs

        // 3. 寫入桌面剪貼簿（同時記錄桌面回聲印記）
        lastWrittenToDesktopHash = hash
        lastWrittenToDesktopAtMs = now
        runCatching { writeDesktopClipboard(event.text) }

        appendLog(
            ClipboardSyncEntry(
                direction = ClipboardDirection.DEVICE_TO_DESKTOP,
                deviceId = event.deviceId,
                textPreview = event.text.take(120),
                timestampMs = effectiveTs,
            ),
        )

        // 4. 若有多台目標裝置，轉送給其他裝置（不含來源裝置）
        val otherTargets = resolveTargetDevices().filter { it != event.deviceId }
        if (otherTargets.isNotEmpty()) {
            val args = EnvelopeCodec.json.encodeToJsonElement(ClipboardSetArgs(text = event.text)).jsonObject
            for (otherId in otherTargets) {
                recentSentToDevice[otherId] = EchoStamp(hash = hash, sentAtMs = now)
                runCatching { gateway.dispatch(otherId, CommandRegistry.CLIPBOARD_SET, args) }
            }
        }
        return true
    }

    private fun resolveTargetDevices(): List<String> {
        val online = gateway.listOnlineDeviceIds()
        val configured = _state.value.targetDeviceIds
        return if (configured.isEmpty()) online else online.filter { it in configured }
    }

    private fun appendLog(entry: ClipboardSyncEntry) {
        val current = _state.value.entries
        val updated = (listOf(entry) + current).take(MAX_LOG_ENTRIES)
        _state.value = _state.value.copy(entries = updated)
    }

    companion object {
        const val DEFAULT_ECHO_WINDOW_MS: Long = 300L
        private const val MAX_LOG_ENTRIES: Int = 200

        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(text.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
