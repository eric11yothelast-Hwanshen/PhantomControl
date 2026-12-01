package pc.agent

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceIdentityTest {

    @Test
    fun generatesValidUuidAndPersistsAcrossRestarts() = runTest {
        val tempDir = Files.createTempDirectory("pc-identity-test").toFile()
        val prefsFile = File(tempDir, "agent.prefs.preferences_pb")

        try {
            val job1 = SupervisorJob()
            val scope1 = CoroutineScope(job1 + Dispatchers.IO)
            val ds1 = PreferenceDataStoreFactory.create(scope = scope1) { prefsFile }
            val firstId = DeviceIdentity(ds1).getOrCreateDeviceId()
            // 驗證符合標準 UUID 格式
            assertEquals(firstId, UUID.fromString(firstId).toString())
            job1.cancel()
            job1.join()

            // 模擬 App 重啟後重新讀取同一份 DataStore
            val job2 = SupervisorJob()
            val scope2 = CoroutineScope(job2 + Dispatchers.IO)
            val ds2 = PreferenceDataStoreFactory.create(scope = scope2) { prefsFile }
            val secondId = DeviceIdentity(ds2).getOrCreateDeviceId()
            assertEquals(firstId, secondId)
            job2.cancel()
            job2.join()
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun settingsStorePersistsHostPortAndToken() = runTest {
        val tempDir = Files.createTempDirectory("pc-settings-test").toFile()
        val prefsFile = File(tempDir, "agent.prefs.preferences_pb")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        try {
            val ds = PreferenceDataStoreFactory.create(scope = scope) { prefsFile }
            val store = AgentSettingsStore(ds)
            val dynamicFixture = UUID.randomUUID().toString()
            val expected = AgentConnectionConfig(
                host = "192.168.1.50",
                port = 48071,
                authToken = dynamicFixture,
            )
            store.save(expected)
            assertEquals(expected, store.configFlow.first())
            assertTrue(expected.isReady)
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun batteryCapacityCalculationHandlesValidAndInvalidInputs() {
        // 2500mAh（2_500_000 µAh）於 50% 電量 → 滿電容量 5000mAh
        assertEquals(5000, DeviceInfoProvider.computeBatteryCapacityMah(2_500_000, 50))
        assertEquals(0, DeviceInfoProvider.computeBatteryCapacityMah(0, 50))
        assertEquals(0, DeviceInfoProvider.computeBatteryCapacityMah(2_500_000, 0))
    }
}
