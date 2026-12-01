package pc.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import pc.shared.protocol.DeviceInfo
import java.util.concurrent.ConcurrentHashMap

/**
 * 裝置連線狀態。
 */
@Serializable
enum class DeviceStatus {
    CONNECTING,
    ONLINE,
    OFFLINE,
}

/**
 * 單一已註冊 Android 裝置的活動連線狀態（由 [DeviceManager] 統一持有）。
 */
class DeviceSession(
    val deviceId: String,
    val deviceInfo: DeviceInfo,
    val capabilities: List<String>,
    val sendText: suspend (String) -> Unit,
    @Volatile var lastPongMs: Long,
    @Volatile var status: DeviceStatus = DeviceStatus.ONLINE,
) {
    fun toSnapshot(): DeviceSnapshot = DeviceSnapshot(
        deviceId = deviceId,
        deviceInfo = deviceInfo,
        capabilities = capabilities,
        lastPongMs = lastPongMs,
        status = status,
    )
}

/**
 * 不可變的裝置狀態快照（供 GUI / CLI / MCP 讀取，不暴露底層 WS 連線）。
 */
@Serializable
data class DeviceSnapshot(
    val deviceId: String,
    val deviceInfo: DeviceInfo,
    val capabilities: List<String>,
    val lastPongMs: Long,
    val status: DeviceStatus,
)

/**
 * 全域裝置表（唯一事實來源），以 `ConcurrentHashMap<deviceId, DeviceSession>` 管理多裝置並行連線。
 */
class DeviceManager {
    private val sessions = ConcurrentHashMap<String, DeviceSession>()
    private val _devices = MutableStateFlow<List<DeviceSnapshot>>(emptyList())
    val devices: StateFlow<List<DeviceSnapshot>> = _devices.asStateFlow()

    fun register(session: DeviceSession) {
        sessions[session.deviceId] = session
        publishSnapshots()
    }

    fun getSession(deviceId: String): DeviceSession? = sessions[deviceId]

    fun listDevices(): List<DeviceSnapshot> =
        sessions.values.map { it.toSnapshot() }.sortedBy { it.deviceId }

    fun recordPong(deviceId: String, nowMs: Long) {
        val session = sessions[deviceId] ?: return
        session.lastPongMs = nowMs
        if (session.status != DeviceStatus.ONLINE) {
            session.status = DeviceStatus.ONLINE
            publishSnapshots()
        } else {
            publishSnapshots()
        }
    }

    fun markOffline(deviceId: String) {
        val session = sessions[deviceId] ?: return
        if (session.status != DeviceStatus.OFFLINE) {
            session.status = DeviceStatus.OFFLINE
            publishSnapshots()
        }
    }

    /**
     * 僅當目前 map 內仍是同一個 [session] 實例時才移除（避免舊連線斷開時誤刪新重連的 session）。
     */
    fun remove(deviceId: String, session: DeviceSession) {
        if (sessions.remove(deviceId, session)) {
            publishSnapshots()
        }
    }

    fun clear() {
        sessions.clear()
        publishSnapshots()
    }

    private fun publishSnapshots() {
        _devices.value = listDevices()
    }
}
