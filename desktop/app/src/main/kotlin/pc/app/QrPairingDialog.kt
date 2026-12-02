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
 * 桌面端快速配對 QR 對話框：
 * - 多網卡時可切換 IPv4 並即時重繪 QR。
 * - 顯示 Token 機密提醒。
 * - 附帶 Windows 防火牆說明與 netsh 指令一鍵複製（變更埠號時使用）。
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
        title = { Text("手機快速配對 QR") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "QR 內含連線 Token，請勿在他人面前顯示。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )

                if (lanAddresses.isEmpty()) {
                    Text(
                        text = "找不到可用的區域網路 IPv4，請確認電腦已連上 Wi-Fi 或有線網路。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    if (lanAddresses.size > 1) {
                        Text(
                            text = "選擇要給手機連線的網卡 IP：",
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
                                    contentDescription = "配對 QR 碼",
                                    modifier = Modifier.size(220.dp),
                                )
                            }
                        } else {
                            Text("QR 產生失敗", color = MaterialTheme.colorScheme.error)
                        }
                    }

                    Text(
                        text = "電腦名稱：$serverName  |  位址：$selectedIp:$port",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider()

                Text(
                    text = "Windows 防火牆說明（手機連不上或更改埠號時）",
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = "若手機顯示「連線逾時，可能被防火牆擋住」，請以系統管理員身分開啟終端機執行下方指令：",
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
                        Text(if (copiedFeedback) "已複製防火牆指令" else "複製防火牆指令")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("關閉")
            }
        },
    )
}
