package pc.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import pc.service.ShellResult
import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.FilesDeleteResult
import pc.shared.protocol.FilesGetResult
import pc.shared.protocol.FilesListResult
import pc.shared.protocol.PcMessage
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileManagerAgentTest {

    @Test
    fun parsesToyboxAndGnuLsLaFixtures() {
        val fixture = """
            total 16
            drwxrwx--x 4 u0_a123 ext_data_rw 4096 2026-11-30 14:22 .
            drwxrwx--x 8 u0_a123 ext_data_rw 4096 2026-11-30 14:20 ..
            drwxrwx--x 2 u0_a123 ext_data_rw 4096 2026-11-30 14:22 files
            -rw-rw---- 1 u0_a123 ext_data_rw 12345 2026-11-30 14:25 save.bin
            -rw-r--r-- 1 shell shell 512 Nov 30 09:15 readme.txt
            lrwxrwxrwx 1 shell shell 18 Nov 30 09:16 latest -> save.bin
        """.trimIndent()

        val entries = FileListParser.parseLsLa(fixture)
        assertEquals(4, entries.size)
        assertEquals("files", entries[0].name)
        assertTrue(entries[0].isDirectory)
        assertEquals(4096L, entries[0].sizeBytes)

        val save = entries.first { it.name == "save.bin" }
        assertFalse(save.isDirectory)
        assertEquals(12345L, save.sizeBytes)
        assertEquals("2026-11-30 14:25", save.modifiedTime)

        val readme = entries.first { it.name == "readme.txt" }
        assertEquals(512L, readme.sizeBytes)
        assertEquals("Nov 30 09:15", readme.modifiedTime)

        val link = entries.first { it.name == "latest" }
        assertEquals("latest", link.name)
    }

    @Test
    fun rejectsTraversalSpoofingAndSymlinkEscapeAndLogs() = runTest {
        val logs = mutableListOf<String>()
        val commands = mutableListOf<String>()
        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                commands += cmd
                ShellResult(0, "", "", false)
            },
            resolveCanonicalPath = { p ->
                if (p.endsWith("evil_link")) "/etc/passwd" else p
            },
            logger = { logs += it },
        )

        val badPaths = listOf(
            "../etc/passwd",
            "/sdcard/Android/data/../..",
            "/sdcard/Android/data.evil/secret.txt",
            "/sdcard/Android/data/com.app/evil_link",
        )
        for (p in badPaths) {
            val res = executor.execute(
                CmdRequest("1", "d1", 1L, CommandRegistry.FILES_LIST, buildJsonObject { put("path", p) }),
                "d1",
            )
            assertFalse(res.ok, "預期拒絕：$p")
            assertEquals(ErrorCodes.PROTOCOL_VIOLATION, res.error?.code)
        }
        assertTrue(commands.isEmpty(), "越界路徑不得觸發任何 shell 指令")
        assertEquals(badPaths.size, logs.size)
    }

    @Test
    fun filesGetStreamsChunksWithSha256AndFilesPutRejectsBadChecksum() = runTest {
        val payload = "hello-android-data-file".toByteArray()
        val b64 = Base64.getEncoder().encodeToString(payload)
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val sentFrames = mutableListOf<PcMessage>()
        val tmpDir = File(System.getProperty("java.io.tmpdir"), "pc-files-test-${System.nanoTime()}").apply { mkdirs() }
        val assembler = StreamAssembler(baseDir = tmpDir)

        try {
            val executed = mutableListOf<String>()
            val executor = AgentCommandExecutor(
                execShell = { cmd, _ ->
                    executed += cmd
                    when {
                        cmd.startsWith("wc -c") -> ShellResult(0, "${payload.size}\n", "", false)
                        cmd.startsWith("dd if=") -> ShellResult(0, b64, "", false)
                        else -> ShellResult(0, "", "", false)
                    }
                },
                streamAssembler = assembler,
                sendFrame = { sentFrames += it },
                resolveCanonicalPath = { it },
            )

            // files.get
            val getRes = executor.execute(
                CmdRequest("2", "d1", 2L, CommandRegistry.FILES_GET, buildJsonObject { put("path", "/sdcard/Android/data/com.app/a.txt") }),
                "d1",
            )
            assertTrue(getRes.ok)
            val parsed = EnvelopeCodec.json.decodeFromJsonElement<FilesGetResult>(getRes.data!!)
            assertEquals(expectedSha, parsed.checksum)
            assertEquals(payload.size.toLong(), parsed.totalBytes)
            assertEquals(1, sentFrames.filterIsInstance<CmdChunk>().size)
            assertEquals(1, sentFrames.filterIsInstance<CmdChunkEnd>().size)

            // files.put 校驗失敗拒寫
            assembler.onChunk(CmdChunk("c1", "d1", 1L, "bad-stream", 0, b64, payload.size.toLong()))
            assembler.onChunkEnd(CmdChunkEnd("c2", "d1", 2L, "bad-stream", 1, "", payload.size.toLong(), "0000badchecksum"))
            val putRes = executor.execute(
                CmdRequest(
                    "3",
                    "d1",
                    3L,
                    CommandRegistry.FILES_PUT,
                    buildJsonObject {
                        put("streamId", "bad-stream")
                        put("path", "/sdcard/Android/data/com.app/b.txt")
                    },
                ),
                "d1",
            )
            assertFalse(putRes.ok)
            assertEquals(ErrorCodes.PROTOCOL_VIOLATION, putRes.error?.code)
            assertFalse(executed.any { it.startsWith("cp ") }, "校驗失敗不得寫入目標檔案")
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun filesDeletePreviewsThenDeletesWithoutEverUsingRmRf() = runTest {
        val executed = mutableListOf<String>()
        val executor = AgentCommandExecutor(
            execShell = { cmd, _ ->
                executed += cmd
                when {
                    cmd.startsWith("ls -ld ") -> ShellResult(0, "drwxrwx--x 2 u0_a1 ext 4096 2026-11-30 10:00 cache\n", "", false)
                    cmd.startsWith("ls -1 ") -> ShellResult(0, "a.tmp\nb.tmp\n", "", false)
                    else -> ShellResult(0, "", "", false)
                }
            },
            resolveCanonicalPath = { it },
        )

        val target = "/sdcard/Android/data/com.app/cache"

        // 1. 預覽模式（confirm = false）
        val previewRes = executor.execute(
            CmdRequest("4", "d1", 4L, CommandRegistry.FILES_DELETE, buildJsonObject { put("path", target); put("confirm", false) }),
            "d1",
        )
        assertTrue(previewRes.ok)
        val preview = EnvelopeCodec.json.decodeFromJsonElement<FilesDeleteResult>(previewRes.data!!)
        assertFalse(preview.deleted)
        assertTrue(preview.items.contains("$target/a.tmp"))
        assertFalse(executed.any { it.startsWith("rm ") })

        // 2. 確認刪除（confirm = true）
        val delRes = executor.execute(
            CmdRequest("5", "d1", 5L, CommandRegistry.FILES_DELETE, buildJsonObject { put("path", target); put("confirm", true) }),
            "d1",
        )
        assertTrue(delRes.ok)
        val deleted = EnvelopeCodec.json.decodeFromJsonElement<FilesDeleteResult>(delRes.data!!)
        assertTrue(deleted.deleted)
        assertTrue(executed.any { it == "rm -r '$target'" })
        assertFalse(executed.any { it.contains("rm -rf") }, "files.delete 嚴禁出現 rm -rf")

        // 驗證純檔案命令也不含 rm -rf
        val fileCmd = FileListParser.buildDeleteCommand("/sdcard/Android/data/com.app/a.txt", isDirectory = false)
        assertEquals("rm '/sdcard/Android/data/com.app/a.txt'", fileCmd)
        assertFalse(fileCmd.contains("rm -rf"))
    }
}
