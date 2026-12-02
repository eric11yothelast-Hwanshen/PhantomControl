package pc.agent

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import pc.shared.protocol.EventKeyPressed
import java.util.UUID

/**
 * 免無障礙藍牙媒體鍵攔截橋接器：
 * 使用 Android 原生 `android.media.session.MediaSession`（零額外依賴），
 * 捕捉 `Intent.ACTION_MEDIA_BUTTON` 並透過 [MediaKeyInterpreter] 判定單擊／雙擊／長按後回報 `event.keyPressed`。
 *
 * 平台限制：當其他媒體 App 正在積極播放時，Android 系統會將媒體鍵優先導向該 App。
 */
class MediaKeySessionBridge(
    private val context: Context,
    private val deviceIdProvider: () -> String,
    private val onKeyPressed: (EventKeyPressed) -> Unit,
    private val interpreter: MediaKeyInterpreter = MediaKeyInterpreter(),
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSession: MediaSession? = null

    private val flushRunnable = Runnable {
        interpreter.flushPending()?.let { emitGesture(it) }
    }

    fun start() {
        if (mediaSession != null) return
        val session = MediaSession(context, "PhantomControlKeyMapper")
        session.setCallback(
            object : MediaSession.Callback() {
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    if (mediaButtonIntent.action != Intent.ACTION_MEDIA_BUTTON) return false
                    val keyEvent: KeyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    } ?: return false

                    val keyName = KeyEvent.keyCodeToString(keyEvent.keyCode)
                    when (keyEvent.action) {
                        KeyEvent.ACTION_DOWN -> {
                            if (keyEvent.repeatCount == 0) {
                                mainHandler.removeCallbacks(flushRunnable)
                                interpreter.onKeyDown(keyName)
                            }
                        }
                        KeyEvent.ACTION_UP -> {
                            val result = interpreter.onKeyUp(keyName)
                            if (result != null) {
                                mainHandler.removeCallbacks(flushRunnable)
                                emitGesture(result)
                            } else {
                                mainHandler.removeCallbacks(flushRunnable)
                                mainHandler.postDelayed(
                                    flushRunnable,
                                    MediaKeyInterpreter.DEFAULT_DOUBLE_CLICK_WINDOW_MS + 20L,
                                )
                            }
                        }
                    }
                    return true
                }
            },
            mainHandler,
        )

        val state = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS,
            )
            .setState(PlaybackState.STATE_PAUSED, 0L, 1.0f)
            .build()
        session.setPlaybackState(state)
        session.isActive = true
        mediaSession = session
    }

    fun stop() {
        mainHandler.removeCallbacks(flushRunnable)
        interpreter.reset()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
    }

    private fun emitGesture(gesture: InterpretedKeyGesture) {
        val now = System.currentTimeMillis()
        onKeyPressed(
            EventKeyPressed(
                msgId = UUID.randomUUID().toString(),
                deviceId = deviceIdProvider(),
                ts = now,
                keyCode = gesture.keyCode,
                comboId = gesture.gesture.name,
                deviceTs = gesture.eventTs,
            ),
        )
    }
}
