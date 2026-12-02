package pc.agent

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 透過區域網路 mDNS/NSD 探索到的電腦端伺服器。
 * 不含任何認證 Token。
 */
data class DiscoveredServer(
    val serviceName: String,
    val displayName: String,
    val host: String,
    val port: Int,
)

/**
 * 自動搜尋電腦的探索狀態。
 */
sealed interface DiscoveryState {
    data object Idle : DiscoveryState
    data class Searching(val servers: List<DiscoveredServer>) : DiscoveryState
    data class Completed(val servers: List<DiscoveredServer>) : DiscoveryState
    data object TimedOut : DiscoveryState
    data class Error(val message: String) : DiscoveryState
}

/**
 * 可注入假實作的 mDNS 探索後端介面，供 JVM 單元測試使用。
 */
interface MdnsDiscoveryBackend {
    fun startDiscovery(
        serviceType: String,
        onFound: (DiscoveredServer) -> Unit,
        onLost: (serviceName: String) -> Unit,
        onError: (String) -> Unit,
    )

    fun stopDiscovery()
}

/**
 * Android 端自動搜尋電腦控制器：
 * - 搜尋 `_phantomcontrol._tcp.` 服務。
 * - 逾時（預設 10 秒）仍未找到任何電腦時切換至 [DiscoveryState.TimedOut]。
 */
class MdnsDiscoveryController(
    private val backend: MdnsDiscoveryBackend,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val stopOnFirstFound: Boolean = false,
) {
    private val _state = MutableStateFlow<DiscoveryState>(DiscoveryState.Idle)
    val state: StateFlow<DiscoveryState> = _state.asStateFlow()

    private val discoveredMap = linkedMapOf<String, DiscoveredServer>()
    private var timeoutJob: Job? = null

    fun startSearch(scope: CoroutineScope) {
        stopSearch()
        synchronized(discoveredMap) {
            discoveredMap.clear()
        }
        _state.value = DiscoveryState.Searching(emptyList())

        backend.startDiscovery(
            serviceType = SERVICE_TYPE,
            onFound = { server ->
                val snapshot = synchronized(discoveredMap) {
                    discoveredMap["${server.host}:${server.port}"] = server
                    discoveredMap.values.toList()
                }
                if (stopOnFirstFound) {
                    timeoutJob?.cancel()
                    timeoutJob = null
                    runCatching { backend.stopDiscovery() }
                    _state.value = DiscoveryState.Completed(snapshot)
                } else {
                    _state.value = DiscoveryState.Searching(snapshot)
                }
            },
            onLost = { serviceName ->
                val snapshot = synchronized(discoveredMap) {
                    discoveredMap.entries.removeAll { it.value.serviceName == serviceName }
                    discoveredMap.values.toList()
                }
                if (_state.value is DiscoveryState.Searching) {
                    _state.value = DiscoveryState.Searching(snapshot)
                }
            },
            onError = { message ->
                timeoutJob?.cancel()
                timeoutJob = null
                _state.value = DiscoveryState.Error(message)
            },
        )

        timeoutJob = scope.launch {
            delay(timeoutMs)
            backend.stopDiscovery()
            val snapshot = synchronized(discoveredMap) { discoveredMap.values.toList() }
            _state.value = if (snapshot.isEmpty()) {
                DiscoveryState.TimedOut
            } else {
                DiscoveryState.Completed(snapshot)
            }
        }
    }

    fun stopSearch() {
        timeoutJob?.cancel()
        timeoutJob = null
        runCatching { backend.stopDiscovery() }
        val snapshot = synchronized(discoveredMap) { discoveredMap.values.toList() }
        if (_state.value is DiscoveryState.Searching) {
            _state.value = if (snapshot.isEmpty()) DiscoveryState.Idle else DiscoveryState.Completed(snapshot)
        }
    }

    companion object {
        const val SERVICE_TYPE: String = "_phantomcontrol._tcp."
        const val DEFAULT_TIMEOUT_MS: Long = 10_000L
        const val TIMEOUT_MESSAGE: String = "沒找到，請確認電腦伺服器已啟動且在同一 Wi-Fi"

        fun extractDisplayName(serviceName: String, txtName: String? = null): String {
            val fromTxt = txtName?.trim().orEmpty()
            if (fromTxt.isNotEmpty()) return fromTxt
            return serviceName.removePrefix("PhantomControl@").trim().ifEmpty { serviceName }
        }
    }
}

/**
 * 基於 Android [NsdManager] 與 [WifiManager.MulticastLock] 的區域網路 mDNS 探索實作。
 */
class NsdDiscoveryBackend(context: Context) : MdnsDiscoveryBackend {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @Synchronized
    override fun startDiscovery(
        serviceType: String,
        onFound: (DiscoveredServer) -> Unit,
        onLost: (serviceName: String) -> Unit,
        onError: (String) -> Unit,
    ) {
        stopDiscovery()
        val manager = nsdManager
        if (manager == null) {
            onError("此裝置不支援區域網路自動搜尋")
            return
        }

        runCatching {
            val lock = wifiManager?.createMulticastLock("PhantomControlMdnsLock")
            lock?.setReferenceCounted(false)
            lock?.acquire()
            multicastLock = lock
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveServiceCompat(manager, serviceInfo, onFound)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                onLost(serviceInfo.serviceName.orEmpty())
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
                onError("無法啟動自動搜尋（錯誤碼 $errorCode）")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                stopDiscovery()
            }
        }

        discoveryListener = listener
        runCatching {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { err ->
            stopDiscovery()
            onError("無法啟動自動搜尋：${err.message ?: err::class.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveServiceCompat(
        manager: NsdManager,
        serviceInfo: NsdServiceInfo,
        onFound: (DiscoveredServer) -> Unit,
    ) {
        runCatching {
            manager.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val hostAddress = resolved.host?.hostAddress ?: return
                        val port = resolved.port
                        if (port !in 1..65535) return
                        val txtName = resolved.attributes["name"]?.let { bytes ->
                            runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()
                        }
                        val serviceName = resolved.serviceName.orEmpty()
                        onFound(
                            DiscoveredServer(
                                serviceName = serviceName,
                                displayName = MdnsDiscoveryController.extractDisplayName(serviceName, txtName),
                                host = hostAddress,
                                port = port,
                            ),
                        )
                    }
                },
            )
        }
    }

    @Synchronized
    override fun stopDiscovery() {
        val listener = discoveryListener
        discoveryListener = null
        if (listener != null) {
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        val lock = multicastLock
        multicastLock = null
        if (lock != null && lock.isHeld) {
            runCatching { lock.release() }
        }
    }
}
