package pc.mcp

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import pc.core.ApkUploadSession
import pc.core.CommandRouter
import pc.core.DeviceManager
import pc.core.DeviceSession
import pc.core.DeviceStatus
import pc.core.LogcatBuffer
import pc.core.LogcatService
import pc.core.TelemetryStore
import pc.shared.protocol.ApkInstallResult
import pc.shared.protocol.BatteryTelemetry
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.CpuCoreTelemetry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.EventLogcat
import pc.shared.protocol.LogcatSubscribeResult
import pc.shared.protocol.MemoryTelemetry
import pc.shared.protocol.NetworkTelemetry
import pc.shared.protocol.TelemetryFrame
import pc.shared.protocol.UiHierarchyResult
import pc.shared.protocol.UiHierarchyXmlParser
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpServerTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun sampleDeviceInfo() = DeviceInfo(
        model = "Pixel 9",
        brand = "Google",
        androidVersion = "15",
        sdkInt = 35,
        screenSize = "1080x2424",
        isTablet = false,
        batteryCapacityMah = 4700,
    )

    private fun sampleTelemetry(deviceId: String, ts: Long, levelPct: Int = 82) = TelemetryFrame(
        msgId = "tel-$ts",
        deviceId = deviceId,
        ts = ts,
        cpu = listOf(CpuCoreTelemetry(core = 0, freqKHz = 1800000, loadPct = 25.0)),
        battery = BatteryTelemetry(tempDeciC = 320, currentMa = 350, voltageMv = 4150, levelPct = levelPct, charging = false),
        mem = MemoryTelemetry(totalMb = 12000, usedMb = 5000, availableMb = 7000),
        net = NetworkTelemetry(type = "wifi", cellularGen = "unknown", rxKbps = 120.5, txKbps = 45.2, latencyMs = 12),
    )

    private data class TestHarness(
        val deviceManager: DeviceManager,
        val commandRouter: CommandRouter,
        val telemetryStore: TelemetryStore,
        val logcatBuffer: LogcatBuffer,
        val logcatService: LogcatService,
        val apkUploadSession: ApkUploadSession,
        val server: McpServer,
        val sentFrames: MutableList<String>,
    )

    private fun createHarness(
        onDeviceMessage: (String, CommandRouter, LogcatBuffer) -> Unit = { _, _, _ -> },
    ): TestHarness {
        val deviceManager = DeviceManager()
        val commandRouter = CommandRouter(deviceManager)
        val telemetryStore = TelemetryStore()
        val logcatBuffer = LogcatBuffer()
        val logcatService = LogcatService(commandRouter, logcatBuffer)
        val apkUploadSession = ApkUploadSession(deviceManager, commandRouter)
        val sentFrames = mutableListOf<String>()

        val session = DeviceSession(
            deviceId = "dev-1",
            deviceInfo = sampleDeviceInfo(),
            capabilities = listOf("shell", "telemetry", "installApk", "logcat", "uiHierarchy"),
            sendText = { raw ->
                sentFrames.add(raw)
                onDeviceMessage(raw, commandRouter, logcatBuffer)
            },
            lastPongMs = 1_700_000_000_000L,
            status = DeviceStatus.ONLINE,
        )
        deviceManager.register(session)

        val backend = EmbeddedMcpCoreBackend(
            deviceManager = deviceManager,
            commandRouter = commandRouter,
            telemetryStore = telemetryStore,
            logcatService = logcatService,
            apkUploadSession = apkUploadSession,
            logcatTempCollectDelayMs = 0L,
        )
        val server = McpServer(backend, logger = {})
        return TestHarness(
            deviceManager = deviceManager,
            commandRouter = commandRouter,
            telemetryStore = telemetryStore,
            logcatBuffer = logcatBuffer,
            logcatService = logcatService,
            apkUploadSession = apkUploadSession,
            server = server,
            sentFrames = sentFrames,
        )
    }

    @Test
    fun initializeToolsListNotificationsMalformedJsonAndShutdown() = runTest {
        val h = createHarness()

        // 1. initialize
        val initResp = json.parseToJsonElement(
            h.server.handleRawLine("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""")!!,
        ).jsonObject
        val initResult = initResp["result"]!!.jsonObject
        assertEquals(McpServer.PROTOCOL_VERSION, initResult["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals("phantomcontrol", initResult["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)

        // 2. notifications/initialized -> 無回應
        assertNull(h.server.handleRawLine("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))

        // 3. 未知通知 -> 靜默忽略
        assertNull(h.server.handleRawLine("""{"jsonrpc":"2.0","method":"notifications/unknown"}"""))

        // 4. 未知方法（有 id）-> -32601
        val unknownResp = json.parseToJsonElement(
            h.server.handleRawLine("""{"jsonrpc":"2.0","id":2,"method":"unknown/method"}""")!!,
        ).jsonObject
        assertEquals(McpServer.ERR_METHOD_NOT_FOUND, unknownResp["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

        // 5. Malformed JSON -> -32700
        val badResp = json.parseToJsonElement(h.server.handleRawLine("{not valid json")!!).jsonObject
        assertEquals(McpServer.ERR_PARSE_ERROR, badResp["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

        // 6. tools/list -> 6 個工具與名稱對齊
        val listResp = json.parseToJsonElement(
            h.server.handleRawLine("""{"jsonrpc":"2.0","id":3,"method":"tools/list"}""")!!,
        ).jsonObject
        val tools = listResp["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(6, tools.size)
        val names = tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }.toSet()
        assertEquals(
            setOf(
                "list_devices",
                "get_device_telemetry",
                "install_apk",
                "exec_shizuku_shell",
                "read_logcat",
                "dump_ui_hierarchy",
            ),
            names,
        )

        // 7. runStdio + shutdown
        val input = BufferedReader(
            StringReader(
                """{"jsonrpc":"2.0","id":10,"method":"ping"}""" + "\n" +
                    """{"jsonrpc":"2.0","id":11,"method":"shutdown"}""" + "\n",
            ),
        )
        val sw = StringWriter()
        h.server.runStdio(input, BufferedWriter(sw))
        assertTrue(h.server.shutdownRequested)
        val lines = sw.toString().lines().filter { it.isNotBlank() }
        assertEquals(2, lines.size)
    }

    @Test
    fun listDevicesAndGetDeviceTelemetry() = runTest {
        val h = createHarness()
        h.telemetryStore.record(sampleTelemetry("dev-1", 10_000L, levelPct = 80))
        h.telemetryStore.record(sampleTelemetry("dev-1", 15_000L, levelPct = 81))
        h.telemetryStore.record(sampleTelemetry("dev-1", 20_000L, levelPct = 82))

        // list_devices
        val listCall = json.parseToJsonElement(
            h.server.handleRawLine(
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"list_devices","arguments":{}}}""",
            )!!,
        ).jsonObject
        val devicesText = listCall["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        val devices = json.parseToJsonElement(devicesText).jsonArray
        assertEquals(1, devices.size)
        assertEquals("dev-1", devices[0].jsonObject["deviceId"]!!.jsonPrimitive.content)
        assertTrue(devices[0].jsonObject["online"]!!.jsonPrimitive.boolean)

        // get_device_telemetry windowSeconds=0 -> 最新一幀
        val latestCall = json.parseToJsonElement(
            h.server.handleRawLine(
                """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_device_telemetry","arguments":{"deviceId":"dev-1","windowSeconds":0}}}""",
            )!!,
        ).jsonObject
        val latestText = latestCall["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        val latestObj = json.parseToJsonElement(latestText).jsonObject
        assertEquals(82, latestObj["battery"]!!.jsonObject["levelPct"]!!.jsonPrimitive.int)

        // get_device_telemetry windowSeconds=6 -> 最近 6 秒（15_000 與 20_000）
        val windowCall = json.parseToJsonElement(
            h.server.handleRawLine(
                """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_device_telemetry","arguments":{"deviceId":"dev-1","windowSeconds":6}}}""",
            )!!,
        ).jsonObject
        val windowText = windowCall["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        val windowArr = json.parseToJsonElement(windowText).jsonArray
        assertEquals(2, windowArr.size)
    }

    @Test
    fun dangerousCommandBlockedBeforeReachingDevice() = runTest {
        val h = createHarness()
        val resp = json.parseToJsonElement(
            h.server.handleRawLine(
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"exec_shizuku_shell","arguments":{"deviceId":"dev-1","command":"rm -rf /"}}}""",
            )!!,
        ).jsonObject

        val error = resp["error"]?.jsonObject
        assertNotNull(error)
        assertEquals(EmbeddedMcpCoreBackend.ERR_SECURITY_BLOCKED, error["code"]!!.jsonPrimitive.int)
        assertTrue(h.sentFrames.isEmpty(), "危險命令不得送達裝置")
    }

    @Test
    fun offlineDeviceReturnsProtocolErrorWithDeviceListStatus() = runTest {
        val h = createHarness()
        h.deviceManager.markOffline("dev-1")

        val resp = json.parseToJsonElement(
            h.server.handleRawLine(
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"exec_shizuku_shell","arguments":{"deviceId":"dev-1","command":"echo hi"}}}""",
            )!!,
        ).jsonObject

        val error = resp["error"]?.jsonObject
        assertNotNull(error)
        assertEquals(EmbeddedMcpCoreBackend.ERR_DEVICE_OFFLINE, error["code"]!!.jsonPrimitive.int)
        val msg = error["message"]!!.jsonPrimitive.content
        assertTrue(msg.contains("線上裝置數：0"))
        assertTrue(msg.contains("dev-1"))
    }

    @Test
    fun aiClosedLoopInstallApkLaunchAndReadFatalLogcat() = runTest {
        val receivedCmds = mutableListOf<String>()
        val h = createHarness { raw, router, logcatBuffer ->
            val msg = EnvelopeCodec.decode(raw)
            if (msg is CmdRequest) {
                receivedCmds.add(msg.cmd)
                when (msg.cmd) {
                    CommandRegistry.APK_INSTALL -> {
                        router.onResult(
                            CmdResult(
                                msgId = "res-apk",
                                replyTo = msg.msgId,
                                deviceId = "dev-1",
                                ts = 100L,
                                cmd = msg.cmd,
                                ok = true,
                                exitCode = 0,
                                stdout = "Success",
                                data = EnvelopeCodec.json.encodeToJsonElement(
                                    ApkInstallResult(session = "s-42", message = "Success"),
                                ).jsonObject,
                            ),
                        )
                    }
                    CommandRegistry.SHELL_EXEC -> {
                        val cmdStr = msg.args["command"]!!.jsonPrimitive.content
                        router.onResult(
                            CmdResult(
                                msgId = "res-sh",
                                replyTo = msg.msgId,
                                deviceId = "dev-1",
                                ts = 101L,
                                cmd = msg.cmd,
                                ok = true,
                                exitCode = 0,
                                stdout = "Starting: Intent { cmp=$cmdStr }",
                                stderr = "",
                            ),
                        )
                    }
                    CommandRegistry.LOGCAT_SUBSCRIBE -> {
                        logcatBuffer.record(
                            EventLogcat(
                                msgId = "l1",
                                deviceId = "dev-1",
                                ts = 102L,
                                subscriptionId = "sub-1",
                                level = "I",
                                tag = "ActivityManager",
                                line = "Displayed com.demo/.MainActivity",
                            ),
                        )
                        logcatBuffer.record(
                            EventLogcat(
                                msgId = "l2",
                                deviceId = "dev-1",
                                ts = 103L,
                                subscriptionId = "sub-1",
                                level = "E",
                                tag = "AndroidRuntime",
                                line = "FATAL EXCEPTION: main NullPointerException",
                            ),
                        )
                        router.onResult(
                            CmdResult(
                                msgId = "res-sub",
                                replyTo = msg.msgId,
                                deviceId = "dev-1",
                                ts = 104L,
                                cmd = msg.cmd,
                                ok = true,
                                data = EnvelopeCodec.json.encodeToJsonElement(
                                    LogcatSubscribeResult(subscriptionId = "sub-1"),
                                ).jsonObject,
                            ),
                        )
                    }
                    CommandRegistry.LOGCAT_UNSUBSCRIBE -> {
                        router.onResult(
                            CmdResult(
                                msgId = "res-unsub",
                                replyTo = msg.msgId,
                                deviceId = "dev-1",
                                ts = 105L,
                                cmd = msg.cmd,
                                ok = true,
                            ),
                        )
                    }
                }
            }
        }

        // 建立臨時假 APK
        val tmpApk = File.createTempFile("demo-app", ".apk")
        try {
            tmpApk.writeBytes("PK\u0003\u0004fake-apk-payload".toByteArray())
            val escapedPath = tmpApk.absolutePath.replace("\\", "\\\\")

            // 1. 驗證 launchActivity 注入被拒
            val injectionResp = json.parseToJsonElement(
                h.server.handleRawLine(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"install_apk","arguments":{"deviceId":"dev-1","apkPath":"$escapedPath","launchActivity":"com.demo/.Main; id"}}}""",
                )!!,
            ).jsonObject
            assertEquals(EmbeddedMcpCoreBackend.ERR_INVALID_PARAMS, injectionResp["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

            // 2. install_apk + launchActivity
            val installResp = json.parseToJsonElement(
                h.server.handleRawLine(
                    """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"install_apk","arguments":{"deviceId":"dev-1","apkPath":"$escapedPath","grantPermissions":true,"launchActivity":"com.demo/.MainActivity"}}}""",
                )!!,
            ).jsonObject
            val installPayload = json.parseToJsonElement(
                installResp["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertTrue(installPayload["installed"]!!.jsonPrimitive.boolean)
            assertEquals("s-42", installPayload["session"]!!.jsonPrimitive.content)
            assertTrue(installPayload["launch"]!!.jsonObject["ok"]!!.jsonPrimitive.boolean)

            // 3. read_logcat 過濾 FATAL EXCEPTION，並驗證自動 subscribe + unsubscribe
            val logcatResp = json.parseToJsonElement(
                h.server.handleRawLine(
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"read_logcat","arguments":{"deviceId":"dev-1","filter":"FATAL EXCEPTION","lines":50}}}""",
                )!!,
            ).jsonObject
            val logs = json.parseToJsonElement(
                logcatResp["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(1, logs.size)
            assertTrue(logs[0].jsonObject["line"]!!.jsonPrimitive.content.contains("FATAL EXCEPTION"))
            assertTrue(CommandRegistry.LOGCAT_SUBSCRIBE in receivedCmds)
            assertTrue(CommandRegistry.LOGCAT_UNSUBSCRIBE in receivedCmds, "臨時訂閱結束後必須退訂釋放 agent 進程")
        } finally {
            tmpApk.delete()
        }
    }

    @Test
    fun dumpUiHierarchyXmlAndJsonFormats() = runTest {
        val sampleXml = """<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0"><node index="0" text="OK" clickable="true"/></hierarchy>"""
        val h = createHarness { raw, router, _ ->
            val msg = EnvelopeCodec.decode(raw)
            if (msg is CmdRequest && msg.cmd == CommandRegistry.UI_HIERARCHY) {
                val fmt = msg.args["format"]?.jsonPrimitive?.content ?: "xml"
                val data = if (fmt == "xml") {
                    UiHierarchyResult(format = "xml", xml = sampleXml)
                } else {
                    UiHierarchyResult(format = "json", json = UiHierarchyXmlParser.parseToJson(sampleXml))
                }
                router.onResult(
                    CmdResult(
                        msgId = "res-ui",
                        replyTo = msg.msgId,
                        deviceId = "dev-1",
                        ts = 200L,
                        cmd = msg.cmd,
                        ok = true,
                        data = EnvelopeCodec.json.encodeToJsonElement(data).jsonObject,
                    ),
                )
            }
        }

        // xml
        val xmlResp = json.parseToJsonElement(
            h.server.handleRawLine(
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"dump_ui_hierarchy","arguments":{"deviceId":"dev-1","format":"xml"}}}""",
            )!!,
        ).jsonObject
        val xmlPayload = json.parseToJsonElement(
            xmlResp["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        ).jsonObject
        assertEquals("xml", xmlPayload["format"]!!.jsonPrimitive.content)
        assertTrue(xmlPayload["xml"]!!.jsonPrimitive.content.contains("<hierarchy"))

        // json
        val jsonResp = json.parseToJsonElement(
            h.server.handleRawLine(
                """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"dump_ui_hierarchy","arguments":{"deviceId":"dev-1","format":"json"}}}""",
            )!!,
        ).jsonObject
        val jsonPayload = json.parseToJsonElement(
            jsonResp["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
        ).jsonObject
        assertEquals("json", jsonPayload["format"]!!.jsonPrimitive.content)
        val tree = jsonPayload["json"]!!.jsonObject
        assertEquals("hierarchy", tree["tag"]!!.jsonPrimitive.content)
        assertFalse(tree["children"]!!.jsonArray.isEmpty())
    }
}
