package pc.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.NetworkSetModeResult
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SceneEngineTest {

    private class FakeSceneGateway(
        private val devices: List<String>,
        private val networkApplied: Boolean = true,
        private val actualGen: String = "4g",
    ) : SceneCommandGateway {
        val dispatched = mutableListOf<Triple<String, String, JsonObject>>()

        override fun listOnlineDeviceIds(): List<String> = devices

        override suspend fun dispatch(
            deviceId: String,
            cmd: String,
            args: JsonObject,
            timeoutMs: Int,
        ): CmdResult {
            dispatched += Triple(deviceId, cmd, args)
            val data = if (cmd == CommandRegistry.NETWORK_SET_MODE) {
                EnvelopeCodec.json.encodeToJsonElement(
                    NetworkSetModeResult(applied = networkApplied, actualGen = actualGen),
                ).jsonObject
            } else {
                null
            }
            return CmdResult(
                msgId = "r-${dispatched.size}",
                replyTo = "q-${dispatched.size}",
                deviceId = deviceId,
                ts = 100L,
                cmd = cmd,
                ok = true,
                data = data,
            )
        }
    }

    @Test
    fun activateDispatchesAllActionsAndStopRestoresInReverseOrder() = runTest {
        val gateway = FakeSceneGateway(devices = listOf("dev-1", "dev-2"))
        val engine = SceneEngine(gateway)
        val scene = Scene(
            id = "game",
            name = "遊戲模式",
            lock4g = true,
            dnd = true,
            freezePackages = listOf("com.pkg.a", "com.pkg.b"),
        )

        val activateOutcomes = engine.activate(scene)
        assertEquals(2, activateOutcomes.size)
        assertEquals("game", engine.state.value.activeScene?.id)

        // 每台裝置依序執行：network.setMode(4g), dnd.enable, app.freeze(a), app.freeze(b)
        val dev1ActivateCmds = gateway.dispatched.filter { it.first == "dev-1" }.map { it.second }
        assertEquals(
            listOf(
                CommandRegistry.NETWORK_SET_MODE,
                CommandRegistry.DND_ENABLE,
                CommandRegistry.APP_FREEZE,
                CommandRegistry.APP_FREEZE,
            ),
            dev1ActivateCmds,
        )

        gateway.dispatched.clear()
        engine.stop()
        assertNull(engine.state.value.activeScene)

        // 還原順序：app.unfreeze(b), app.unfreeze(a), dnd.disable, network.setMode(auto)
        val dev1RestoreCmds = gateway.dispatched.filter { it.first == "dev-1" }.map { it.second }
        assertEquals(
            listOf(
                CommandRegistry.APP_UNFREEZE,
                CommandRegistry.APP_UNFREEZE,
                CommandRegistry.DND_DISABLE,
                CommandRegistry.NETWORK_SET_MODE,
            ),
            dev1RestoreCmds,
        )
    }

    @Test
    fun reportsAppliedFalseWhenOemCannotLock4g() = runTest {
        val gateway = FakeSceneGateway(devices = listOf("dev-oem"), networkApplied = false, actualGen = "5g")
        val engine = SceneEngine(gateway)
        val outcomes = engine.activate(Scene(id = "g", name = "遊戲", lock4g = true))
        val action = assertNotNull(outcomes["dev-oem"]?.actions?.firstOrNull())
        assertFalse(action.applied)
        assertEquals("5g", action.actualGen)
        assertTrue(action.message.orEmpty().contains("此機型不支援自動鎖定"))
    }

    @Test
    fun sceneConfigStoreCreatesDefaultAndReloads() {
        val dir = Files.createTempDirectory("pc-scenes-test")
        try {
            val store = SceneConfigStore(dir.resolve("scenes.json"))
            val defaults = store.loadOrCreate()
            assertTrue(defaults.scenes.isNotEmpty())
            assertTrue("idea64.exe" in defaults.autoTrigger.processNames)
            assertTrue("code.exe" in defaults.autoTrigger.processNames)

            val updated = defaults.copy(
                autoTrigger = defaults.autoTrigger.copy(enabled = false),
            )
            store.save(updated)
            assertEquals(updated, store.loadOrCreate())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
