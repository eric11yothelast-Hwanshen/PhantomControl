package pc.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * 桌面端置頂連線健康橫幅狀態（G2，三種異常態＋健康隱藏態）。
 */
sealed interface DesktopHealthBannerState {
    data object Healthy : DesktopHealthBannerState
    data class ServerStopped(val error: String?) : DesktopHealthBannerState
    data object NoDevicesConnected : DesktopHealthBannerState
    data object FirewallSuspect : DesktopHealthBannerState
}

/**
 * 桌面端連線健康橫幅純 Kotlin 推導器（供 UI 與單元測試共用）。
 */
object DesktopHealthBannerResolver {
    fun resolve(
        serverRunning: Boolean,
        startError: String?,
        connectedDeviceCount: Int,
        hasLanAddress: Boolean,
    ): DesktopHealthBannerState {
        if (!serverRunning) {
            return DesktopHealthBannerState.ServerStopped(startError)
        }
        if (connectedDeviceCount > 0) {
            return DesktopHealthBannerState.Healthy
        }
        return if (!hasLanAddress) {
            DesktopHealthBannerState.FirewallSuspect
        } else {
            DesktopHealthBannerState.NoDevicesConnected
        }
    }
}

/**
 * 桌面端置頂連線健康橫幅。
 */
@Composable
fun DesktopConnectionHealthBanner(
    state: DesktopHealthBannerState,
    onStartServer: () -> Unit,
    onShowPairingQr: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state is DesktopHealthBannerState.Healthy) return

    val icon = when (state) {
        is DesktopHealthBannerState.ServerStopped -> Icons.Rounded.CloudOff
        is DesktopHealthBannerState.FirewallSuspect -> Icons.Rounded.Security
        is DesktopHealthBannerState.NoDevicesConnected -> Icons.Rounded.QrCode2
        is DesktopHealthBannerState.Healthy -> return
    }
    val containerColor = when (state) {
        is DesktopHealthBannerState.ServerStopped,
        is DesktopHealthBannerState.FirewallSuspect,
        -> MaterialTheme.colorScheme.errorContainer

        is DesktopHealthBannerState.NoDevicesConnected -> MaterialTheme.colorScheme.secondaryContainer
        is DesktopHealthBannerState.Healthy -> return
    }
    val contentColor = when (state) {
        is DesktopHealthBannerState.ServerStopped,
        is DesktopHealthBannerState.FirewallSuspect,
        -> MaterialTheme.colorScheme.onErrorContainer

        is DesktopHealthBannerState.NoDevicesConnected -> MaterialTheme.colorScheme.onSecondaryContainer
        is DesktopHealthBannerState.Healthy -> return
    }

    val title = when (state) {
        is DesktopHealthBannerState.ServerStopped -> DesktopStrings.get("dhealth_stopped_title")
        is DesktopHealthBannerState.FirewallSuspect -> DesktopStrings.get("dhealth_firewall_title")
        is DesktopHealthBannerState.NoDevicesConnected -> DesktopStrings.get("dhealth_no_device_title")
        is DesktopHealthBannerState.Healthy -> return
    }
    val desc = when (state) {
        is DesktopHealthBannerState.ServerStopped -> state.error ?: DesktopStrings.get("dhealth_stopped_desc")
        is DesktopHealthBannerState.FirewallSuspect -> DesktopStrings.get("dhealth_firewall_desc")
        is DesktopHealthBannerState.NoDevicesConnected -> DesktopStrings.get("dhealth_no_device_desc")
        is DesktopHealthBannerState.Healthy -> return
    }

    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = contentColor)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                )
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }
            when (state) {
                is DesktopHealthBannerState.ServerStopped -> {
                    OutlinedButton(onClick = onStartServer, shape = PhantomDesignTokens.ButtonShape) {
                        Text(DesktopStrings.get("topbar_start_server"))
                    }
                }

                is DesktopHealthBannerState.NoDevicesConnected,
                is DesktopHealthBannerState.FirewallSuspect,
                -> {
                    OutlinedButton(onClick = onShowPairingQr, shape = PhantomDesignTokens.ButtonShape) {
                        Text(DesktopStrings.get("term_show_qr"))
                    }
                }

                is DesktopHealthBannerState.Healthy -> Unit
            }
        }
    }
}
