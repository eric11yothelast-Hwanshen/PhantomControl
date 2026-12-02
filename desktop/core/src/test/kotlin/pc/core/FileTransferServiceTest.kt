package pc.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.FilesGetResult
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileTransferServiceTest {

    private fun sampleDeviceInfo() = DeviceInfo("Pixel", "Google", "15", 35, "1080x2400", false, 4700)

    @Test
    fun downloadAssemblerReassemblesOutOfOrderChunksAndVerifiesSha256() {
        val assembler = FileDownloadAssembler()
        val part0 = "FIRST-CHUNK-".toByteArray()
        val part1 = "SECOND-CHUNK".toByteArray()
        val full = part0 + part1
        val sha = MessageDigest.getInstance("SHA-256").digest(full).joinToString("") { "%02x".format(it) }
        val enc = Base64.getEncoder()

        // 亂序送入：先 seq=1 再 seq=0
        assembler.onChunk(CmdChunk("m1", "d1", 1L, "s1", 1, enc.encodeToString(part1), full.size.toLong()))
        assembler.onChunk(CmdChunk("m0", "d1", 2L, "s1", 0, enc.encodeToString(part0), full.size.toLong()))
        val endRes = assembler.onChunkEnd(CmdChunkEnd("m2", "d1", 3L, "s1", 2, "", full.size.toLong(), sha))

        assertTrue(endRes.ready)
        assertContentEquals(full, endRes.bytes)
        assertEquals(sha, endRes.sha256)

        // 校驗失敗測試
        assembler.onChunk(CmdChunk("m3", "d1", 4L, "s2", 0, enc.encodeToString(part0), part0.size.toLong()))
        val badRes = assembler.onChunkEnd(CmdChunkEnd("m4", "d1", 5L, "s2", 1, "", part0.size.toLong(), "deadbeef"))
        assertFalse(badRes.ready)
    }

    @Test
    fun desktopServiceRejectsTraversalAndCompletesDownload() = runTest {
        val dm = DeviceManager()
        val router = CommandRouter(dm)
        val assembler = FileDownloadAssembler()
        val service = FileTransferService(dm, router, assembler, logger = {})

        val payload = "obb-asset-content".toByteArray()
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val enc = Base64.getEncoder()

        dm.register(
            DeviceSession(
                deviceId = "d1",
                deviceInfo = sampleDeviceInfo(),
                capabilities = listOf("shell"),
                sendText = { raw ->
                    val msg = EnvelopeCodec.decode(raw)
                    if (msg is CmdRequest && msg.cmd == CommandRegistry.FILES_GET) {
                        assembler.onChunk(CmdChunk("c1", "d1", 1L, "dl-1", 0, enc.encodeToString(payload), payload.size.toLong()))
                        assembler.onChunkEnd(CmdChunkEnd("c2", "d1", 2L, "dl-1", 1, "", payload.size.toLong(), sha))
                        router.onResult(
                            CmdResult(
                                msgId = "r1",
                                replyTo = msg.msgId,
                                deviceId = "d1",
                                ts = 3L,
                                cmd = msg.cmd,
                                ok = true,
                                data = EnvelopeCodec.json.encodeToJsonElement(
                                    FilesGetResult("dl-1", payload.size.toLong(), sha),
                                ).jsonObject,
                            ),
                        )
                    }
                },
                lastPongMs = 1L,
            ),
        )

        // 1. 桌面側攔截越界路徑
        val (badList, _) = service.list("d1", "/sdcard/Android/data.evil/x")
        assertFalse(badList.ok)
        assertEquals(ErrorCodes.PROTOCOL_VIOLATION, badList.error?.code)

        // 2. 正常下載並寫入本機暫存檔
        val tmp = File.createTempFile("pc-dl", ".bin")
        try {
            val (res, data) = service.download("d1", "/sdcard/Android/obb/com.game/main.obb", tmp)
            assertTrue(res.ok)
            assertEquals(sha, data?.checksum)
            assertContentEquals(payload, tmp.readBytes())
        } finally {
            tmp.delete()
        }
    }
}
