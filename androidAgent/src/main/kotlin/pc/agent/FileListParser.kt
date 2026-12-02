package pc.agent

import pc.shared.protocol.FileEntry

/**
 * 純函數 `ls -la` 輸出解析器（支援 Android toybox 與 GNU ls 格式）：
 * 過濾 `total N`、`.`、`..`，解析權限、大小、修改時間與名稱（含符號連結目標裁切）。
 */
object FileListParser {

    // 支援格式一（toybox / ISO）：drwxrwx--x 4 u0_a123 ext_data_rw 4096 2026-11-30 14:22 files
    private val ISO_LINE_REGEX = Regex(
        """^([bcdlps-][rwxstST-]{9}[+.@]?)\s+\d+\s+\S+\s+\S+\s+(\d+)\s+(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2})\s+(.+)$""",
    )

    // 支援格式二（GNU / BSD 月份格式）：-rw-r--r-- 1 shell shell 1024 Nov 30 14:22 save.dat
    private val MONTH_LINE_REGEX = Regex(
        """^([bcdlps-][rwxstST-]{9}[+.@]?)\s+\d+\s+\S+\s+\S+\s+(\d+)\s+([A-Z][a-z]{2}\s+\d{1,2}\s+(?:\d{2}:\d{2}|\d{4}))\s+(.+)$""",
    )

    fun parseLsLa(output: String): List<FileEntry> {
        val entries = mutableListOf<FileEntry>()
        for (rawLine in output.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("total ")) continue

            val match = ISO_LINE_REGEX.matchEntire(line) ?: MONTH_LINE_REGEX.matchEntire(line) ?: continue
            val permissions = match.groupValues[1]
            val sizeBytes = match.groupValues[2].toLongOrNull() ?: 0L
            val modifiedTime = match.groupValues[3]
            val rawName = match.groupValues[4].trim()
            val name = if (permissions.startsWith("l") && rawName.contains(" -> ")) {
                rawName.substringBefore(" -> ")
            } else {
                rawName
            }
            if (name == "." || name == "..") continue
            entries.add(
                FileEntry(
                    name = name,
                    sizeBytes = sizeBytes,
                    isDirectory = permissions.startsWith("d"),
                    modifiedTime = modifiedTime,
                    permissions = permissions,
                ),
            )
        }
        return entries.sortedWith(compareByDescending<FileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    /**
     * 組裝結構化刪除指令（鐵律③：僅 `rm` 或 `rm -r`，嚴禁出現 `rm -rf`）。
     */
    fun buildDeleteCommand(safePath: String, isDirectory: Boolean): String =
        if (isDirectory) "rm -r '$safePath'" else "rm '$safePath'"
}
