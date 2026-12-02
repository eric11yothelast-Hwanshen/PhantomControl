package pc.agent.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import pc.agent.R

/**
 * 四大手機廠牌「受限設定」與背景保活分流項目（G1）。
 */
enum class OemGuideBrand(
    @StringRes val labelRes: Int,
    @StringRes val guideRes: Int,
) {
    XIAOMI(R.string.oem_xiaomi_label, R.string.oem_xiaomi_guide),
    SAMSUNG(R.string.oem_samsung_label, R.string.oem_samsung_guide),
    OPPO(R.string.oem_oppo_label, R.string.oem_oppo_guide),
    VIVO(R.string.oem_vivo_label, R.string.oem_vivo_guide),
}

/**
 * 新手引導 4 步驟純 Kotlin 狀態機（可由 JVM 單元測試直接驗證前進／返回／略過／完成）。
 */
data class OnboardingFlowState(
    val stepIndex: Int = 0,
    val completed: Boolean = false,
) {
    val totalSteps: Int get() = TOTAL_STEPS
    val isFirstStep: Boolean get() = stepIndex <= 0
    val isLastStep: Boolean get() = stepIndex >= TOTAL_STEPS - 1

    fun next(): OnboardingFlowState = if (isLastStep) {
        copy(completed = true)
    } else {
        copy(stepIndex = (stepIndex + 1).coerceAtMost(TOTAL_STEPS - 1))
    }

    fun prev(): OnboardingFlowState = copy(stepIndex = (stepIndex - 1).coerceAtLeast(0))

    fun skip(): OnboardingFlowState = copy(completed = true)

    companion object {
        const val TOTAL_STEPS: Int = 4
    }
}

/**
 * 首次啟動 4 步驟新手引導覆蓋層（改寫自幻訊 Onboarding 模式，對齊幻控架構）：
 * ① 歡迎與權限說明
 * ② Shizuku 安裝／授權 ＋ 四廠牌受限設定分流引導（小米 10 秒倒數、Samsung Auto Blocker、OPPO、vivo）
 * ③ 掃 QR 快速連線（對接 P5-01）
 * ④ 完成
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingOverlay(
    onComplete: () -> Unit,
    onInstallShizuku: () -> Unit,
    onStartOrAuthorizeShizuku: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onScanQr: () -> Unit,
) {
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    var selectedBrand by rememberSaveable { mutableStateOf(OemGuideBrand.XIAOMI) }
    val state = remember(stepIndex) { OnboardingFlowState(stepIndex = stepIndex) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f))
            .safeDrawingPadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.onboarding_step_indicator,
                            state.stepIndex + 1,
                            state.totalSteps,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    TextButton(onClick = onComplete) {
                        Text(stringResource(R.string.onboarding_skip))
                    }
                }

                LinearProgressIndicator(
                    progress = { (state.stepIndex + 1).toFloat() / state.totalSteps.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                )

                when (state.stepIndex) {
                    0 -> {
                        Text(
                            text = stringResource(R.string.onboarding_step1_title),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.onboarding_step1_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    1 -> {
                        Text(
                            text = stringResource(R.string.onboarding_step2_title),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.onboarding_step2_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OemGuideBrand.entries.forEach { brand ->
                                FilterChip(
                                    selected = selectedBrand == brand,
                                    onClick = { selectedBrand = brand },
                                    label = { Text(stringResource(brand.labelRes)) },
                                )
                            }
                        }
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            ),
                        ) {
                            Text(
                                text = stringResource(selectedBrand.guideRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = onInstallShizuku,
                                shape = PhantomDesignTokens.ButtonShape,
                            ) {
                                Text(stringResource(R.string.shizuku_install_btn))
                            }
                            Button(
                                onClick = onStartOrAuthorizeShizuku,
                                shape = PhantomDesignTokens.ButtonShape,
                            ) {
                                Text(stringResource(R.string.shizuku_authorize_btn))
                            }
                            OutlinedButton(
                                onClick = onOpenAppSettings,
                                shape = PhantomDesignTokens.ButtonShape,
                            ) {
                                Text(stringResource(R.string.btn_open_app_settings))
                            }
                        }
                    }

                    2 -> {
                        Text(
                            text = stringResource(R.string.onboarding_step3_title),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.onboarding_step3_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                onComplete()
                                onScanQr()
                            },
                            shape = PhantomDesignTokens.ButtonShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.btn_scan_qr))
                        }
                    }

                    else -> {
                        Text(
                            text = stringResource(R.string.onboarding_step4_title),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.onboarding_step4_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!state.isFirstStep) {
                        OutlinedButton(
                            onClick = { stepIndex = state.prev().stepIndex },
                            shape = PhantomDesignTokens.ButtonShape,
                        ) {
                            Text(stringResource(R.string.onboarding_prev))
                        }
                    } else {
                        Spacer(Modifier.height(1.dp))
                    }

                    Button(
                        onClick = {
                            if (state.isLastStep) {
                                onComplete()
                            } else {
                                stepIndex = state.next().stepIndex
                            }
                        },
                        shape = PhantomDesignTokens.ButtonShape,
                    ) {
                        Text(
                            stringResource(
                                if (state.isLastStep) R.string.onboarding_finish else R.string.onboarding_next,
                            ),
                        )
                    }
                }
            }
        }
    }
}
