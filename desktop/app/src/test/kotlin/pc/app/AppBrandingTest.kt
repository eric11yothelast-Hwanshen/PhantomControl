package pc.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AppBrandingTest {

    @Test
    fun loadsBundledIcoLargestFrame() {
        val bitmap = AppBranding.loadAppIconBitmap()
        assertNotNull(bitmap, "Expected bundled icons/phantomcontrol.ico to decode")
        assertEquals(256, bitmap.width)
        assertEquals(256, bitmap.height)
    }

    @Test
    fun rejectsMalformedIcoBytesGracefully() {
        assertNull(AppBranding.decodeLargestIcoFrame(ByteArray(0)))
        assertNull(AppBranding.decodeLargestIcoFrame(byteArrayOf(1, 2, 3, 4, 5, 6)))
    }
}
