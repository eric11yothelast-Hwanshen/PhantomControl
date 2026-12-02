package pc.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.service.ShellResult
import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.ErrorCodes
import java.nio.file.Files
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StreamAssemblerTest {

    @Test
    fun reassemblesOutOfOrderChunksAndVerifiesSha256() {
        val dir = Files.createTempDirectory("pc-stream-test").toFile()
        try {
            val assembler = StreamAssembler(dir)
            val part0 = "HELLO_PART_0_".toByteArray()
            val part1 = "MIDDLE_PART_1_".toByteArray()
            val part2 = "TAIL_PART_2".toByteArray()
            val expected = part0 + part1 + part2
            val expectedSha = StreamAssembler.sha256Hex(expected)

            val enc = Base64.getEncoder()
            // 刻意亂序送入：seq 2 -> seq 0 -> seq 1
            assembler.onChunk(CmdChunk("c2", "d1", 1L, "stream-1", seq = 2, b64 = enc.encodeToString(part2)))
            assembler.onChunk(CmdChunk("c0", "d1", 2L, "stream-1", seq = 0, b64 = enc.encodeToString(part0)))
            assembler.onChunk(CmdChunk("c1", "d1", 3L, "stream-1", seq = 1, b64 = enc.encodeToString(part1)))

            val res = assembler.onChunkEnd(
                CmdChunkEnd(
                    msgId = "end-1",
                    deviceId = "d1",
                    ts = 4L,
                    streamId = "stream-1",
                    seq = 3,
                    b64 = "",
                    totalBytes = expected.size.toLong(),
                    checksum = expectedSha,
                ),
            )
            assertTrue(res.ready)
            val file = assertNotNull(res.file)
            assertTrue(file.exists())
            assertContentEquals(expected, file.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsMismatchedChecksumAndRefusesPmInstall() = runTest {
        val dir = Files.createTempDirectory("pc-stream-bad").toFile()
        try {
            val assembler = StreamAssembler(dir)
            val enc = Base64.getEncoder()
            assembler.onChunk(CmdChunk("c0", "d1", 1L, "bad-stream", seq = 0, b64 = enc.encodeToString("corrupt-apk".toByteArray())))
            val endRes = assembler.onChunkEnd(
                CmdChunkEnd("e0", "d1", 2L, "bad-stream", seq = 1, checksum = "00000000000000000000000000000000"),
            )
            assertFalse(endRes.ready)

            var pmCalled = false
            val executor = AgentCommandExecutor(
                execShell = { cmd, _ ->
                    if (cmd.startsWith("pm install")) pmCalled = true
                    ShellResult(0, "Success", "", false)
                },
                streamAssembler = assembler,
            )

            val installRes = executor.execute(
                CmdRequest(
                    msgId = "i1",
                    deviceId = "d1",
                    ts = 3L,
                    cmd = CommandRegistry.APK_INSTALL,
                    args = buildJsonObject {
                        put("streamId", "bad-stream")
                        put("fileName", "app.apk")
                    },
                ),
                "d1",
            )
            assertFalse(installRes.ok)
            assertEquals(ErrorCodes.PROTOCOL_VIOLATION, installRes.error?.code)
            assertFalse(pmCalled, "SHA-256 校驗失敗時絕不可執行 pm install")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun parsesPmInstallOutputsAndEnforcesTrimCachesAndWmSnapshotRestore() = runTest {
        assertEquals(true to "Success", StreamAssembler.parsePmInstallOutput("Success\n", "", 0))
        val (failOk, failMsg) = StreamAssembler.parsePmInstallOutput("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]\n", "", 1)
        assertFalse(failOk)
        assertTrue(failMsg.contains("INSTALL_FAILED_VERSION_DOWNGRADE"))

        val executed = mutableListOf<String>()
        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                executed += cmd
                when (cmd) {
                    "wm size" -> ShellResult(0, "Physical size: 1080x2400\n", "", false)
                    "wm density" -> ShellResult(0, "Physical density: 420\n", "", false)
                    "settings get system peak_refresh_rate" -> ShellResult(0, "120.0\n", "", false)
                    else -> ShellResult(0, "", "", false)
                }
            },
        )

        // clearCache 只允許 pm trim-caches，嚴禁 pm clear
        assertTrue(executor.execute(CmdRequest("c1", "d1", 1L, CommandRegistry.APP_CLEAR_CACHE), "d1").ok)
        assertTrue(executed.any { it.startsWith("pm trim-caches") })
        assertFalse(executed.any { it.contains("pm clear") })

        // display.set 設定＋還原
        assertTrue(
            executor.execute(
                CmdRequest(
                    "d1",
                    "dev",
                    2L,
                    CommandRegistry.DISPLAY_SET,
                    buildJsonObject {
                        put("size", "1920x1080")
                        put("density", 360)
                        put("refreshRate", 60.0)
                    },
                ),
                "dev",
            ).ok,
        )
        assertTrue("wm size 1920x1080" in executed)
        assertTrue("wm density 360" in executed)

        assertTrue(
            executor.execute(
                CmdRequest(
                    "d2",
                    "dev",
                    3L,
                    CommandRegistry.DISPLAY_SET,
                    buildJsonObject { put("restore", true) },
                ),
                "dev",
            ).ok,
        )
        assertTrue("wm size 1080x2400" in executed)
        assertTrue("wm density 420" in executed)
        assertFalse(executed.any { it.contains("reset") })
    }
}
