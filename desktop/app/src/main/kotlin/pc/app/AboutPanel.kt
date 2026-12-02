package pc.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pc.core.DesktopReleaseCandidate
import pc.core.DesktopUpdateCheckResult
import pc.core.DesktopUpdateInstallResult
import pc.core.DesktopUpdater
import java.awt.Desktop
import java.net.URI

private sealed interface DesktopUpdateUiState {
    data object Idle : DesktopUpdateUiState
    data object Checking : DesktopUpdateUiState
    data object UpToDate : DesktopUpdateUiState
    data class Available(val release: DesktopReleaseCandidate) : DesktopUpdateUiState
    data class ManualOnly(val release: DesktopReleaseCandidate) : DesktopUpdateUiState
    data class Downloading(val progress: Float) : DesktopUpdateUiState
    data object ChecksumMismatch : DesktopUpdateUiState
    data class Failed(val message: String) : DesktopUpdateUiState
}

/**
 * 桌面端關於頁：品牌 ICO 圖標、版本號、GPL-3.0、GitHub 連結與 fail-closed SHA-256 程式內更新器。
 */
@Composable
fun AboutPanel(
    updateChannel: String,
    onExitForInstaller: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val updater = remember { DesktopUpdater() }
    val iconPainter = remember { AppBranding.loadAppIconPainter() }
    var uiState by remember { mutableStateOf<DesktopUpdateUiState>(DesktopUpdateUiState.Idle) }

    fun browse(url: String) {
        runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(URI(url))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(PhantomDesignTokens.SECTION_SPACING_DP.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = PhantomDesignTokens.CardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (iconPainter != null) {
                    Image(
                        painter = iconPainter,
                        contentDescription = DesktopStrings.s("app_window_title"),
                        modifier = Modifier.size(72.dp),
                    )
                }
                Text(DesktopStrings.s("app_window_title"), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = DesktopStrings.s("about_version", DesktopUpdater.CURRENT_DESKTOP_VERSION),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = DesktopStrings.s("about_desc"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = DesktopStrings.s("about_license"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = { browse(DesktopUpdater.REPO_URL) },
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(DesktopStrings.s("about_github_btn"))
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = PhantomDesignTokens.CardShape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        uiState = DesktopUpdateUiState.Checking
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                updater.checkForUpdate(updateChannel)
                            }
                            uiState = when (result) {
                                DesktopUpdateCheckResult.UpToDate,
                                DesktopUpdateCheckResult.SilentSkip,
                                -> DesktopUpdateUiState.UpToDate

                                is DesktopUpdateCheckResult.UpdateAvailable ->
                                    DesktopUpdateUiState.Available(result.release)

                                is DesktopUpdateCheckResult.ManualDownloadOnly ->
                                    DesktopUpdateUiState.ManualOnly(result.release)

                                is DesktopUpdateCheckResult.Failed ->
                                    DesktopUpdateUiState.Failed(result.message)
                            }
                        }
                    },
                    enabled = uiState !is DesktopUpdateUiState.Checking && uiState !is DesktopUpdateUiState.Downloading,
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(DesktopStrings.s("update_check_btn"))
                }

                when (val state = uiState) {
                    DesktopUpdateUiState.Idle -> Unit

                    DesktopUpdateUiState.Checking -> {
                        Text(DesktopStrings.s("update_checking"), style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    DesktopUpdateUiState.UpToDate -> {
                        Text(
                            DesktopStrings.s("update_up_to_date"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    is DesktopUpdateUiState.Available -> {
                        Text(
                            DesktopStrings.s("update_available", state.release.tagName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Button(
                            onClick = {
                                uiState = DesktopUpdateUiState.Downloading(0f)
                                scope.launch {
                                    val installRes = withContext(Dispatchers.IO) {
                                        updater.downloadVerifyAndLaunch(state.release) { p ->
                                            uiState = DesktopUpdateUiState.Downloading(p)
                                        }
                                    }
                                    when (installRes) {
                                        is DesktopUpdateInstallResult.LaunchedInstaller -> onExitForInstaller()
                                        is DesktopUpdateInstallResult.ChecksumMismatch ->
                                            uiState = DesktopUpdateUiState.ChecksumMismatch

                                        is DesktopUpdateInstallResult.ManualRequired -> {
                                            browse(installRes.releaseUrl)
                                            uiState = DesktopUpdateUiState.Idle
                                        }

                                        is DesktopUpdateInstallResult.Failed ->
                                            uiState = DesktopUpdateUiState.Failed(installRes.message)
                                    }
                                }
                            },
                            shape = PhantomDesignTokens.ButtonShape,
                        ) {
                            Text(DesktopStrings.s("update_download_install"))
                        }
                    }

                    is DesktopUpdateUiState.ManualOnly -> {
                        Text(
                            DesktopStrings.s("update_manual_available", state.release.tagName),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedButton(
                            onClick = { browse(state.release.htmlUrl) },
                            shape = PhantomDesignTokens.ButtonShape,
                        ) {
                            Text(DesktopStrings.s("update_manual_download"))
                        }
                    }

                    is DesktopUpdateUiState.Downloading -> {
                        val pct = (state.progress * 100f).toInt().coerceIn(0, 100)
                        Text(DesktopStrings.s("update_downloading", pct), style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                    }

                    DesktopUpdateUiState.ChecksumMismatch -> {
                        Text(
                            DesktopStrings.s("update_checksum_failed"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    is DesktopUpdateUiState.Failed -> {
                        Text(
                            DesktopStrings.s("update_failed", state.message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
