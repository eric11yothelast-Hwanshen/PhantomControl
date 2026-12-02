package pc.shared.protocol

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class EnvelopeCodecTest {

    private fun assertRoundTrip(message: PcMessage) {
        val encoded = EnvelopeCodec.encode(message)
        val decoded = EnvelopeCodec.decode(encoded)
        assertEquals(message, decoded, "Round-trip 失敗：${message::class}")
    }

    @Test
    fun roundTripAgentHello() {
        val msg = AgentHello(
            msgId = "11111111-1111-4111-8111-111111111111",
            deviceId = "dev-pixel-9",
            ts = 1733060000000L,
            authToken = "ephemeral-fixture-value",
            deviceInfo = DeviceInfo(
                model = "Pixel 9 Pro",
                brand = "Google",
                androidVersion = "15",
                sdkInt = 35,
                screenSize = "1280x2856",
                isTablet = false,
                batteryCapacityMah = 4700,
            ),
            capabilities = listOf("shell"),
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripServerWelcome() {
        val msg = ServerWelcome(
            msgId = "22222222-2222-4222-8222-222222222222",
            replyTo = "11111111-1111-4111-8111-111111111111",
            deviceId = "dev-pixel-9",
            ts = 1733060000100L,
            ok = true,
            serverVersion = "0.1.0",
            heartbeatMs = 5_000,
            commandRegistryVersion = 1,
            telemetryIntervalMs = 1_000,
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripServerPing() {
        val msg = ServerPing(
            msgId = "33333333-3333-4333-8333-333333333333",
            ts = 1733060005000L,
            deviceId = "dev-pixel-9",
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripAgentPong() {
        val msg = AgentPong(
            msgId = "44444444-4444-4444-8444-444444444444",
            replyTo = "33333333-3333-4333-8333-333333333333",
            deviceId = "dev-pixel-9",
            ts = 1733060005020L,
            loadPct = 23.5,
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripTelemetryFrame() {
        val msg = TelemetryFrame(
            msgId = "55555555-5555-4555-8555-555555555555",
            deviceId = "dev-pixel-9",
            ts = 1733060006000L,
            cpu = listOf(
                CpuCoreTelemetry(core = 0, freqKHz = 1804800, minFreqKHz = 300000, maxFreqKHz = 2400000, loadPct = 42.0),
                CpuCoreTelemetry(core = 1, freqKHz = 2200000, loadPct = 65.5),
            ),
            gpu = GpuTelemetry(freqKHz = 680000, loadPct = 18.0),
            battery = BatteryTelemetry(
                tempDeciC = 325,
                currentMa = 450,
                voltageMv = 4120,
                levelPct = 82,
                charging = false,
            ),
            mem = MemoryTelemetry(totalMb = 12288, usedMb = 6400, availableMb = 5888),
            net = NetworkTelemetry(
                type = "wifi",
                cellularGen = "5g",
                rxKbps = 1024.5,
                txKbps = 256.0,
                latencyMs = 12,
            ),
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripCmdRequest() {
        val msg = CmdRequest(
            msgId = "66666666-6666-4666-8666-666666666666",
            deviceId = "dev-pixel-9",
            ts = 1733060007000L,
            cmd = CommandRegistry.SHELL_EXEC,
            args = buildJsonObject {
                put("command", "echo hi")
                put("timeoutMs", 5000)
            },
            timeoutMs = 5000,
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripCmdResult() {
        val msg = CmdResult(
            msgId = "77777777-7777-4777-8777-777777777777",
            replyTo = "66666666-6666-4666-8666-666666666666",
            deviceId = "dev-pixel-9",
            ts = 1733060007015L,
            cmd = CommandRegistry.SHELL_EXEC,
            ok = true,
            exitCode = 0,
            stdout = "hi\n",
            stderr = "",
            data = buildJsonObject {
                put("exitCode", 0)
                put("stdout", "hi\n")
                put("stderr", "")
            },
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripCmdResultWithError() {
        val msg = CmdResult(
            msgId = "77777777-7777-4777-8777-777777777778",
            replyTo = "66666666-6666-4666-8666-666666666666",
            deviceId = "dev-pixel-9",
            ts = 1733060007015L,
            cmd = CommandRegistry.SHELL_EXEC,
            ok = false,
            error = CmdErrorDetail(
                code = ErrorCodes.COMMAND_TIMEOUT,
                message = "指令執行逾時",
            ),
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripCmdChunk() {
        val msg = CmdChunk(
            msgId = "88888888-8888-4888-8888-888888888888",
            deviceId = "dev-pixel-9",
            ts = 1733060008000L,
            streamId = "stream-apk-1",
            seq = 0,
            b64 = "SGVsbG8gUGhhbnRvbUNvbnRyb2w=",
            totalBytes = 1024L,
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripCmdChunkEnd() {
        val msg = CmdChunkEnd(
            msgId = "99999999-9999-4999-8999-999999999999",
            deviceId = "dev-pixel-9",
            ts = 1733060008500L,
            streamId = "stream-apk-1",
            seq = 1,
            b64 = "",
            totalBytes = 1024L,
            checksum = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripEventLogcat() {
        val msg = EventLogcat(
            msgId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
            deviceId = "dev-pixel-9",
            ts = 1733060009000L,
            subscriptionId = "sub-1",
            level = "E",
            tag = "AndroidRuntime",
            line = "FATAL EXCEPTION: main",
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripEventClipboardChanged() {
        val msg = EventClipboardChanged(
            msgId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
            deviceId = "dev-pixel-9",
            ts = 1733060010000L,
            text = "幻控剪貼簿測試",
            deviceTs = 1733060009990L,
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripEventKeyEvent() {
        val msg = EventKeyEvent(
            msgId = "cccccccc-cccc-4ccc-8ccc-cccccccccccc",
            deviceId = "dev-pixel-9",
            ts = 1733060011000L,
            source = "media",
            combo = "PLAY_PAUSE",
            eventTs = 1733060010980L,
        )
        assertRoundTrip(msg)
    }

    @Test
    fun roundTripPcError() {
        val msg = PcError(
            msgId = "dddddddd-dddd-4ddd-8ddd-dddddddddddd",
            replyTo = "11111111-1111-4111-8111-111111111111",
            deviceId = "dev-pixel-9",
            ts = 1733060012000L,
            code = ErrorCodes.AUTH_DENIED,
            message = "驗證失敗",
        )
        assertRoundTrip(msg)
    }

    @Test
    fun decodeUnknownTypeThrowsProtocolViolation() {
        val raw = """{"v":1,"type":"unknown.message","msgId":"1","ts":123,"payload":{}}"""
        assertFailsWith<ProtocolViolationException> {
            EnvelopeCodec.decode(raw)
        }
    }

    @Test
    fun decodeUnsupportedVersionThrowsProtocolViolation() {
        val raw = """{"v":99,"type":"server.ping","msgId":"1","ts":123,"payload":{}}"""
        assertFailsWith<ProtocolViolationException> {
            EnvelopeCodec.decode(raw)
        }
    }

    @Test
    fun decodeMalformedJsonThrowsProtocolViolation() {
        assertFailsWith<ProtocolViolationException> {
            EnvelopeCodec.decode("{not-valid-json")
        }
    }

    @Test
    fun messageTypesMappingCoversAllSubtypes() {
        assertEquals(14, MessageTypes.TYPE_TO_CLASS.size)
        assertEquals(MessageTypes.TYPE_TO_CLASS.size, MessageTypes.CLASS_TO_TYPE.size)
        assertTrue(MessageTypes.TYPE_TO_CLASS.containsKey(MessageTypes.EVENT_KEY_PRESSED))
        assertTrue(MessageTypes.TYPE_TO_CLASS.containsKey(MessageTypes.ERROR))
    }
}
