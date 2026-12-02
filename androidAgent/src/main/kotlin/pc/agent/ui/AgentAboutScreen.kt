package pc.agent.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import pc.agent.AndroidAppUpdater
import pc.agent.AndroidDownloadResult
import pc.agent.AndroidReleaseCandidate
import pc.agent.AndroidUpdateCheckResult
import pc.agent.R

private sealed interface AndroidUpdateUiState {
    data object Idle : AndroidUpdateUiState
    data object Checking : AndroidUpdateUiState
    data object UpToDate : AndroidUpdateUiState
    data class Available(val release: AndroidReleaseCandidate) : AndroidUpdateUiState
    data class Downloading(val progress: Float) : AndroidUpdateUiState
    data object NeedUnknownSourcesPermission : AndroidUpdateUiState
    data object ChecksumFailed : AndroidUpdateUiState
    data class Failed(val message: String) : AndroidUpdateUiState
}

/**
 * Android 端關於頁：品牌圖標、版號、GitHub 連結、GPL-3.0 授權與程式內更新檢查／下載／FileProvider 安裝。
 */
@Composable
fun AgentAboutScreen(
    updateChannel: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val updater = remember(context) { AndroidAppUpdater(context) }
    val versionName = remember(updater) { updater.currentVersionName() }
    var uiState by remember { mutableStateOf<AndroidUpdateUiState>(AndroidUpdateUiState.Idle) }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(PhantomDesignTokens.SECTION_SPACING_DP.dp),
    ) {
        Text(
            text = stringResource(R.string.nav_about),
            style = MaterialTheme.typography.headlineSmall,
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PhantomBrandIcon(size = 72.dp, contentDescription = stringResource(R.string.app_name))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = stringResource(R.string.about_version, versionName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.about_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.about_license),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedButton(
                    onClick = { openUrl(AndroidAppUpdater.REPO_URL) },
                    shape = PhantomDesignTokens.ButtonShape,
                ) {
                    Text(stringResource(R.string.about_github_btn))
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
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
                        uiState = AndroidUpdateUiState.Checking
                        scope.launch {
                            uiState = when (val res = updater.checkForUpdate(updateChannel)) {
                                AndroidUpdateCheckResult.UpToDate,
                                AndroidUpdateCheckResult.SilentSkip,
                                -> AndroidUpdateUiState.UpToDate

                                is AndroidUpdateCheckResult.UpdateAvailable ->
                                    AndroidUpdateUiState.Available(res.release)

                                is AndroidUpdateCheckResult.Failed ->
                                    AndroidUpdateUiState.Failed(res.message)
                            }
                        }
                    },
                    enabled = uiState !is AndroidUpdateUiState.Checking && uiState !is AndroidUpdateUiState.Downloading,
                    shape = PhantomDesignTokens.ButtonShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.update_check_btn))
                }

                when (val state = uiState) {
                    AndroidUpdateUiState.Idle -> Unit

                    AndroidUpdateUiState.Checking -> {
                        Text(stringResource(R.string.update_checking), style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    AndroidUpdateUiState.UpToDate -> {
                        Text(
                            stringResource(R.string.update_up_to_date),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    is AndroidUpdateUiState.Available -> {
                        Text(
                            stringResource(R.string.update_available, state.release.tagName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (state.release.apkDownloadUrl != null) {
                            Button(
                                onClick = {
                                    if (!updater.canRequestPackageInstalls()) {
                                        uiState = AndroidUpdateUiState.NeedUnknownSourcesPermission
                                        return@Button
                                    }
                                    uiState = AndroidUpdateUiState.Downloading(0f)
                                    scope.launch {
                                        when (
                                            val dl = updater.downloadApk(state.release) { p ->
                                                uiState = AndroidUpdateUiState.Downloading(p)
                                            }
                                        ) {
                                            is AndroidDownloadResult.ReadyToInstall -> {
                                                runCatching {
                                                    context.startActivity(updater.buildInstallIntent(dl.apkFile))
                                                }
                                                uiState = AndroidUpdateUiState.Idle
                                            }

                                            AndroidDownloadResult.ChecksumFailed -> {
                                                uiState = AndroidUpdateUiState.ChecksumFailed
                                            }

                                            is AndroidDownloadResult.Failed -> {
                                                uiState = AndroidUpdateUiState.Failed(dl.message)
                                            }
                                        }
                                    }
                                },
                                shape = PhantomDesignTokens.ButtonShape,
                            ) {
                                Text(stringResource(R.string.update_download_install))
                            }
                        } else if (state.release.htmlUrl.isNotBlank()) {
                            OutlinedButton(
                                onClick = { openUrl(state.release.htmlUrl) },
                                shape = PhantomDesignTokens.ButtonShape,
                            ) {
                                Text(stringResource(R.string.update_manual_download))
                            }
                        }
                    }

                    is AndroidUpdateUiState.Downloading -> {
                        val pct = (state.progress * 100f).toInt().coerceIn(0, 100)
                        Text(stringResource(R.string.update_downloading, pct), style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                    }

                    AndroidUpdateUiState.NeedUnknownSourcesPermission -> {
                        Text(
                            stringResource(R.string.update_unknown_sources_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedButton(
                            onClick = {
                                runCatching { context.startActivity(updater.buildUnknownSourcesSettingsIntent()) }
                            },
                            shape = PhantomDesignTokens.ButtonShape,
                        ) {
                            Text(stringResource(R.string.update_open_unknown_sources))
                        }
                    }

                    AndroidUpdateUiState.ChecksumFailed -> {
                        Text(
                            stringResource(R.string.update_checksum_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    is AndroidUpdateUiState.Failed -> {
                        Text(
                            stringResource(R.string.update_failed, state.message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
