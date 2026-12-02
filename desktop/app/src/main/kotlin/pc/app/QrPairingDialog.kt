package pc.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.client.j2se.MatrixToImageWriter
import com.google.zxing.qrcode.QRCodeWriter
import pc.core.LanAddress
import pc.core.PairingQrPayload
import pc.core.WindowsFirewallHelper
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/**
 * 將字串內容編碼成 Compose Desktop 可顯示的 QR 碼 [ImageBitmap]。
 */
fun generateQrImageBitmap(content: String, sizePx: Int = 280): ImageBitmap {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1,
    )
    val bitMatrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val bufferedImage = MatrixToImageWriter.toBufferedImage(bitMatrix)
    return bufferedImage.toComposeImageBitmap()
}

/**
 * 桌面端快速配對 QR 對話框（全字串經由 [DesktopStrings] 解析）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QrPairingDialog(
    serverName: String,
    lanAddresses: List<LanAddress>,
    port: Int,
    token: String,
    onDismiss: () -> Unit,
) {
    var selectedIp by remember(lanAddresses) {
        mutableStateOf(lanAddresses.firstOrNull()?.ipv4.orEmpty())
    }
    var copiedFeedback by remember { mutableStateOf(false) }

    val firewallCmd = remember(port) { WindowsFirewallHelper.buildAddRuleCommand(port) }
    val qrBitmap = remember(serverName, selectedIp, port, token) {
        if (selectedIp.isBlank()) {
            null
        } else {
            val payload = PairingQrPayload(
                name = serverName,
                ip = selectedIp,
                port = port,
                token = token,
            ).toJson()
            runCatching { generateQrImageBitmap(payload) }.getOrNull()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(DesktopStrings.s("qr_dialog_title")) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = DesktopStrings.s("qr_token_warning"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )

                if (lanAddresses.isEmpty()) {
                    Text(
                        text = DesktopStrings.s("qr_no_lan_ip"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    if (lanAddresses.size > 1) {
                        Text(
                            text = DesktopStrings.s("qr_select_nic"),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            lanAddresses.forEach { addr ->
                                FilterChip(
                                    selected = selectedIp == addr.ipv4,
                                    onClick = { selectedIp = addr.ipv4 },
                                    label = { Text("${addr.ipv4} (${addr.interfaceName})") },
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (qrBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .background(Color.White, RoundedCornerShape(12.dp))
                                    .padding(12.dp),
                            ) {
                                Image(
                                    bitmap = qrBitmap,
                                    contentDescription = DesktopStrings.s("qr_dialog_title"),
                                    modifier = Modifier.size(220.dp),
                                )
                            }
                        } else {
                            Text(DesktopStrings.s("qr_gen_failed"), color = MaterialTheme.colorScheme.error)
                        }
                    }

                    Text(
                        text = DesktopStrings.s("qr_pc_summary", serverName, selectedIp, port),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider()

                Text(
                    text = DesktopStrings.s("qr_firewall_title"),
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = DesktopStrings.s("qr_firewall_desc"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SelectionContainer {
                        Text(
                            text = firewallCmd,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                Toolkit.getDefaultToolkit().systemClipboard
                                    .setContents(StringSelection(firewallCmd), null)
                                copiedFeedback = true
                            }
                        },
                    ) {
                        Text(
                            DesktopStrings.s(
                                if (copiedFeedback) "qr_firewall_copied" else "qr_firewall_copy",
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(DesktopStrings.s("common_close"))
            }
        },
    )
}
