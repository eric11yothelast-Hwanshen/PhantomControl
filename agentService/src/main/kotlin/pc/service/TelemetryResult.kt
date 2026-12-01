package pc.service

import android.os.Parcel
import android.os.Parcelable

/**
 * 單顆 CPU 核心硬體遙測結果（AIDL Parcelable）。
 */
data class CpuCore(
    val core: Int,
    val freqKHz: Int,
    val loadPct: Double,
    val minFreqKHz: Int = 0,
    val maxFreqKHz: Int = 0,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(core)
        dest.writeInt(freqKHz)
        dest.writeDouble(loadPct)
        dest.writeInt(minFreqKHz)
        dest.writeInt(maxFreqKHz)
    }

    companion object CREATOR : Parcelable.Creator<CpuCore> {
        override fun createFromParcel(source: Parcel): CpuCore = CpuCore(
            core = source.readInt(),
            freqKHz = source.readInt(),
            loadPct = source.readDouble(),
            minFreqKHz = source.readInt(),
            maxFreqKHz = source.readInt(),
        )

        override fun newArray(size: Int): Array<CpuCore?> = arrayOfNulls(size)
    }
}

/**
 * GPU 硬體遙測結果（讀不到節點時欄位為 null）。
 */
data class GpuInfo(
    val freqKHz: Int?,
    val loadPct: Double?,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        if (freqKHz != null) {
            dest.writeInt(1)
            dest.writeInt(freqKHz)
        } else {
            dest.writeInt(0)
        }
        if (loadPct != null) {
            dest.writeInt(1)
            dest.writeDouble(loadPct)
        } else {
            dest.writeInt(0)
        }
    }

    companion object CREATOR : Parcelable.Creator<GpuInfo> {
        override fun createFromParcel(source: Parcel): GpuInfo {
            val freqKHz = if (source.readInt() != 0) source.readInt() else null
            val loadPct = if (source.readInt() != 0) source.readDouble() else null
            return GpuInfo(freqKHz = freqKHz, loadPct = loadPct)
        }

        override fun newArray(size: Int): Array<GpuInfo?> = arrayOfNulls(size)
    }
}

/**
 * 電池遙測結果（tempDeciC 單位 0.1°C；currentMa 正=放電、負=充電）。
 */
data class BatteryInfo(
    val tempDeciC: Int,
    val currentMa: Int,
    val voltageMv: Int,
    val levelPct: Int,
    val charging: Boolean,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(tempDeciC)
        dest.writeInt(currentMa)
        dest.writeInt(voltageMv)
        dest.writeInt(levelPct)
        dest.writeInt(if (charging) 1 else 0)
    }

    companion object CREATOR : Parcelable.Creator<BatteryInfo> {
        override fun createFromParcel(source: Parcel): BatteryInfo = BatteryInfo(
            tempDeciC = source.readInt(),
            currentMa = source.readInt(),
            voltageMv = source.readInt(),
            levelPct = source.readInt(),
            charging = source.readInt() != 0,
        )

        override fun newArray(size: Int): Array<BatteryInfo?> = arrayOfNulls(size)
    }
}

/**
 * 記憶體遙測結果（單位 MB）。
 */
data class MemInfo(
    val totalMb: Int,
    val availableMb: Int,
) : Parcelable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(totalMb)
        dest.writeInt(availableMb)
    }

    companion object CREATOR : Parcelable.Creator<MemInfo> {
        override fun createFromParcel(source: Parcel): MemInfo = MemInfo(
            totalMb = source.readInt(),
            availableMb = source.readInt(),
        )

        override fun newArray(size: Int): Array<MemInfo?> = arrayOfNulls(size)
    }
}

/**
 * 完整單幀硬體遙測結果，透過 AIDL 從 `agentService` 傳回 `androidAgent`。
 */
data class TelemetryResult(
    val cpuCores: Array<CpuCore>,
    val gpu: GpuInfo?,
    val battery: BatteryInfo,
    val mem: MemInfo,
    val netType: String,
    val cellularGen: String? = null,
) : Parcelable {

    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(cpuCores.size)
        for (core in cpuCores) {
            core.writeToParcel(dest, flags)
        }
        if (gpu != null) {
            dest.writeInt(1)
            gpu.writeToParcel(dest, flags)
        } else {
            dest.writeInt(0)
        }
        battery.writeToParcel(dest, flags)
        mem.writeToParcel(dest, flags)
        dest.writeString(netType)
        dest.writeString(cellularGen)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TelemetryResult) return false
        return cpuCores.contentEquals(other.cpuCores) &&
            gpu == other.gpu &&
            battery == other.battery &&
            mem == other.mem &&
            netType == other.netType &&
            cellularGen == other.cellularGen
    }

    override fun hashCode(): Int {
        var result = cpuCores.contentHashCode()
        result = 31 * result + (gpu?.hashCode() ?: 0)
        result = 31 * result + battery.hashCode()
        result = 31 * result + mem.hashCode()
        result = 31 * result + netType.hashCode()
        result = 31 * result + (cellularGen?.hashCode() ?: 0)
        return result
    }

    companion object CREATOR : Parcelable.Creator<TelemetryResult> {
        override fun createFromParcel(source: Parcel): TelemetryResult {
            val coreCount = source.readInt().coerceAtLeast(0)
            val cores = Array(coreCount) { CpuCore.createFromParcel(source) }
            val gpu = if (source.readInt() != 0) GpuInfo.createFromParcel(source) else null
            val battery = BatteryInfo.createFromParcel(source)
            val mem = MemInfo.createFromParcel(source)
            val netType = source.readString() ?: "none"
            val cellularGen = source.readString()
            return TelemetryResult(
                cpuCores = cores,
                gpu = gpu,
                battery = battery,
                mem = mem,
                netType = netType,
                cellularGen = cellularGen,
            )
        }

        override fun newArray(size: Int): Array<TelemetryResult?> = arrayOfNulls(size)
    }
}
