package pc.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 桌面端配對 QR 碼 JSON 內容模型（v1）。
 * 僅供掃碼快速填入 host/port/token 與伺服器顯示名稱，不變更通訊協議。
 */
@Serializable
data class PairingQrPayload(
    val v: Int = CURRENT_VERSION,
    val name: String,
    val ip: String,
    val port: Int,
    val token: String,
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val CURRENT_VERSION: Int = 1

        private val json = Json {
            encodeDefaults = true
        }
    }
}
