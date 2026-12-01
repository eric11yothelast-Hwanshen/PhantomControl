package pc.agent

/**
 * Agent 裝置能力清單常數。
 * v1 僅宣告 shell 執行能力，後續階段再依協議擴充。
 */
object Capabilities {
    const val SHELL: String = "shell"

    val V1: List<String> = listOf(SHELL)
}
