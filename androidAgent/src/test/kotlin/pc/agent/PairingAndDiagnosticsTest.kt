package pc.agent

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PairingAndDiagnosticsTest {

    private val validHexToken = "0123456789abcdef".repeat(4)

    @Test
    fun pairingQrParserAcceptsValidPayload() {
        val raw = """{"v":1,"name":"Home-PC","ip":"192.168.1.5","port":48071,"token":"$validHexToken"}"""
        val result = PairingQrCodec.parse(raw)
        val valid = assertIs<PairingQrParseResult.Valid>(result)
        assertEquals(1, valid.data.version)
        assertEquals("Home-PC", valid.data.name)
        assertEquals("192.168.1.5", valid.data.ip)
        assertEquals(48071, valid.data.port)
        assertEquals(validHexToken, valid.data.token)
    }

    @Test
    fun pairingQrParserRejectsMissingOrInvalidFields() {
        assertIs<PairingQrParseResult.Invalid>(PairingQrCodec.parse(null))
        assertIs<PairingQrParseResult.Invalid>(PairingQrCodec.parse("https://example.com"))
        assertIs<PairingQrParseResult.Invalid>(PairingQrCodec.parse("{not-json"))
        // 缺少 name
        assertIs<PairingQrParseResult.Invalid>(
            PairingQrCodec.parse("""{"v":1,"ip":"192.168.1.5","port":48071,"token":"$validHexToken"}"""),
        )
        // 壞 IP
        assertIs<PairingQrParseResult.Invalid>(
            PairingQrCodec.parse("""{"v":1,"name":"PC","ip":"999.168.1.5","port":48071,"token":"$validHexToken"}"""),
        )
        // 壞 port
        assertIs<PairingQrParseResult.Invalid>(
            PairingQrCodec.parse("""{"v":1,"name":"PC","ip":"192.168.1.5","port":70000,"token":"$validHexToken"}"""),
        )
        // 型別錯誤（port 為字串）
        assertIs<PairingQrParseResult.Invalid>(
            PairingQrCodec.parse("""{"v":1,"name":"PC","ip":"192.168.1.5","port":"48071","token":"$validHexToken"}"""),
        )
        // 壞 token（非 64 hex）
        assertIs<PairingQrParseResult.Invalid>(
            PairingQrCodec.parse("""{"v":1,"name":"PC","ip":"192.168.1.5","port":48071,"token":"short"}"""),
        )
        assertIs<PairingQrParseResult.Invalid>(
            PairingQrCodec.parse("""{"v":1,"name":"PC","ip":"192.168.1.5","port":48071,"token":"${"z".repeat(64)}"}"""),
        )
    }

    @Test
    fun pairingQrParserReportsVersionMismatch() {
        val raw = """{"v":2,"name":"Home-PC","ip":"192.168.1.5","port":48071,"token":"$validHexToken"}"""
        val result = PairingQrCodec.parse(raw)
        val mismatch = assertIs<PairingQrParseResult.VersionMismatch>(result)
        assertEquals(2, mismatch.foundVersion)
        assertEquals(1, mismatch.expectedVersion)
    }

    @Test
    fun diagnosticsClassifiesConnectionErrorsCorrectly() {
        val authDiag = ConnectionDiagnostics.classify(closeCode = PcWiring.CLOSE_CODE_AUTH_DENIED)
        assertEquals(ConnectionErrorKind.INVALID_TOKEN, authDiag.kind)

        val refusedDiag = ConnectionDiagnostics.classify(throwable = ConnectException("Connection refused"))
        assertEquals(ConnectionErrorKind.SERVER_NOT_RUNNING, refusedDiag.kind)

        val timeoutDiag = ConnectionDiagnostics.classify(throwable = SocketTimeoutException("connect timed out"))
        assertEquals(ConnectionErrorKind.FIREWALL_BLOCKED, timeoutDiag.kind)

        val noRouteDiag = ConnectionDiagnostics.classify(throwable = NoRouteToHostException("No route to host"))
        assertEquals(ConnectionErrorKind.WRONG_IP, noRouteDiag.kind)

        val unknownHostDiag = ConnectionDiagnostics.classify(throwable = UnknownHostException("bad.host"))
        assertEquals(ConnectionErrorKind.WRONG_IP, unknownHostDiag.kind)

        val offlineDiag = ConnectionDiagnostics.classify(rawReason = "Network is unreachable")
        assertEquals(ConnectionErrorKind.NETWORK_OFFLINE, offlineDiag.kind)
    }

    @Test
    fun subnetComparisonChecksIpv4Prefix() {
        assertEquals(true, ConnectionDiagnostics.isSameLanSubnet("192.168.1.12", "192.168.1.5"))
        assertEquals(false, ConnectionDiagnostics.isSameLanSubnet("192.168.1.12", "192.168.2.5"))
        assertNull(ConnectionDiagnostics.isSameLanSubnet(null, "192.168.1.5"))
        assertNull(ConnectionDiagnostics.isSameLanSubnet("192.168.1.12", "my-pc.local"))
    }

    @Test
    fun mdnsDiscoveryFindsServersAndTimesOutWhenEmpty() = runTest {
        var foundCallback: ((DiscoveredServer) -> Unit)? = null
        var stoppedCount = 0

        val fakeBackend = object : MdnsDiscoveryBackend {
            override fun startDiscovery(
                serviceType: String,
                onFound: (DiscoveredServer) -> Unit,
                onLost: (String) -> Unit,
                onError: (String) -> Unit,
            ) {
                assertEquals(MdnsDiscoveryController.SERVICE_TYPE, serviceType)
                foundCallback = onFound
            }

            override fun stopDiscovery() {
                stoppedCount += 1
            }
        }

        val controller = MdnsDiscoveryController(fakeBackend, timeoutMs = 10_000L)

        // 1. 無電腦回應時 10 秒逾時
        controller.startSearch(this)
        assertIs<DiscoveryState.Searching>(controller.state.value)
        advanceTimeBy(10_001L)
        runCurrent()
        assertIs<DiscoveryState.TimedOut>(controller.state.value)
        assertTrue(stoppedCount >= 1)

        // 2. 找到電腦後於逾時結束轉為 Completed
        controller.startSearch(this)
        foundCallback?.invoke(
            DiscoveredServer(
                serviceName = "PhantomControl@StudioPC",
                displayName = "StudioPC",
                host = "192.168.1.50",
                port = 48071,
            ),
        )
        val searching = assertIs<DiscoveryState.Searching>(controller.state.value)
        assertEquals(1, searching.servers.size)
        assertEquals("StudioPC", searching.servers.single().displayName)

        advanceTimeBy(10_001L)
        runCurrent()
        val completed = assertIs<DiscoveryState.Completed>(controller.state.value)
        assertEquals(1, completed.servers.size)
        assertFalse(completed.servers.isEmpty())
    }
}
