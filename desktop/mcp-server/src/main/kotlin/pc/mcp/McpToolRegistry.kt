package pc.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * MCP 工具清單定義（逐字對齊 `docs/MCP_TOOLS.md`）。
 */
object McpToolRegistry {
    const val TOOL_LIST_DEVICES = "list_devices"
    const val TOOL_GET_DEVICE_TELEMETRY = "get_device_telemetry"
    const val TOOL_INSTALL_APK = "install_apk"
    const val TOOL_EXEC_SHIZUKU_SHELL = "exec_shizuku_shell"
    const val TOOL_READ_LOGCAT = "read_logcat"
    const val TOOL_DUMP_UI_HIERARCHY = "dump_ui_hierarchy"

    fun listToolsJson(): JsonArray = buildJsonArray {
        add(
            buildJsonObject {
                put("name", TOOL_LIST_DEVICES)
                put("description", "列出所有已註冊的 Android 裝置與線上狀態")
                put(
                    "inputSchema",
                    buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {})
                    },
                )
            },
        )
        add(
            buildJsonObject {
                put("name", TOOL_GET_DEVICE_TELEMETRY)
                put("description", "讀取裝置即時遙測（CPU 各核心頻率、電池、RAM、網路）；windowSeconds=0 表僅最新一幀")
                put(
                    "inputSchema",
                    buildJsonObject {
                        put("type", "object")
                        put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("deviceId")) })
                        put(
                            "properties",
                            buildJsonObject {
                                put("deviceId", buildJsonObject { put("type", "string") })
                                put(
                                    "windowSeconds",
                                    buildJsonObject {
                                        put("type", "integer")
                                        put("default", 0)
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
        add(
            buildJsonObject {
                put("name", TOOL_INSTALL_APK)
                put("description", "將本機 APK 靜默安裝到指定裝置（經 cmd.chunk 分塊推送 + pm install）")
                put(
                    "inputSchema",
                    buildJsonObject {
                        put("type", "object")
                        put(
                            "required",
                            buildJsonArray {
                                add(kotlinx.serialization.json.JsonPrimitive("deviceId"))
                                add(kotlinx.serialization.json.JsonPrimitive("apkPath"))
                            },
                        )
                        put(
                            "properties",
                            buildJsonObject {
                                put("deviceId", buildJsonObject { put("type", "string") })
                                put(
                                    "apkPath",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "Windows 本機絕對路徑")
                                    },
                                )
                                put(
                                    "grantPermissions",
                                    buildJsonObject {
                                        put("type", "boolean")
                                        put("default", true)
                                    },
                                )
                                put(
                                    "launchActivity",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "安裝後啟動，如 com.pkg/.MainActivity")
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
        add(
            buildJsonObject {
                put("name", TOOL_EXEC_SHIZUKU_SHELL)
                put("description", "以 Shizuku（UID 2000）權限在裝置端執行 shell 指令")
                put(
                    "inputSchema",
                    buildJsonObject {
                        put("type", "object")
                        put(
                            "required",
                            buildJsonArray {
                                add(kotlinx.serialization.json.JsonPrimitive("deviceId"))
                                add(kotlinx.serialization.json.JsonPrimitive("command"))
                            },
                        )
                        put(
                            "properties",
                            buildJsonObject {
                                put("deviceId", buildJsonObject { put("type", "string") })
                                put("command", buildJsonObject { put("type", "string") })
                                put(
                                    "timeoutMs",
                                    buildJsonObject {
                                        put("type", "integer")
                                        put("default", 15000)
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
        add(
            buildJsonObject {
                put("name", TOOL_READ_LOGCAT)
                put("description", "讀取裝置 logcat 環形緩衝（預設最近 200 行，可過濾 Crash/Exception）")
                put(
                    "inputSchema",
                    buildJsonObject {
                        put("type", "object")
                        put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("deviceId")) })
                        put(
                            "properties",
                            buildJsonObject {
                                put("deviceId", buildJsonObject { put("type", "string") })
                                put(
                                    "filter",
                                    buildJsonObject {
                                        put("type", "string")
                                        put("description", "關鍵字過濾，如 FATAL EXCEPTION")
                                    },
                                )
                                put(
                                    "lines",
                                    buildJsonObject {
                                        put("type", "integer")
                                        put("default", 200)
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
        add(
            buildJsonObject {
                put("name", TOOL_DUMP_UI_HIERARCHY)
                put("description", "取得裝置當前畫面 UI 節點樹（uiautomator dump）")
                put(
                    "inputSchema",
                    buildJsonObject {
                        put("type", "object")
                        put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("deviceId")) })
                        put(
                            "properties",
                            buildJsonObject {
                                put("deviceId", buildJsonObject { put("type", "string") })
                                put(
                                    "format",
                                    buildJsonObject {
                                        put("type", "string")
                                        put(
                                            "enum",
                                            buildJsonArray {
                                                add(kotlinx.serialization.json.JsonPrimitive("xml"))
                                                add(kotlinx.serialization.json.JsonPrimitive("json"))
                                            },
                                        )
                                        put("default", "xml")
                                    },
                                )
                            },
                        )
                    },
                )
            },
        )
    }

    fun asJsonObject(): JsonObject = buildJsonObject {
        put("tools", listToolsJson())
    }
}
