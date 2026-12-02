package pc.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.CmdErrorDetail
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ErrorCodes
import pc.shared.protocol.EventKeyPressed
import pc.shared.protocol.InputKeyArgs
import pc.shared.protocol.SafeKeyCodes
import java.io.File
import java.util.UUID

/**
 * 綁定方向。
 */
@Serializable
enum class KeyBindingDirection {
    PHONE_TO_PC,
    PC_TO_PHONE,
}

/**
 * 動作類型。
 */
@Serializable
enum class KeyActionType {
    /** 遠端控制手機按鍵（安全白名單內） */
    PHONE_KEY,
    /** 執行 `~/.phantomcontrol/actions/<alias>.ps1` 白名單腳本 */
    PS1_ALIAS,
    /** Windows 內建媒體控制（MEDIA_PLAY_PAUSE / MEDIA_NEXT / MEDIA_PREVIOUS） */
    PC_MEDIA,
    /** Windows 系統休眠（固定 rundll32 指令） */
    PC_SLEEP,
}

/**
 * 單筆跨端按鍵巨集綁定。
 */
@Serializable
data class KeyBinding(
    val id: String = UUID.randomUUID().toString(),
    val direction: KeyBindingDirection,
    val trigger: String,
    val actionType: KeyActionType,
    val actionValue: String,
    val targetDeviceId: String? = null,
    val enabled: Boolean = true,
)

@Serializable
data class KeyMapperConfig(
    val bindings: List<KeyBinding> = emptyList(),
)

/**
 * KeyMapper 綁定設定持久化（`~/.phantomcontrol/keymapper.json`）。
 */
class KeyMapperConfigStore(
    private val configFile: File = File(File(System.getProperty("user.home"), ".phantomcontrol"), "keymapper.json"),
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    fun loadOrCreate(): KeyMapperConfig {
        if (!configFile.isFile) {
            val defaultConfig = KeyMapperConfig(
                bindings = listOf(
                    KeyBinding(
                        id = "default-media-double",
                        direction = KeyBindingDirection.PHONE_TO_PC,
                        trigger = "KEYCODE_MEDIA_PLAY_PAUSE:DOUBLE_CLICK",
                        actionType = KeyActionType.PC_MEDIA,
                        actionValue = "MEDIA_NEXT",
                    ),
                    KeyBinding(
                        id = "default-vol-combo-sleep",
                        direction = KeyBindingDirection.PHONE_TO_PC,
                        trigger = "VOLUME_COMBO:VOLUME_UP_DOWN",
                        actionType = KeyActionType.PC_SLEEP,
                        actionValue = "SLEEP",
                    ),
                ),
            )
            save(defaultConfig)
            return defaultConfig
        }
        return runCatching {
            json.decodeFromString(KeyMapperConfig.serializer(), configFile.readText())
        }.getOrDefault(KeyMapperConfig())
    }

    fun save(config: KeyMapperConfig) {
        configFile.parentFile?.mkdirs()
        configFile.writeText(json.encodeToString(KeyMapperConfig.serializer(), config))
    }
}

/**
 * PowerShell 動作庫白名單（鐵律⑤）：
 * - 僅允許列舉並執行 `~/.phantomcontrol/actions/` 目錄內之 `.ps1` 別名腳本
 * - 嚴禁任意命令字串、絕對路徑、路徑分隔符或 `..` 穿越
 */
class PowerShellActionWhitelist(
    val actionsDir: File = File(File(System.getProperty("user.home"), ".phantomcontrol"), "actions"),
) {
    fun listAliases(): List<String> {
        if (!actionsDir.isDirectory) return emptyList()
        return actionsDir.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(".ps1", ignoreCase = true) }
            .map { it.name.removeSuffix(".ps1") }
            .filter { ALIAS_REGEX.matches(it) }
            .sorted()
    }

    /**
     * 依別名解析白名單腳本檔案；任何路徑穿越、絕對路徑或不存在檔案一律回傳 null。
     */
    fun resolveScript(alias: String): File? {
        val trimmed = alias.trim()
        if (!ALIAS_REGEX.matches(trimmed)) return null
        if (!actionsDir.isDirectory) return null

        val canonicalRoot = runCatching { actionsDir.canonicalFile }.getOrNull() ?: return null
        val candidate = File(canonicalRoot, "$trimmed.ps1")
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        if (canonicalCandidate.parentFile != canonicalRoot) return null
        if (!canonicalCandidate.isFile) return null
        return canonicalCandidate
    }

    /**
     * 建立安全的 ProcessBuilder 參數陣列（不經 shell 字串拼接）。
     */
    fun buildCommand(alias: String): List<String>? {
        val script = resolveScript(alias) ?: return null
        return listOf(
            "powershell.exe",
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            script.canonicalPath,
        )
    }

    companion object {
        private val ALIAS_REGEX = Regex("^[a-zA-Z0-9_-]{1,64}$")
        val SLEEP_COMMAND: List<String> = listOf("rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0")
    }
}

/**
 * 跨端 KeyMapper 核心服務：
 * - 手機 → Windows：接收 `event.keyPressed` 並依綁定表觸發白名單 PowerShell 腳本、媒體鍵或系統休眠
 * - Windows → 手機：驗證 [SafeKeyCodes] 白名單後派發 `input.key` 至指定裝置
 */
class KeyMapperService(
    private val commandRouter: CommandRouter,
    val configStore: KeyMapperConfigStore = KeyMapperConfigStore(),
    val actionWhitelist: PowerShellActionWhitelist = PowerShellActionWhitelist(),
    private val runLocalCommand: (List<String>) -> Boolean = { cmd ->
        runCatching { ProcessBuilder(cmd).start(); true }.getOrDefault(false)
    },
    private val sendPcMediaKey: (String) -> Boolean = { false },
    private val logger: (String) -> Unit = { System.err.println("[KeyMapperService] $it") },
) {
    private val _config = MutableStateFlow(configStore.loadOrCreate())
    val config: StateFlow<KeyMapperConfig> = _config.asStateFlow()

    private val _lastEventLog = MutableStateFlow<String>("尚無按鍵事件")
    val lastEventLog: StateFlow<String> = _lastEventLog.asStateFlow()

    fun addBinding(binding: KeyBinding) {
        val updated = _config.value.copy(bindings = _config.value.bindings + binding)
        _config.value = updated
        configStore.save(updated)
    }

    fun removeBinding(id: String) {
        val updated = _config.value.copy(bindings = _config.value.bindings.filterNot { it.id == id })
        _config.value = updated
        configStore.save(updated)
    }

    /**
     * 處理來自 Android Agent 的 `event.keyPressed` 事件。
     */
    suspend fun onDeviceKeyPressed(event: EventKeyPressed): Boolean {
        val triggerKey = if (event.comboId.isNullOrBlank()) event.keyCode else "${event.keyCode}:${event.comboId}"
        val matched = _config.value.bindings.firstOrNull {
            it.enabled &&
                it.direction == KeyBindingDirection.PHONE_TO_PC &&
                (it.trigger.equals(triggerKey, ignoreCase = true) || it.trigger.equals(event.keyCode, ignoreCase = true))
        }
        if (matched == null) {
            _lastEventLog.value = "收到 ${event.deviceId} 按鍵 $triggerKey（無對應綁定）"
            return false
        }

        val ok = executePcAction(matched.actionType, matched.actionValue)
        _lastEventLog.value = "裝置 ${event.deviceId} 觸發 $triggerKey → ${matched.actionType}:${matched.actionValue}（${if (ok) "成功" else "失敗"}）"
        return ok
    }

    /**
     * 執行 Windows 端白名單動作。
     */
    fun executePcAction(actionType: KeyActionType, actionValue: String): Boolean = when (actionType) {
        KeyActionType.PS1_ALIAS -> {
            val cmd = actionWhitelist.buildCommand(actionValue)
            if (cmd == null) {
                logger("拒絕執行非白名單 PowerShell 腳本別名：$actionValue")
                false
            } else {
                runLocalCommand(cmd)
            }
        }
        KeyActionType.PC_MEDIA -> sendPcMediaKey(actionValue)
        KeyActionType.PC_SLEEP -> runLocalCommand(PowerShellActionWhitelist.SLEEP_COMMAND)
        KeyActionType.PHONE_KEY -> false
    }

    /**
     * Windows → 手機：檢查 [SafeKeyCodes] 白名單後派發 `input.key`。
     */
    suspend fun triggerPhoneKey(
        deviceId: String,
        keyCode: String,
        longPress: Boolean = false,
    ): CmdResult {
        if (!SafeKeyCodes.isAllowed(keyCode)) {
            logger("拒絕非白名單手機按鍵：$keyCode")
            return CmdResult(
                msgId = UUID.randomUUID().toString(),
                replyTo = "local",
                deviceId = deviceId,
                ts = System.currentTimeMillis(),
                cmd = CommandRegistry.INPUT_KEY,
                ok = false,
                error = CmdErrorDetail(ErrorCodes.UNSUPPORTED, "按鍵不在安全白名單內（已攔截）：$keyCode"),
            )
        }
        val args = EnvelopeCodec.json.encodeToJsonElement(
            InputKeyArgs(keyCode = keyCode, longPress = longPress),
        ).jsonObject
        return commandRouter.dispatch(deviceId, CommandRegistry.INPUT_KEY, args)
    }

    /**
     * 當 Windows 全域熱鍵觸發時執行對應綁定動作。
     */
    suspend fun onDesktopHotkeyTriggered(hotkeyLabel: String, defaultDeviceId: String?): Boolean {
        val binding = _config.value.bindings.firstOrNull {
            it.enabled &&
                it.direction == KeyBindingDirection.PC_TO_PHONE &&
                it.trigger.equals(hotkeyLabel, ignoreCase = true)
        } ?: return false

        return when (binding.actionType) {
            KeyActionType.PHONE_KEY -> {
                val target = binding.targetDeviceId ?: defaultDeviceId ?: return false
                val res = triggerPhoneKey(target, binding.actionValue)
                _lastEventLog.value = "熱鍵 $hotkeyLabel → 手機 $target ${binding.actionValue}（${if (res.ok) "成功" else "失敗"}）"
                res.ok
            }
            else -> {
                val ok = executePcAction(binding.actionType, binding.actionValue)
                _lastEventLog.value = "熱鍵 $hotkeyLabel → ${binding.actionType}:${binding.actionValue}（${if (ok) "成功" else "失敗"}）"
                ok
            }
        }
    }
}
