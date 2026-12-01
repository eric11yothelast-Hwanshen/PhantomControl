package pc.core

import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import pc.shared.protocol.AppOpEntry
import pc.shared.protocol.AppOpsQueryResult
import pc.shared.protocol.AppOpsSetArgs
import pc.shared.protocol.AppPackageArgs
import pc.shared.protocol.CmdResult
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.EnvelopeCodec
import pc.shared.protocol.ProcSnapshotArgs
import pc.shared.protocol.ProcSnapshotResult
import pc.shared.protocol.ProcessMemoryEntry

/**
 * 行程與 AppOps 管理核心服務（薄殼封裝 [CommandRouter] 命令派發與解碼）。
 */
class ProcessControlService(
    private val commandRouter: CommandRouter,
) {
    suspend fun getProcesses(deviceId: String): Pair<CmdResult, List<ProcessMemoryEntry>> {
        val args = EnvelopeCodec.json.encodeToJsonElement(ProcSnapshotArgs(scope = "meminfo")).jsonObject
        val result = commandRouter.dispatch(deviceId, CommandRegistry.PROC_SNAPSHOT, args)
        val processes = if (result.ok && result.data != null) {
            runCatching {
                EnvelopeCodec.json.decodeFromJsonElement<ProcSnapshotResult>(result.data!!).processes
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return result to processes
    }

    suspend fun forceStop(deviceId: String, packageName: String): CmdResult {
        val args = EnvelopeCodec.json.encodeToJsonElement(AppPackageArgs(packageName = packageName)).jsonObject
        return commandRouter.dispatch(deviceId, CommandRegistry.APP_FORCE_STOP, args)
    }

    suspend fun queryAppOps(deviceId: String, packageName: String): Pair<CmdResult, List<AppOpEntry>> {
        val args = EnvelopeCodec.json.encodeToJsonElement(AppPackageArgs(packageName = packageName)).jsonObject
        val result = commandRouter.dispatch(deviceId, CommandRegistry.APPOPS_QUERY, args)
        val ops = if (result.ok && result.data != null) {
            runCatching {
                EnvelopeCodec.json.decodeFromJsonElement<AppOpsQueryResult>(result.data!!).ops
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return result to ops
    }

    suspend fun setAppOp(
        deviceId: String,
        packageName: String,
        op: String,
        mode: String,
    ): CmdResult {
        val args = EnvelopeCodec.json.encodeToJsonElement(
            AppOpsSetArgs(packageName = packageName, op = op, mode = mode),
        ).jsonObject
        return commandRouter.dispatch(deviceId, CommandRegistry.APPOPS_SET, args)
    }
}
