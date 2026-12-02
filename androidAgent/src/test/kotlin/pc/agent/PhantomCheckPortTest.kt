package pc.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pc.agent.ui.AgentSettingsCategoryId
import pc.agent.ui.ConnectionHealthBannerResolver
import pc.agent.ui.ConnectionHealthBannerState
import pc.agent.ui.OemGuideBrand
import pc.agent.ui.OnboardingFlowState

class PhantomCheckPortTest {

    @Test
    fun onboardingFlowCoversFourStepsAndSkip() {
        var state = OnboardingFlowState()
        assertEquals(4, state.totalSteps)
        assertTrue(state.isFirstStep)
        assertFalse(state.completed)

        state = state.next()
        assertEquals(1, state.stepIndex)
        state = state.next()
        assertEquals(2, state.stepIndex)
        state = state.next()
        assertEquals(3, state.stepIndex)
        assertTrue(state.isLastStep)

        val finished = state.next()
        assertTrue(finished.completed)

        val skipped = OnboardingFlowState(stepIndex = 1).skip()
        assertTrue(skipped.completed)

        assertEquals(4, OemGuideBrand.entries.size)
    }

    @Test
    fun androidHealthBannerResolvesAllThreeAlertStatesAndHealthy() {
        val healthy = ConnectionHealthBannerResolver.resolve(
            connectionState = ConnectionState.Connected("s1", 1000),
            wifiStatus = WifiNetworkStatus(isWifiConnected = true),
            hasSavedHost = true,
        )
        assertEquals(ConnectionHealthBannerState.Healthy, healthy)

        val disconnected = ConnectionHealthBannerResolver.resolve(
            connectionState = ConnectionState.Disconnected,
            wifiStatus = WifiNetworkStatus(isWifiConnected = true),
            hasSavedHost = true,
        )
        assertEquals(ConnectionHealthBannerState.Disconnected, disconnected)

        val reconnecting = ConnectionHealthBannerResolver.resolve(
            connectionState = ConnectionState.Reconnecting(attempt = 2, nextDelayMs = 4_000L, lastError = "socket closed"),
            wifiStatus = WifiNetworkStatus(isWifiConnected = true),
            hasSavedHost = true,
        )
        assertEquals(ConnectionHealthBannerState.Reconnecting(attempt = 2, nextDelaySec = 4), reconnecting)

        val firewall = ConnectionHealthBannerResolver.resolve(
            connectionState = ConnectionState.Reconnecting(
                attempt = 1,
                nextDelayMs = 2_000L,
                lastError = "SocketTimeoutException: failed to connect",
            ),
            wifiStatus = WifiNetworkStatus(isWifiConnected = true),
            hasSavedHost = true,
        )
        assertEquals(ConnectionHealthBannerState.FirewallSuspect, firewall)
    }

    @Test
    fun notificationThrottlerDeduplicatesDisconnectSpamWithinCooldown() {
        var nowMs = 1_000L
        val throttler = ConnectionNotificationThrottler(
            cooldownMs = 86_400_000L,
            clockMs = { nowMs },
        )

        // Never connected -> disconnect should not notify
        assertFalse(throttler.onStateChanged(ConnectionState.Disconnected))

        // Connected -> Disconnected notifies once
        assertFalse(throttler.onStateChanged(ConnectionState.Connected("s1", 1000)))
        assertTrue(throttler.onStateChanged(ConnectionState.Reconnecting(1, 2000, "drop")))

        // Subsequent reconnect/auth/disconnect spam does NOT re-notify
        assertFalse(throttler.onStateChanged(ConnectionState.AuthFailed("timeout")))
        assertFalse(throttler.onStateChanged(ConnectionState.Disconnected))

        // Reconnect and drop again within 24h cooldown -> still throttled
        nowMs += 60_000L
        assertFalse(throttler.onStateChanged(ConnectionState.Connected("s2", 1000)))
        assertFalse(throttler.onStateChanged(ConnectionState.Disconnected))

        // After 24h cooldown -> notifies again
        nowMs += 86_400_000L
        assertFalse(throttler.onStateChanged(ConnectionState.Connected("s3", 1000)))
        assertTrue(throttler.onStateChanged(ConnectionState.Disconnected))
    }

    @Test
    fun settingsCatalogSearchAndQrSanitizationWork() {
        assertTrue(AgentSettingsCategoryId.UPDATES.matchesQuery("onboarding", "Updates"))
        assertTrue(AgentSettingsCategoryId.CONNECTION.matchesQuery("xiaomi", "Connection"))
        assertFalse(AgentSettingsCategoryId.APPEARANCE.matchesQuery("scrcpy", "Appearance"))

        val validHex = "a".repeat(64)
        val withBom = "\uFEFF\u200B{\"v\":1,\"name\":\"MyPC\",\"ip\":\"192.168.1.5\",\"port\":48071,\"token\":\"$validHex\"}\u200B"
        val parsed = PairingQrCodec.parse(withBom)
        assertTrue(parsed is PairingQrParseResult.Valid)
    }
}
