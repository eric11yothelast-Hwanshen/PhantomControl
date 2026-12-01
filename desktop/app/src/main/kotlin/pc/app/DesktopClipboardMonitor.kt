package pc.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pc.core.ClipboardSyncService
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

/**
 * 桌面系統剪貼簿讀寫薄封裝（使用 `java.awt.datatransfer`，每 500ms 輪詢文字 hash 變化）。
 */
class DesktopClipboardMonitor(
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
) {
    private var job: Job? = null

    @Volatile
    private var lastHash: String? = null

    fun readTextOrNull(): String? = runCatching {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
            clipboard.getData(DataFlavor.stringFlavor) as? String
        } else {
            null
        }
    }.getOrNull()

    fun writeText(text: String) {
        lastHash = ClipboardSyncService.sha256(text)
        runCatching {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            clipboard.setContents(StringSelection(text), null)
        }
    }

    fun start(
        scope: CoroutineScope,
        isEnabled: () -> Boolean,
        onChanged: suspend (String) -> Unit,
    ) {
        stop()
        lastHash = readTextOrNull()?.let(ClipboardSyncService::sha256)
        job = scope.launch {
            while (isActive) {
                if (isEnabled()) {
                    val text = readTextOrNull()
                    if (text != null) {
                        val hash = ClipboardSyncService.sha256(text)
                        if (hash != lastHash) {
                            lastHash = hash
                            runCatching { onChanged(text) }
                        }
                    }
                }
                delay(pollIntervalMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        const val DEFAULT_POLL_INTERVAL_MS: Long = 500L
    }
}
