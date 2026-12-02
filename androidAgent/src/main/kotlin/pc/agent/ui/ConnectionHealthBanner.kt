package pc.agent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pc.agent.ConnectionDiagnostics
import pc.agent.ConnectionErrorKind
import pc.agent.ConnectionState
import pc.agent.R
import pc.agent.WifiNetworkStatus

/**
 * Android 端置頂連線健康橫幅狀態（G2，三種異常態＋健康隱藏態）。
 */
sealed interface ConnectionHealthBannerState {
    data object Healthy : ConnectionHealthBannerState
    data object Disconnected : ConnectionHealthBannerState
    data class Reconnecting(val attempt: Int, val nextDelaySec: Int) : ConnectionHealthBannerState
    data object FirewallSuspect : ConnectionHealthBannerState
}

/**
 * 純 Kotlin 連線健康橫幅推導器（供 UI 與單元測試共用）。
 */
object ConnectionHealthBannerResolver {
    fun resolve(
        connectionState: ConnectionState,
        wifiStatus: WifiNetworkStatus = WifiNetworkStatus(isWifiConnected = true),
        hasSavedHost: Boolean = false,
    ): ConnectionHealthBannerState {
        return when (connectionState) {
            is ConnectionState.Connected -> ConnectionHealthBannerState.Healthy

            is ConnectionState.Reconnecting -> {
                val diag = ConnectionDiagnostics.classify(rawReason = connectionState.lastError)
                if (diag.kind == ConnectionErrorKind.FIREWALL_BLOCKED) {
                    ConnectionHealthBannerState.FirewallSuspect
                } else {
                    ConnectionHealthBannerState.Reconnecting(
                        attempt = connectionState.attempt,
                        nextDelaySec = (connectionState.nextDelayMs / 1_000L).toInt().coerceAtLeast(1),
                    )
                }
            }

            is ConnectionState.AuthFailed -> ConnectionHealthBannerState.Disconnected

            is ConnectionState.Disconnected -> {
                if (wifiStatus.isNetworkLost || hasSavedHost) {
                    ConnectionHealthBannerState.Disconnected
                } else {
                    ConnectionHealthBannerState.Healthy
                }
            }

            is ConnectionState.Connecting,
            is ConnectionState.Authenticating,
            -> ConnectionHealthBannerState.Healthy
        }
    }
}

/**
 * Android 端置頂連線健康橫幅（僅在斷線／重連中／防火牆疑慮時顯示）。
 */
@Composable
fun ConnectionHealthBanner(
    state: ConnectionHealthBannerState,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state is ConnectionHealthBannerState.Healthy) return

    val (icon, title, desc, containerColor, contentColor) = when (state) {
        is ConnectionHealthBannerState.Disconnected -> BannerStyle(
            icon = Icons.Rounded.LinkOff,
            title = stringResource(R.string.health_banner_disconnected_title),
            desc = stringResource(R.string.health_banner_disconnected_desc),
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )

        is ConnectionHealthBannerState.Reconnecting -> BannerStyle(
            icon = Icons.Rounded.Sync,
            title = stringResource(R.string.health_banner_reconnecting_title, state.attempt),
            desc = stringResource(R.string.health_banner_reconnecting_desc, state.nextDelaySec),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )

        is ConnectionHealthBannerState.FirewallSuspect -> BannerStyle(
            icon = Icons.Rounded.Security,
            title = stringResource(R.string.health_banner_firewall_title),
            desc = stringResource(R.string.health_banner_firewall_desc),
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )

        is ConnectionHealthBannerState.Healthy -> return
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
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
            OutlinedButton(
                onClick = onReconnect,
                shape = PhantomDesignTokens.ButtonShape,
            ) {
                Text(stringResource(R.string.health_banner_action_reconnect))
            }
        }
    }
}

private data class BannerStyle(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val title: String,
    val desc: String,
    val containerColor: androidx.compose.ui.graphics.Color,
    val contentColor: androidx.compose.ui.graphics.Color,
)
