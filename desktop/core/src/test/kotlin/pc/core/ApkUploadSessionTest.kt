package pc.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import pc.shared.protocol.CmdChunk
import pc.shared.protocol.CmdChunkEnd
import pc.shared.protocol.CmdRequest
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.DeviceInfo
import pc.shared.protocol.EnvelopeCodec
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ApkUploadSessionTest {

    @Test
    fun uploadsMultiChunkFileWithSha256AndDispatchesApkInstall() = runTest {
        val tempFile = Files.createTempFile("pc-test-apk", ".apk").toFile()
        try {
            // 寫入 600KB 假資料 -> 以 256KB 分塊應產生 3 個 cmd.chunk + 1 個 cmd.chunkEnd + 1 個 cmd.request(apk.install)
            val payload = ByteArray(600 * 1024) { idx -> (idx % 251).toByte() }
            tempFile.writeBytes(payload)
            val expectedSha = MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(it) }

            val dm = DeviceManager()
            val router = CommandRouter(dm)
            val chunks = mutableListOf<CmdChunk>()
            var chunkEnd: CmdChunkEnd? = null
            var installReq: CmdRequest? = null

            dm.register(
                DeviceSession(
                    deviceId = "dev-apk",
                    deviceInfo = DeviceInfo("Pixel 9", "Google", "15", 35, "1080x2400", false, 4700),
                    capabilities = listOf("installApk"),
                    sendText = { raw ->
                        when (val msg = EnvelopeCodec.decode(raw)) {
                            is CmdChunk -> chunks += msg
                            is CmdChunkEnd -> chunkEnd = msg
                            is CmdRequest -> {
                                installReq = msg
                                router.onResult(
                                    CmdResult(
                                        msgId = "res-install",
                                        replyTo = msg.msgId,
                                        deviceId = "dev-apk",
                                        ts = 100L,
                                        cmd = msg.cmd,
                                        ok = true,
                                        exitCode = 0,
                                        stdout = "Success\n",
                                        data = buildJsonObject {
                                            put("session", "Success")
                                            put("message", "Success")
                                        },
                                    ),
                                )
                            }
                            else -> Unit
                        }
                    },
                    lastPongMs = 1_000L,
                    status = DeviceStatus.ONLINE,
                ),
            )

            val progressLog = mutableListOf<ApkUploadProgress>()
            val uploader = ApkUploadSession(dm, router)
            val (res, parsed) = uploader.uploadAndInstall(
                deviceId = "dev-apk",
                apkFile = tempFile,
                onProgress = { progressLog += it },
            )

            assertTrue(res.ok)
            assertEquals("Success", parsed?.session)
            assertEquals(3, chunks.size)
            assertEquals(listOf(0, 1, 2), chunks.map { it.seq })
            val end = assertIs<CmdChunkEnd>(chunkEnd)
            assertEquals(expectedSha, end.checksum)
            assertEquals(payload.size.toLong(), end.totalBytes)
            assertEquals(CommandRegistry.APK_INSTALL, installReq?.cmd)
            assertTrue(progressLog.size >= 4)
        } finally {
            tempFile.delete()
        }
    }
}
