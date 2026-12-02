package pc.app

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/**
 * 桌面端品牌圖標常數與載入工具（視窗、關於頁、jpackage 與 Inno Setup 共用同一 ICO 檔）。
 */
object AppBranding {
    const val APP_ICON_RESOURCE_PATH: String = "icons/phantomcontrol.ico"

    /**
     * 從標準 ICO 容器中擷取最大解析度的內嵌 PNG 影格並轉為 [ImageBitmap]。
     */
    fun decodeLargestIcoFrame(icoBytes: ByteArray): ImageBitmap? {
        if (icoBytes.size < 6) return null
        val buf = ByteBuffer.wrap(icoBytes).order(ByteOrder.LITTLE_ENDIAN)
        val reserved = buf.short.toInt() and 0xFFFF
        val type = buf.short.toInt() and 0xFFFF
        val count = buf.short.toInt() and 0xFFFF
        if (reserved != 0 || type != 1 || count <= 0) return null

        var bestWidth = -1
        var bestOffset = -1
        var bestSize = -1

        for (i in 0 until count) {
            val entryPos = 6 + i * 16
            if (entryPos + 16 > icoBytes.size) break
            buf.position(entryPos)
            val rawW = buf.get().toInt() and 0xFF
            val width = if (rawW == 0) 256 else rawW
            buf.get() // height
            buf.get() // colorCount
            buf.get() // reserved
            buf.short // planes
            buf.short // bitCount
            val bytesInRes = buf.int
            val imageOffset = buf.int
            if (imageOffset >= 0 && bytesInRes > 0 && imageOffset + bytesInRes <= icoBytes.size) {
                if (width > bestWidth) {
                    bestWidth = width
                    bestOffset = imageOffset
                    bestSize = bytesInRes
                }
            }
        }

        if (bestOffset < 0 || bestSize <= 0) return null
        val frameBytes = icoBytes.copyOfRange(bestOffset, bestOffset + bestSize)
        val buffered = runCatching { ImageIO.read(ByteArrayInputStream(frameBytes)) }.getOrNull()
            ?: return null
        return buffered.toComposeImageBitmap()
    }

    fun loadAppIconBitmap(): ImageBitmap? {
        val stream = AppBranding::class.java.classLoader?.getResourceAsStream(APP_ICON_RESOURCE_PATH)
            ?: return null
        val bytes = stream.use { it.readBytes() }
        return decodeLargestIcoFrame(bytes)
    }

    fun loadAppIconPainter(): Painter? = loadAppIconBitmap()?.let { BitmapPainter(it) }
}
