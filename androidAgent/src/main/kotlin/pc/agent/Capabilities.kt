package pc.agent

/**
 * Agent 裝置能力清單常數。
 */
object Capabilities {
    const val SHELL: String = "shell"
    const val TELEMETRY: String = "telemetry"
    const val APPOPS: String = "appops"
    const val INSTALL_APK: String = "installApk"
    const val DISPLAY: String = "display"
    const val CLIPBOARD_LISTENER: String = "clipboardListener"
    const val GRAYSCALE: String = "grayscale"
    const val LOGCAT: String = "logcat"
    const val APP_MANAGEMENT: String = "appManagement"

    val V1: List<String> = listOf(SHELL)

    val V2: List<String> = listOf(
        SHELL,
        TELEMETRY,
        APPOPS,
        INSTALL_APK,
        DISPLAY,
        CLIPBOARD_LISTENER,
        GRAYSCALE,
        LOGCAT,
        APP_MANAGEMENT,
    )
}
