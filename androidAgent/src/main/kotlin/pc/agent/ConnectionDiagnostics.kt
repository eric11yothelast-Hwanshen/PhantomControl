package pc.agent

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException

/**
 * 連線錯誤分類（對應簡單易懂的故障原因與一步修復說明）。
 */
enum class ConnectionErrorKind {
    SERVER_NOT_RUNNING,
    WRONG_IP,
    FIREWALL_BLOCKED,
    INVALID_TOKEN,
    NETWORK_OFFLINE,
    UNKNOWN,
}

/**
 * 面向使用者的連線診斷結果。
 */
data class ConnectionDiagnosis(
    val kind: ConnectionErrorKind,
    val summary: String,
    val howToFix: String,
)

/**
 * 手機目前 Wi-Fi 與網路連線快照。
 */
data class WifiNetworkStatus(
    val isWifiConnected: Boolean = false,
    val localIpv4: String? = null,
    val isNetworkLost: Boolean = false,
)

/**
 * 連線診斷與錯誤分流工具：
 * 依例外型態、WebSocket close code 與原因字串分流成簡單白話的錯誤與「怎麼修」提示。
 */
object ConnectionDiagnostics {

    private val ipv4Pattern = Regex(
        "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$",
    )

    fun classify(
        throwable: Throwable? = null,
        closeCode: Short? = null,
        rawReason: String? = null,
        port: Int = AgentConnectionConfig.DEFAULT_PORT,
    ): ConnectionDiagnosis {
        val reasonLower = rawReason.orEmpty().lowercase()

        if (closeCode == PcWiring.CLOSE_CODE_AUTH_DENIED ||
            reasonLower.contains("4401") ||
            reasonLower.contains("auth_denied") ||
            reasonLower.contains("驗證失敗") ||
            reasonLower.contains("token")
        ) {
            return ConnectionDiagnosis(
                kind = ConnectionErrorKind.INVALID_TOKEN,
                summary = "Token 錯誤",
                howToFix = "請重新掃描電腦上的配對 QR，或確認驗證 Token 沒有少貼字元。",
            )
        }

        val chain = throwable?.let { generateSequence(it) { current -> current.cause }.toList() }.orEmpty()
        val combinedMessage = (chain.mapNotNull { it.message } + listOfNotNull(rawReason))
            .joinToString(" ")
            .lowercase()

        if (chain.any { it is ConnectException } ||
            combinedMessage.contains("connection refused") ||
            combinedMessage.contains("econnrefused")
        ) {
            return ConnectionDiagnosis(
                kind = ConnectionErrorKind.SERVER_NOT_RUNNING,
                summary = "電腦伺服器未啟動（或埠號不對）",
                howToFix = "請確認電腦上的幻控已開啟並處於啟動狀態，且埠號為 $port。",
            )
        }

        if (chain.any { it is SocketTimeoutException } ||
            combinedMessage.contains("timed out") ||
            combinedMessage.contains("timeout")
        ) {
            return ConnectionDiagnosis(
                kind = ConnectionErrorKind.FIREWALL_BLOCKED,
                summary = "連線逾時，埠號可能被防火牆擋住",
                howToFix = "請在電腦端開啟「顯示配對 QR」複製 Windows 防火牆放行指令執行，或重新執行安裝程式。",
            )
        }

        if (combinedMessage.contains("network is unreachable") ||
            combinedMessage.contains("enetunreach")
        ) {
            return ConnectionDiagnosis(
                kind = ConnectionErrorKind.NETWORK_OFFLINE,
                summary = "手機目前沒有連上網路",
                howToFix = "請開啟手機 Wi-Fi，並連上與電腦相同的無線網路。",
            )
        }

        if (chain.any {
                it is NoRouteToHostException ||
                    it is UnknownHostException ||
                    it is UnresolvedAddressException
            } ||
            combinedMessage.contains("no route to host") ||
            combinedMessage.contains("ehostunreach") ||
            combinedMessage.contains("unknown host")
        ) {
            return ConnectionDiagnosis(
                kind = ConnectionErrorKind.WRONG_IP,
                summary = "找不到這台電腦（IP 不對或不在同一個 Wi-Fi）",
                howToFix = "請確認手機和電腦連在同一個 Wi-Fi，並核對電腦頂部顯示的本機 IP。",
            )
        }

        return ConnectionDiagnosis(
            kind = ConnectionErrorKind.UNKNOWN,
            summary = rawReason?.takeIf { it.isNotBlank() } ?: "無法連線至電腦伺服器",
            howToFix = "請確認電腦端幻控已啟動、手機與電腦在同一 Wi-Fi，且防火牆已放行埠 $port。",
        )
    }

    /**
     * 簡易判斷兩個 IPv4 是否位於同一個 `/24` 區網網段；若任一非有效 IPv4 則回傳 `null`。
     */
    fun isSameLanSubnet(localIpv4: String?, targetHost: String?): Boolean? {
        val local = localIpv4?.trim().orEmpty()
        val target = targetHost?.trim().orEmpty()
        if (!ipv4Pattern.matches(local) || !ipv4Pattern.matches(target)) {
            return null
        }
        val localParts = local.split('.')
        val targetParts = target.split('.')
        return localParts[0] == targetParts[0] &&
            localParts[1] == targetParts[1] &&
            localParts[2] == targetParts[2]
    }
}
