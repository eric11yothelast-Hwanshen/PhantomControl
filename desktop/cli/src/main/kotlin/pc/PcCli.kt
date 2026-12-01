package pc

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.NoOpCliktCommand
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.int
import kotlinx.coroutines.runBlocking
import pc.core.DeviceStatus
import pc.core.HttpPcClientGateway
import pc.core.PcClientGateway
import pc.core.ServerNotRunningException
import pc.shared.protocol.CommandRegistry
import pc.shared.protocol.ErrorCodes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 幻控 PhantomControl CLI 根指令（薄殼介面，所有業務邏輯由 `desktop:core` 提供）。
 */
class PcCli(
    gateway: PcClientGateway = HttpPcClientGateway(),
) : NoOpCliktCommand(name = "pc") {

    init {
        subcommands(
            DevicesCommand(gateway),
            ShellCommand(gateway),
            TokenCommand(gateway),
        )
    }

    override fun help(context: Context): String = "幻控 PhantomControl 跨裝置控制命令列工具"
}

/**
 * `pc devices`：列出已連線裝置表格（deviceId、型號、線上狀態、最後上線時間）。
 */
class DevicesCommand(
    private val gateway: PcClientGateway,
) : CliktCommand(name = "devices") {

    override fun help(context: Context): String = "列出目前註冊於桌面伺服器的 Android 裝置"

    override fun run() {
        val devices = try {
            runBlocking { gateway.listDevices() }
        } catch (e: ServerNotRunningException) {
            echo(e.message ?: "無法連線至幻控桌面伺服器，請先啟動桌面 App。", err = true)
            throw ProgramResult(1)
        } catch (e: Exception) {
            echo("查詢裝置清單失敗：${e.message}", err = true)
            throw ProgramResult(1)
        }

        if (devices.isEmpty()) {
            echo("目前沒有已連線的裝置。")
            return
        }

        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
        echo(String.format("%-38s %-22s %-8s %s", "DEVICE_ID", "MODEL", "STATUS", "LAST_SEEN"))
        for (device in devices) {
            val model = "${device.deviceInfo.brand} ${device.deviceInfo.model}".trim()
            val statusLabel = when (device.status) {
                DeviceStatus.ONLINE -> "線上"
                DeviceStatus.OFFLINE -> "離線"
                DeviceStatus.CONNECTING -> "連線中"
            }
            val lastSeen = formatter.format(Instant.ofEpochMilli(device.lastPongMs))
            echo(String.format("%-38s %-22s %-8s %s", device.deviceId, model, statusLabel, lastSeen))
        }
    }
}

/**
 * `pc shell <deviceId> <command...>`：在指定裝置上透過常駐 shell 執行指令。
 */
class ShellCommand(
    private val gateway: PcClientGateway,
) : CliktCommand(name = "shell") {

    private val deviceId: String by argument(help = "目標裝置 ID")
    private val commandParts: List<String> by argument(name = "command", help = "要執行的 shell 指令").multiple(required = true)
    private val timeoutMs: Int by option("--timeout", help = "指令逾時毫秒數")
        .int()
        .default(CommandRegistry.DEFAULT_TIMEOUT_MS)

    override fun help(context: Context): String = "對指定裝置執行 shell 指令並回傳輸出與結束碼"

    override fun run() {
        val command = commandParts.joinToString(" ")
        val result = try {
            runBlocking { gateway.execShell(deviceId, command, timeoutMs) }
        } catch (e: ServerNotRunningException) {
            echo(e.message ?: "無法連線至幻控桌面伺服器，請先啟動桌面 App。", err = true)
            throw ProgramResult(1)
        } catch (e: Exception) {
            echo("派發命令失敗：${e.message}", err = true)
            throw ProgramResult(1)
        }

        val stdout = result.stdout.orEmpty()
        val stderr = result.stderr.orEmpty()
        if (stdout.isNotEmpty()) {
            echo(stdout, trailingNewline = false)
        }
        if (stderr.isNotEmpty()) {
            echo(stderr, trailingNewline = false, err = true)
        }

        if (!result.ok) {
            val error = result.error
            if (error != null) {
                val hint = when (error.code) {
                    ErrorCodes.COMMAND_TIMEOUT -> "錯誤：指令執行逾時（${error.message}）"
                    ErrorCodes.CAPABILITY_MISSING -> "錯誤：裝置離線或不支援此命令（${error.message}）"
                    else -> "錯誤（${error.code}）：${error.message}"
                }
                if (stderr.isEmpty() || error.code != ErrorCodes.SHELL_FAILED) {
                    echo(hint, err = true)
                }
            }
            val code = when {
                result.exitCode != null && result.exitCode != 0 -> result.exitCode!!
                result.error?.code == ErrorCodes.COMMAND_TIMEOUT -> 124
                else -> 1
            }
            throw ProgramResult(code)
        }

        val exitCode = result.exitCode ?: 0
        if (exitCode != 0) {
            throw ProgramResult(exitCode)
        }
    }
}

/**
 * `pc token`：顯示本機伺服器驗證 Token 與監聽埠位。
 */
class TokenCommand(
    private val gateway: PcClientGateway,
) : CliktCommand(name = "token") {

    override fun help(context: Context): String = "顯示桌面伺服器驗證 Token 與監聽埠位"

    override fun run() {
        val (token, port) = gateway.getTokenAndPort()
        echo("Token: $token")
        echo("Port:  $port")
    }
}

fun main(args: Array<String>) {
    PcCli().main(args)
}
