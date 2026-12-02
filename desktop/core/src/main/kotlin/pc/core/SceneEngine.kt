package pc.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.AppPackageArgs
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.NetworkSetModeArgs
import pc.shared.protocol.NetworkSetModeResult
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * 單一場景定義（遊戲模式／開發模式等）。
 */
@Serializable
data class Scene(
    val id: String,
    val name: String,
    val lock4g: Boolean = false,
    val dnd: Boolean = false,
    val freezePackages: List<String> = emptyList(),
)

/**
 * Windows 前景進程自動觸發設定。
 */
@Serializable
data class AutoTriggerConfig(
    val enabled: Boolean = true,
    val targetSceneId: String = "dev-mode",
    val processNames: List<String> = DEFAULT_PROCESS_NAMES,
) {
    companion object {
        val DEFAULT_PROCESS_NAMES: List<String> = listOf(
            "idea64.exe",
            "code.exe",
            "studio64.exe",
            "devenv.exe",
            "Rider64.exe",
        )
    }
}

/**
 * 場景組態檔結構（儲存於 `~/.phantomcontrol/scenes.json`）。
 */
@Serializable
data class ScenesConfig(
    val scenes: List<Scene> = defaultScenes(),
    val autoTrigger: AutoTriggerConfig = AutoTriggerConfig(),
) {
    companion object {
        fun defaultScenes(): List<Scene> = listOf(
            Scene(
                id = "game-mode",
                name = "遊戲模式",
                lock4g = true,
                dnd = true,
                freezePackages = listOf("com.facebook.katana", "com.instagram.android"),
            ),
            Scene(
                id = "dev-mode",
                name = "開發專注模式",
                lock4g = false,
                dnd = true,
                freezePackages = emptyList(),
            ),
        )
    }
}

/**
 * 讀寫 `~/.phantomcontrol/scenes.json`，首次啟動時自動建立預設檔。
 */
class SceneConfigStore(
    private val configPath: Path = defaultPath(),
) {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun loadOrCreate(): ScenesConfig {
        if (Files.exists(configPath)) {
            val raw = Files.readString(configPath, StandardCharsets.UTF_8)
            return json.decodeFromString(ScenesConfig.serializer(), raw)
        }
        val defaults = ScenesConfig()
        save(defaults)
        return defaults
    }

    fun save(config: ScenesConfig) {
        configPath.parent?.let { Files.createDirectories(it) }
        Files.writeString(configPath, json.encodeToString(ScenesConfig.serializer(), config), StandardCharsets.UTF_8)
    }

    companion object {
        fun defaultPath(): Path = TokenStore.defaultDataDir().resolve("scenes.json")
    }
}

/**
 * 單一動作在單一裝置上的執行結果。
 */
data class SceneActionOutcome(
    val action: String,
    val ok: Boolean,
    val applied: Boolean = ok,
    val actualGen: String? = null,
    val message: String? = null,
)

/**
 * 單一裝置的場景執行摘要。
 */
data class DeviceSceneOutcome(
    val deviceId: String,
    val actions: List<SceneActionOutcome>,
)

/**
 * 場景引擎即時狀態（供 GUI 訂閱顯示）。
 */
data class SceneEngineState(
    val activeScene: Scene? = null,
    val triggeredByProcess: String? = null,
    val deviceOutcomes: Map<String, DeviceSceneOutcome> = emptyMap(),
)

/**
 * 場景引擎下達命令的抽象閘道介面（便於單元測試注入 fake gateway）。
 */
interface SceneCommandGateway {
    fun listOnlineDeviceIds(): List<String>
    suspend fun dispatch(
        deviceId: String,
        cmd: String,
        args: JsonObject = buildJsonObject {},
        timeoutMs: Int = CommandRegistry.DEFAULT_TIMEOUT_MS,
    ): CmdResult
}

/**
 * 預設場景閘道：委派至 [DeviceManager] 與 [CommandRouter]。
 */
class RouterSceneCommandGateway(
    private val deviceManager: DeviceManager,
    private val commandRouter: CommandRouter,
) : SceneCommandGateway {
    override fun listOnlineDeviceIds(): List<String> =
        deviceManager.listDevices()
            .filter { it.status == DeviceStatus.ONLINE }
            .map { it.deviceId }

    override suspend fun dispatch(
        deviceId: String,
        cmd: String,
        args: JsonObject,
        timeoutMs: Int,
    ): CmdResult = commandRouter.dispatch(deviceId, cmd, args, timeoutMs)
}

/**
 * 場景引擎：
 * - 觸發場景時對所有上線裝置依序下達鎖 4G、DND、凍結套件，並保存每裝置還原快照清單。
 * - 呼叫 [stop] 時依反向順序還原所有已改動之裝置狀態，確保還原保證（鐵律④）。
 */
class SceneEngine(
    private val gateway: SceneCommandGateway,
) {
    private data class DeviceRestorePlan(
        val locked4g: Boolean,
        val dndEnabled: Boolean,
        val frozenPackages: List<String>,
    )

    private val restorePlans = LinkedHashMap<String, DeviceRestorePlan>()
    private val _state = MutableStateFlow(SceneEngineState())
    val state: StateFlow<SceneEngineState> = _state.asStateFlow()

    /**
     * 啟用指定場景。若已有其他場景啟用中，先還原舊場景再啟用新場景。
     */
    suspend fun activate(
        scene: Scene,
        triggeredByProcess: String? = null,
    ): Map<String, DeviceSceneOutcome> {
        if (_state.value.activeScene != null) {
            stop()
        }

        val deviceIds = gateway.listOnlineDeviceIds()
        val outcomes = LinkedHashMap<String, DeviceSceneOutcome>()

        for (deviceId in deviceIds) {
            val actions = mutableListOf<SceneActionOutcome>()
            var locked4g = false
            var dndEnabled = false
            val frozenPackages = mutableListOf<String>()

            if (scene.lock4g) {
                val args = EnvelopeCodec.json.encodeToJsonElement(NetworkSetModeArgs(preferred = "4g")).jsonObject
                val res = gateway.dispatch(deviceId, CommandRegistry.NETWORK_SET_MODE, args)
                val parsed = res.data?.let {
                    runCatching { EnvelopeCodec.json.decodeFromJsonElement<NetworkSetModeResult>(it) }.getOrNull()
                }
                val applied = res.ok && (parsed?.applied ?: false)
                val actualGen = parsed?.actualGen ?: "unknown"
                if (res.ok) {
                    locked4g = true
                }
                actions += SceneActionOutcome(
                    action = CommandRegistry.NETWORK_SET_MODE,
                    ok = res.ok,
                    applied = applied,
                    actualGen = actualGen,
                    message = if (!applied) "此機型不支援自動鎖定（目前網路：$actualGen）" else "已鎖定 4G",
                )
            }

            if (scene.dnd) {
                val res = gateway.dispatch(deviceId, CommandRegistry.DND_ENABLE)
                if (res.ok) {
                    dndEnabled = true
                }
                actions += SceneActionOutcome(
                    action = CommandRegistry.DND_ENABLE,
                    ok = res.ok,
                    applied = res.ok,
                    message = if (res.ok) "已開啟勿擾模式" else res.error?.message,
                )
            }

            for (pkg in scene.freezePackages.filter { it.isNotBlank() }) {
                val args = EnvelopeCodec.json.encodeToJsonElement(AppPackageArgs(packageName = pkg)).jsonObject
                val res = gateway.dispatch(deviceId, CommandRegistry.APP_FREEZE, args)
                if (res.ok) {
                    frozenPackages += pkg
                }
                actions += SceneActionOutcome(
                    action = "${CommandRegistry.APP_FREEZE}:$pkg",
                    ok = res.ok,
                    applied = res.ok,
                    message = if (res.ok) "已凍結 $pkg" else res.error?.message,
                )
            }

            restorePlans[deviceId] = DeviceRestorePlan(
                locked4g = locked4g,
                dndEnabled = dndEnabled,
                frozenPackages = frozenPackages,
            )
            outcomes[deviceId] = DeviceSceneOutcome(deviceId = deviceId, actions = actions)
        }

        _state.value = SceneEngineState(
            activeScene = scene,
            triggeredByProcess = triggeredByProcess,
            deviceOutcomes = outcomes,
        )
        return outcomes
    }

    /**
     * 停止目前場景並還原所有已受影響的裝置狀態至啟動前快照。
     */
    suspend fun stop(): Map<String, DeviceSceneOutcome> {
        val snapshotPlans = LinkedHashMap(restorePlans)
        restorePlans.clear()

        val outcomes = LinkedHashMap<String, DeviceSceneOutcome>()
        for ((deviceId, plan) in snapshotPlans) {
            val actions = mutableListOf<SceneActionOutcome>()

            for (pkg in plan.frozenPackages.asReversed()) {
                val args = EnvelopeCodec.json.encodeToJsonElement(AppPackageArgs(packageName = pkg)).jsonObject
                val res = gateway.dispatch(deviceId, CommandRegistry.APP_UNFREEZE, args)
                actions += SceneActionOutcome(
                    action = "${CommandRegistry.APP_UNFREEZE}:$pkg",
                    ok = res.ok,
                    applied = res.ok,
                    message = if (res.ok) "已解凍 $pkg" else res.error?.message,
                )
            }

            if (plan.dndEnabled) {
                val res = gateway.dispatch(deviceId, CommandRegistry.DND_DISABLE)
                actions += SceneActionOutcome(
                    action = CommandRegistry.DND_DISABLE,
                    ok = res.ok,
                    applied = res.ok,
                    message = if (res.ok) "已還原勿擾狀態" else res.error?.message,
                )
            }

            if (plan.locked4g) {
                val args = EnvelopeCodec.json.encodeToJsonElement(NetworkSetModeArgs(preferred = "auto")).jsonObject
                val res = gateway.dispatch(deviceId, CommandRegistry.NETWORK_SET_MODE, args)
                val parsed = res.data?.let {
                    runCatching { EnvelopeCodec.json.decodeFromJsonElement<NetworkSetModeResult>(it) }.getOrNull()
                }
                actions += SceneActionOutcome(
                    action = "${CommandRegistry.NETWORK_SET_MODE}:auto",
                    ok = res.ok,
                    applied = res.ok,
                    actualGen = parsed?.actualGen,
                    message = if (res.ok) "已還原自動網路模式" else res.error?.message,
                )
            }

            outcomes[deviceId] = DeviceSceneOutcome(deviceId = deviceId, actions = actions)
        }

        _state.value = SceneEngineState(
            activeScene = null,
            triggeredByProcess = null,
            deviceOutcomes = outcomes,
        )
        return outcomes
    }
}
