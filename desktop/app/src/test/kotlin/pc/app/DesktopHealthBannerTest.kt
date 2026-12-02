package pc.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopHealthBannerTest {

    @Test
    fun desktopHealthBannerResolvesStoppedNoDeviceFirewallAndHealthy() {
        val stopped = DesktopHealthBannerResolver.resolve(
            serverRunning = false,
            startError = "port in use",
            connectedDeviceCount = 0,
            hasLanAddress = true,
        )
        assertTrue(stopped is DesktopHealthBannerState.ServerStopped)
        assertEquals("port in use", (stopped as DesktopHealthBannerState.ServerStopped).error)

        val noDevice = DesktopHealthBannerResolver.resolve(
            serverRunning = true,
            startError = null,
            connectedDeviceCount = 0,
            hasLanAddress = true,
        )
        assertEquals(DesktopHealthBannerState.NoDevicesConnected, noDevice)

        val firewall = DesktopHealthBannerResolver.resolve(
            serverRunning = true,
            startError = null,
            connectedDeviceCount = 0,
            hasLanAddress = false,
        )
        assertEquals(DesktopHealthBannerState.FirewallSuspect, firewall)

        val healthy = DesktopHealthBannerResolver.resolve(
            serverRunning = true,
            startError = null,
            connectedDeviceCount = 1,
            hasLanAddress = true,
        )
        assertEquals(DesktopHealthBannerState.Healthy, healthy)
    }
}
