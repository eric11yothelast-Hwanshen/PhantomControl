package pc.app

import com.sun.jna.platform.win32.BaseTSD
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Windows 全域熱鍵與媒體鍵模擬管理器（使用既有 JNA 依賴，非 Windows 平台安全降級為 no-op）：
 * - `RegisterHotKey` / `UnregisterHotKey` 註冊全域熱鍵
 * - `SendInput` 送出 Windows 媒體虛擬鍵碼（播放暫停／下一首／上一首）
 */
class WindowsHotkeyManager(
    private val isWindows: Boolean = System.getProperty("os.name").orEmpty().contains("Windows", ignoreCase = true),
) {
    private val running = AtomicBoolean(false)
    private val nextId = AtomicInteger(100)
    private val idToLabel = ConcurrentHashMap<Int, String>()
    private var workerThread: Thread? = null

    fun start(
        hotkeys: Map<String, Pair<Int, Int>>,
        onTriggered: (label: String) -> Unit,
    ) {
        if (!isWindows || !running.compareAndSet(false, true)) return
        workerThread = Thread {
            val user32 = User32.INSTANCE
            try {
                for ((label, spec) in hotkeys) {
                    val id = nextId.getAndIncrement()
                    if (user32.RegisterHotKey(null, id, spec.first, spec.second)) {
                        idToLabel[id] = label
                    }
                }
                val msg = WinUser.MSG()
                while (running.get()) {
                    if (user32.PeekMessage(msg, null, 0, 0, 1)) {
                        if (msg.message == WinUser.WM_HOTKEY) {
                            val id = msg.wParam.toInt()
                            idToLabel[id]?.let(onTriggered)
                        }
                    } else {
                        Thread.sleep(30)
                    }
                }
            } catch (_: InterruptedException) {
                // 正常結束
            } finally {
                for (id in idToLabel.keys) {
                    runCatching { user32.UnregisterHotKey(null, id) }
                }
                idToLabel.clear()
            }
        }.apply {
            name = "pc-win-hotkey"
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        workerThread?.interrupt()
        workerThread = null
    }

    /**
     * 透過 JNA `SendInput` 模擬 Windows 媒體虛擬鍵（`MEDIA_PLAY_PAUSE` / `MEDIA_NEXT` / `MEDIA_PREVIOUS`）。
     */
    fun sendMediaKey(actionName: String): Boolean {
        if (!isWindows) return false
        val vk = when (actionName.trim().uppercase()) {
            "MEDIA_PLAY_PAUSE" -> VK_MEDIA_PLAY_PAUSE
            "MEDIA_NEXT" -> VK_MEDIA_NEXT_TRACK
            "MEDIA_PREVIOUS" -> VK_MEDIA_PREV_TRACK
            else -> return false
        }
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            val inputs = WinUser.INPUT().toArray(2) as Array<WinUser.INPUT>
            // Key Down
            inputs[0].type = WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong())
            inputs[0].input.setType("ki")
            inputs[0].input.ki.wVk = WinDef.WORD(vk.toLong())
            inputs[0].input.ki.dwFlags = WinDef.DWORD(0)
            inputs[0].input.ki.dwExtraInfo = BaseTSD.ULONG_PTR(0)
            // Key Up
            inputs[1].type = WinDef.DWORD(WinUser.INPUT.INPUT_KEYBOARD.toLong())
            inputs[1].input.setType("ki")
            inputs[1].input.ki.wVk = WinDef.WORD(vk.toLong())
            inputs[1].input.ki.dwFlags = WinDef.DWORD(WinUser.KEYBDINPUT.KEYEVENTF_KEYUP.toLong())
            inputs[1].input.ki.dwExtraInfo = BaseTSD.ULONG_PTR(0)
            User32.INSTANCE.SendInput(WinDef.DWORD(2), inputs, inputs[0].size()).toInt() == 2
        }.getOrDefault(false)
    }

    companion object {
        const val MOD_ALT: Int = 0x0001
        const val MOD_CONTROL: Int = 0x0002
        const val VK_UP: Int = 0x26
        const val VK_DOWN: Int = 0x28
        const val VK_LEFT: Int = 0x25
        const val VK_MEDIA_NEXT_TRACK: Int = 0xB0
        const val VK_MEDIA_PREV_TRACK: Int = 0xB1
        const val VK_MEDIA_PLAY_PAUSE: Int = 0xB3

        val DEFAULT_HOTKEYS: Map<String, Pair<Int, Int>> = mapOf(
            "CTRL+ALT+UP" to ((MOD_CONTROL or MOD_ALT) to VK_UP),
            "CTRL+ALT+DOWN" to ((MOD_CONTROL or MOD_ALT) to VK_DOWN),
            "CTRL+ALT+LEFT" to ((MOD_CONTROL or MOD_ALT) to VK_LEFT),
        )
    }
}
