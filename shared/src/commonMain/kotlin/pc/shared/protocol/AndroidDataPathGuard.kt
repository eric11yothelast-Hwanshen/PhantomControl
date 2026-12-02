package pc.shared.protocol

/**
 * `/sdcard/Android/data/` 與 `/sdcard/Android/obb/` 路徑硬限制守衛（鐵律④，防路徑穿越）：
 * - 純 Kotlin 實作（commonMain 可編譯），桌面與 Android 兩端共用，達成縱深防禦。
 * - 先檢查原始路徑不可為空、不可為相對路徑、不可含 `..`、空字元或 shell 特殊字元，再正規化並驗證前綴。
 * - 嚴防前綴偽造（如 `/sdcard/Android/data.evil/`）。
 */
object AndroidDataPathGuard {
    const val DATA_ROOT: String = "/sdcard/Android/data"
    const val OBB_ROOT: String = "/sdcard/Android/obb"

    val ALLOWED_ROOTS: List<String> = listOf(DATA_ROOT, OBB_ROOT)

    private val FORBIDDEN_CHARS = charArrayOf('\u0000', '\n', '\r', '\'', '"', '`', '$', ';', '&', '|')

    data class ValidationResult(
        val allowed: Boolean,
        val normalizedPath: String? = null,
        val reason: String? = null,
    )

    /**
     * 驗證原始路徑（並可選擇性傳入作業系統 `canonicalPath` 以阻擋符號連結越界）。
     */
    fun validate(
        rawPath: String,
        canonicalPath: String? = null,
        forbidRootItself: Boolean = false,
    ): ValidationResult {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            return ValidationResult(false, reason = "路徑不得為空")
        }
        if (!trimmed.startsWith("/")) {
            return ValidationResult(false, reason = "僅允許絕對路徑：$rawPath")
        }
        if (trimmed.any { it in FORBIDDEN_CHARS }) {
            return ValidationResult(false, reason = "路徑包含不安全字元：$rawPath")
        }
        val segments = trimmed.split('/')
        if (segments.any { it == ".." }) {
            return ValidationResult(false, reason = "禁止路徑穿越（..）：$rawPath")
        }

        val normalized = normalizePosixPath(trimmed)
        if (!isWithinAllowedPrefix(normalized)) {
            return ValidationResult(
                false,
                reason = "路徑超出允許範圍（僅限 $DATA_ROOT/ 與 $OBB_ROOT/）：$normalized",
            )
        }
        if (forbidRootItself && normalized in ALLOWED_ROOTS) {
            return ValidationResult(false, reason = "禁止直接刪除根目錄：$normalized")
        }

        if (canonicalPath != null) {
            val normalizedCanonical = normalizePosixPath(canonicalPath.trim())
            if (!isWithinAllowedPrefix(normalizedCanonical)) {
                return ValidationResult(
                    false,
                    reason = "符號連結或正規化後路徑越界：$normalizedCanonical",
                )
            }
            if (forbidRootItself && normalizedCanonical in ALLOWED_ROOTS) {
                return ValidationResult(false, reason = "禁止直接刪除根目錄：$normalizedCanonical")
            }
            return ValidationResult(true, normalizedPath = normalizedCanonical)
        }

        return ValidationResult(true, normalizedPath = normalized)
    }

    /**
     * 檢查正規化路徑是否嚴格位於允許前綴內（等於根目錄或以 `<root>/` 開頭，防止 `data.evil` 偽造）。
     */
    fun isWithinAllowedPrefix(normalizedPath: String): Boolean {
        val clean = normalizedPath.trimEnd('/')
        return ALLOWED_ROOTS.any { root ->
            clean == root || clean.startsWith("$root/")
        }
    }

    fun normalizePosixPath(path: String): String {
        val parts = ArrayDeque<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> continue
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(segment)
            }
        }
        return if (parts.isEmpty()) "/" else "/" + parts.joinToString("/")
    }
}
