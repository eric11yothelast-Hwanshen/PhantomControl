package pc.core

import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/**
 * mDNS 廣播後端抽象，讓單元測試可注入假實作驗證註冊與反註冊行為。
 */
interface MdnsBackend {
    fun registerService(
        serviceType: String,
        serviceName: String,
        port: Int,
        txtRecords: Map<String, String>,
    )

    fun unregisterAll()

    fun close()
}

/**
 * 基於 `org.jmdns:jmdns` 的真實 mDNS 廣播後端。
 */
class JmDnsBackend(
    private val bindAddressProvider: () -> InetAddress = {
        val preferredIp = LocalNetworkInfo.listLanIpv4Addresses().firstOrNull()?.ipv4
        if (preferredIp != null) InetAddress.getByName(preferredIp) else InetAddress.getLocalHost()
    },
) : MdnsBackend {
    private var jmdns: JmDNS? = null

    @Synchronized
    override fun registerService(
        serviceType: String,
        serviceName: String,
        port: Int,
        txtRecords: Map<String, String>,
    ) {
        unregisterAll()
        val instance = JmDNS.create(bindAddressProvider())
        val info = ServiceInfo.create(serviceType, serviceName, port, 0, 0, txtRecords)
        instance.registerService(info)
        jmdns = instance
    }

    @Synchronized
    override fun unregisterAll() {
        val current = jmdns ?: return
        runCatching { current.unregisterAllServices() }
        runCatching { current.close() }
        jmdns = null
    }

    @Synchronized
    override fun close() {
        unregisterAll()
    }
}

/**
 * 幻控桌面端 mDNS 服務廣播器：
 * - 服務類型：`_phantomcontrol._tcp.local.`
 * - 服務名稱：`PhantomControl@<電腦名>`
 * - TXT 僅包含 `v=1` 與 `name=<電腦名>`，嚴禁任何認證資訊。
 */
class MdnsAdvertiser(
    private val backendFactory: () -> MdnsBackend = { JmDnsBackend() },
) {
    private var activeBackend: MdnsBackend? = null

    @Volatile
    var isAdvertising: Boolean = false
        private set

    @Synchronized
    fun start(
        port: Int,
        serverName: String = LocalNetworkInfo.getHostDisplayName(),
    ): Boolean {
        stop()
        val cleanName = serverName.trim().ifBlank { "PhantomControl-PC" }.take(64)
        val serviceName = "$SERVICE_NAME_PREFIX$cleanName"
        val txtRecords = mapOf(
            TXT_KEY_VERSION to PROTOCOL_VERSION_TEXT,
            TXT_KEY_NAME to cleanName,
        )
        return runCatching {
            val backend = backendFactory()
            backend.registerService(
                serviceType = SERVICE_TYPE,
                serviceName = serviceName,
                port = port,
                txtRecords = txtRecords,
            )
            activeBackend = backend
            isAdvertising = true
            true
        }.getOrElse {
            isAdvertising = false
            false
        }
    }

    @Synchronized
    fun stop() {
        val backend = activeBackend
        activeBackend = null
        isAdvertising = false
        if (backend != null) {
            runCatching { backend.unregisterAll() }
            runCatching { backend.close() }
        }
    }

    companion object {
        const val SERVICE_TYPE: String = "_phantomcontrol._tcp.local."
        const val SERVICE_NAME_PREFIX: String = "PhantomControl@"
        const val TXT_KEY_VERSION: String = "v"
        const val TXT_KEY_NAME: String = "name"
        const val PROTOCOL_VERSION_TEXT: String = "1"
    }
}
