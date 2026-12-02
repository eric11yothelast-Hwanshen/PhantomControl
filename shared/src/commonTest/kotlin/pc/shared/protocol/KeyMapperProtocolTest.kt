package pc.shared.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeyMapperProtocolTest {

    @Test
    fun eventKeyPressedRoundTripsThroughEnvelopeCodec() {
        val original = EventKeyPressed(
            msgId = "k-1",
            deviceId = "dev-1",
            ts = 1_700_000_000_000L,
            keyCode = "KEYCODE_MEDIA_PLAY_PAUSE",
            comboId = "DOUBLE_CLICK",
            deviceTs = 1_700_000_000_001L,
        )
        val encoded = EnvelopeCodec.encode(original)
        val decoded = EnvelopeCodec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun safeKeyCodesAllowsSafeKeysAndBlocksPowerKey() {
        assertTrue(SafeKeyCodes.isAllowed("KEYCODE_VOLUME_UP"))
        assertTrue(SafeKeyCodes.isAllowed("KEYCODE_VOLUME_DOWN"))
        assertTrue(SafeKeyCodes.isAllowed("KEYCODE_BACK"))
        assertTrue(SafeKeyCodes.isAllowed("KEYCODE_HOME"))
        assertTrue(SafeKeyCodes.isAllowed("KEYCODE_MEDIA_PLAY_PAUSE"))
        assertEquals(24, SafeKeyCodes.resolveKeyCodeInt("KEYCODE_VOLUME_UP"))

        // 鐵律⑤：KEYCODE_POWER 預設禁用
        assertFalse(SafeKeyCodes.isAllowed("KEYCODE_POWER"))
        assertNull(SafeKeyCodes.resolveKeyCodeInt("KEYCODE_POWER"))
        assertFalse(SafeKeyCodes.isAllowed("26; rm -rf /"))
    }

    @Test
    fun keyMapperCommandsRegistered() {
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.KEYMAPPER_BIND))
        assertTrue(CommandRegistry.isRegistered(CommandRegistry.INPUT_KEY))
        assertTrue(CommandRegistry.VERSION >= 10)
    }
}
