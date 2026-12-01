package pc.agent

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import androidx.window.layout.WindowMetricsCalculator
import pc.shared.protocol.DeviceInfo

/**
 * 擷取 Android 裝置硬體與系統資訊，供 `agent.hello` 上報使用。
 */
class DeviceInfoProvider(private val context: Context) {

    fun collect(): DeviceInfo {
        val appContext = context.applicationContext
        val bounds = runCatching {
            WindowMetricsCalculator.getOrCreate().computeMaximumWindowMetrics(appContext).bounds
        }.getOrNull()
        val screenSize = if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            "${bounds.width()}x${bounds.height()}"
        } else {
            val metrics = appContext.resources.displayMetrics
            "${metrics.widthPixels}x${metrics.heightPixels}"
        }

        val isTablet = appContext.resources.configuration.smallestScreenWidthDp >= TABLET_MIN_SW_DP
        val batteryCapacityMah = estimateBatteryCapacityMah(appContext)

        return DeviceInfo(
            model = Build.MODEL.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            androidVersion = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            screenSize = screenSize,
            isTablet = isTablet,
            batteryCapacityMah = batteryCapacityMah,
        )
    }

    private fun estimateBatteryCapacityMah(context: Context): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return 0
        val chargeCounterUah = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val levelPct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return computeBatteryCapacityMah(chargeCounterUah, levelPct)
    }

    companion object {
        private const val TABLET_MIN_SW_DP = 600

        /**
         * 依 `BATTERY_PROPERTY_CHARGE_COUNTER`（µAh）與剩餘電量百分比換算電池總容量（mAh）。
         */
        fun computeBatteryCapacityMah(chargeCounterUah: Int, levelPct: Int): Int {
            if (chargeCounterUah <= 0 || levelPct !in 1..100) return 0
            val currentMah = chargeCounterUah / 1000.0
            return (currentMah * 100.0 / levelPct).toInt()
        }
    }
}
