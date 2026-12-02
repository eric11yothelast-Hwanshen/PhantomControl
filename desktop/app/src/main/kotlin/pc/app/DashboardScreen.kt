package pc.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import pc.core.DeviceSnapshot
import pc.core.DeviceTelemetryHistory
import kotlin.math.roundToInt

/**
 * 戰情室多裝置遙測儀表板（純 Compose Canvas 自繪折線，禁止第三方圖表庫）。
 */
@Composable
fun DashboardScreen(
    devices: List<DeviceSnapshot>,
    histories: Map<String, DeviceTelemetryHistory>,
    modifier: Modifier = Modifier,
) {
    var window by remember { mutableStateOf(TelemetryWindow.REALTIME_60S) }
    val cards = remember(devices, histories, window) {
        DashboardStateMapper.buildDeviceCardUiStates(devices, histories, window)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = DesktopStrings.s("nav_dashboard"),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = DesktopStrings.s("subtitle_dashboard"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TelemetryWindow.entries.forEach { option ->
                    FilterChip(
                        selected = window == option,
                        onClick = { window = option },
                        label = { Text(option.label) },
                    )
                }
            }
        }

        if (cards.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = DesktopStrings.s("dashboard_empty"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 460.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(cards, key = { it.deviceId }) { card ->
                    DeviceTelemetryCard(state = card)
                }
            }
        }
    }
}

@Composable
private fun DeviceTelemetryCard(
    state: DeviceCardUiState,
) {
    val palette = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.inversePrimary,
        MaterialTheme.colorScheme.error,
    )
    val gridColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (state.online) 1f else 0.55f),
        colors = CardDefaults.cardColors(
            containerColor = if (state.online) {
                MaterialTheme.colorScheme.surfaceVariant
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 裝置標頭與狀態
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = state.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusChip(
                        text = state.networkChipLabel,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    StatusChip(
                        text = if (state.online) "線上" else "離線（保留快照）",
                        containerColor = if (state.online) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                        contentColor = if (state.online) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                    )
                }
            }

            // 電池／溫度／電流／GPU 指標列
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val levelStr = state.batteryLevelPct?.let { "$it%" } ?: "--"
                val chargeStr = if (state.charging) "充電中" else "放電"
                val tempStr = state.tempC?.let { "${"%.1f".format(it)}°C" } ?: "--"
                val currStr = state.currentMa?.let { "${it} mA" } ?: "--"
                Text(
                    text = "電量 $levelStr（$chargeStr）｜溫度 $tempStr｜電流 $currStr",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "GPU：${state.gpuLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // CPU 多核心頻率折線圖（Canvas + Path）
            val coreNote = if (state.totalCoreCount > DashboardStateMapper.MAX_DISPLAYED_CORES) {
                "CPU 頻率（前 8 高頻核心 / 共 ${state.totalCoreCount} 核）"
            } else {
                "CPU 各核心頻率（MHz）"
            }
            ChartSectionHeader(
                title = coreNote,
                rightLabel = state.cpuMaxMHz.roundToInt()
                    .takeIf { it > 0 }
                    ?.let { DesktopStrings.s("dashboard_cpu_max_mhz", it) }
                    .orEmpty(),
            )
            CpuLineChart(
                series = state.cpuSeries,
                maxMHz = state.cpuMaxMHz,
                colors = palette,
                gridColor = gridColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp),
            )

            // 電池溫度與電流雙軸折線圖
            ChartSectionHeader(
                title = "電池溫度（左軸 °C）與電流（右軸 mA）",
                rightLabel = "${state.batterySeries.maxTempC.roundToInt()}°C / ${state.batterySeries.maxCurrentMa.roundToInt()} mA",
            )
            BatteryDualAxisChart(
                series = state.batterySeries,
                tempColor = MaterialTheme.colorScheme.error,
                currentColor = MaterialTheme.colorScheme.primary,
                gridColor = gridColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(95.dp),
            )

            // RAM 佔用長條
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "記憶體使用率",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = "${state.ramUsedMb} / ${state.ramTotalMb} MB（${(state.ramUsageFraction * 100f).roundToInt()}%）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = { state.ramUsageFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusChip(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ChartSectionHeader(
    title: String,
    rightLabel: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = title, style = MaterialTheme.typography.labelMedium)
        Text(
            text = rightLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CpuLineChart(
    series: List<CoreFreqSeries>,
    maxMHz: Float,
    colors: List<Color>,
    gridColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(6.dp),
    ) {
        val w = size.width
        val h = size.height
        // 4 條水平網格線
        for (i in 0..3) {
            val y = h * (i / 3f)
            drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1f)
        }

        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        series.forEachIndexed { idx, core ->
            val pts = core.pointsMHz
            if (pts.isEmpty()) return@forEachIndexed
            val color = colors[idx % colors.size]
            val path = Path()
            pts.forEachIndexed { pIdx, mhz ->
                val x = DashboardStateMapper.mapSlotToX(pIdx, pts.size, w)
                val y = DashboardStateMapper.mapValueToY(mhz, 0f, maxMHz, h)
                if (pIdx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (pts.size == 1) {
                val x = DashboardStateMapper.mapSlotToX(0, 1, w)
                val y = DashboardStateMapper.mapValueToY(pts[0], 0f, maxMHz, h)
                drawCircle(color = color, radius = 3.dp.toPx(), center = Offset(x, y))
            } else {
                drawPath(path = path, color = color, style = stroke)
            }
        }
    }
}

@Composable
private fun BatteryDualAxisChart(
    series: BatteryDualSeries,
    tempColor: Color,
    currentColor: Color,
    gridColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(6.dp),
    ) {
        val w = size.width
        val h = size.height
        for (i in 0..3) {
            val y = h * (i / 3f)
            drawLine(color = gridColor, start = Offset(0f, y), end = Offset(w, y), strokeWidth = 1f)
        }

        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

        if (series.tempC.size >= 2) {
            val tempPath = Path()
            series.tempC.forEachIndexed { idx, temp ->
                val x = DashboardStateMapper.mapSlotToX(idx, series.tempC.size, w)
                val y = DashboardStateMapper.mapValueToY(temp, series.minTempC, series.maxTempC, h)
                if (idx == 0) tempPath.moveTo(x, y) else tempPath.lineTo(x, y)
            }
            drawPath(path = tempPath, color = tempColor, style = stroke)
        }

        if (series.currentMa.size >= 2) {
            val currPath = Path()
            series.currentMa.forEachIndexed { idx, curr ->
                val x = DashboardStateMapper.mapSlotToX(idx, series.currentMa.size, w)
                val y = DashboardStateMapper.mapValueToY(curr, series.minCurrentMa, series.maxCurrentMa, h)
                if (idx == 0) currPath.moveTo(x, y) else currPath.lineTo(x, y)
            }
            drawPath(path = currPath, color = currentColor, style = stroke)
        }
    }
}
