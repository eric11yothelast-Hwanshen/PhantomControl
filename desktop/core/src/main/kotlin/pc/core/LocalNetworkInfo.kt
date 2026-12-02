package pc.core

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * 本機可用區域網路 IPv4 介面資訊。
 */
data class LanAddress(
    val interfaceName: String,
    val displayName: String,
    val ipv4: String,
)

/**
 * 本機網路介面列舉與主機名稱查詢工具。
 */
object LocalNetworkInfo {

    /**
     * 列舉本機啟用中且非 loopback 的 IPv4 位址，優先將常見區網網段（192.168 / 10 / 172.16-31）排在前面。
     */
    fun listLanIpv4Addresses(): List<LanAddress> {
        val result = mutableListOf<LanAddress>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return emptyList()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            val usable = runCatching {
                iface.isUp && !iface.isLoopback && !iface.isVirtual
            }.getOrDefault(false)
            if (!usable) continue

            val addresses = iface.inetAddresses
            while (addresses.hasMoreElements()) {
                val addr = addresses.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    val ip = addr.hostAddress ?: continue
                    result.add(
                        LanAddress(
                            interfaceName = iface.name.orEmpty(),
                            displayName = iface.displayName.orEmpty().ifBlank { iface.name.orEmpty() },
                            ipv4 = ip,
                        ),
                    )
                }
            }
        }
        return result
            .distinctBy { it.ipv4 }
            .sortedBy { addressPriority(it.ipv4) }
    }

    /**
     * 取得本機電腦顯示名稱，無法解析時回退為 `PhantomControl-PC`。
     */
    fun getHostDisplayName(): String {
        val host = runCatching { InetAddress.getLocalHost().hostName }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals("localhost", ignoreCase = true) }
        return (host ?: "PhantomControl-PC").take(64)
    }

    internal fun addressPriority(ip: String): Int = when {
        ip.startsWith("192.168.") -> 0
        ip.startsWith("10.") -> 1
        isPrivate172(ip) -> 2
        else -> 3
    }

    private fun isPrivate172(ip: String): Boolean {
        if (!ip.startsWith("172.")) return false
        val second = ip.split('.').getOrNull(1)?.toIntOrNull() ?: return false
        return second in 16..31
    }
}

/**
 * Windows 防火牆規則指令產生工具（供安裝程式與桌面端設定區一鍵複製使用）。
 */
object WindowsFirewallHelper {
    const val FIREWALL_RULE_NAME: String = "PhantomControl WS"

    fun buildAddRuleCommand(
        port: Int = ServerConfig.DEFAULT_PORT,
        ruleName: String = FIREWALL_RULE_NAME,
    ): String {
        require(port in 1..65535) { "Port must be in 1..65535, got $port" }
        return """netsh advfirewall firewall add rule name="$ruleName" dir=in action=allow protocol=TCP localport=$port"""
    }

    fun buildDeleteRuleCommand(
        ruleName: String = FIREWALL_RULE_NAME,
    ): String = """netsh advfirewall firewall delete rule name="$ruleName""""
}
