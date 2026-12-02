package pc.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 背景保持連線前景服務狀態機（純 Kotlin，供單元測試驗證）。
 */
sealed interface ForegroundServiceState {
    data object Stopped : ForegroundServiceState
    data class Running(val statusText: String) : ForegroundServiceState
    data class StartFailed(val reason: String) : ForegroundServiceState
}

class ForegroundServiceStateMachine {
    private val _state = MutableStateFlow<ForegroundServiceState>(ForegroundServiceState.Stopped)
    val state: StateFlow<ForegroundServiceState> = _state.asStateFlow()

    fun onStartSucceeded(statusText: String) {
        _state.value = ForegroundServiceState.Running(statusText)
    }

    fun onStatusUpdated(statusText: String) {
        if (_state.value is ForegroundServiceState.Running) {
            _state.value = ForegroundServiceState.Running(statusText)
        }
    }

    fun onStartFailed(reason: String) {
        _state.value = ForegroundServiceState.StartFailed(reason)
    }

    fun onStopped() {
        _state.value = ForegroundServiceState.Stopped
    }
}

/**
 * 幻控 Android Agent 背景保持連線前景服務：
 * - 採用 `connectedDevice` 前景服務類型（避開 Android 15 `dataSync` 6 小時累積上限）。
 * - `startForeground` 全程包 try/catch（含 `ForegroundServiceStartNotAllowedException`），絕不崩潰。
 * - 通知權限被拒時不影響服務運作；關閉設定時正確 `stopForeground` 與 `stopSelf`。
 */
class AgentForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForegroundCompat()
            stateMachine.onStopped()
            stopSelf()
            return START_NOT_STICKY
        }

        val statusText = intent?.getStringExtra(EXTRA_STATUS_TEXT)
            ?.takeIf { it.isNotBlank() }
            ?: getString(R.string.fgs_notif_running)

        ensureNotificationChannel()
        val notification = buildNotification(statusText)

        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrElse { err ->
            stateMachine.onStartFailed(err.message ?: err::class.simpleName.orEmpty())
            stopSelf()
            false
        }

        if (started) {
            stateMachine.onStartSucceeded(statusText)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopForegroundCompat()
        stateMachine.onStopped()
        super.onDestroy()
    }

    private fun stopForegroundCompat() {
        runCatching {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.fgs_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.fgs_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(statusText: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID: String = "pc_keep_alive"
        const val NOTIFICATION_ID: Int = 48071
        const val ACTION_START_OR_UPDATE: String = "pc.agent.action.FGS_START"
        const val ACTION_STOP: String = "pc.agent.action.FGS_STOP"
        const val EXTRA_STATUS_TEXT: String = "extra_status_text"

        val stateMachine = ForegroundServiceStateMachine()

        fun startOrUpdate(context: Context, statusText: String) {
            val intent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_STATUS_TEXT, statusText)
            }
            runCatching {
                context.startForegroundService(intent)
            }.onFailure { err ->
                stateMachine.onStartFailed(err.message ?: err::class.simpleName.orEmpty())
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AgentForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
            stateMachine.onStopped()
        }
    }
}
