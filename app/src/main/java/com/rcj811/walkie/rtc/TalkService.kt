package com.rcj811.walkie.rtc

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.rcj811.walkie.MainActivity
import com.rcj811.walkie.R
import com.rcj811.walkie.core.ChannelInfo
import com.rcj811.walkie.core.Me
import com.rcj811.walkie.core.Repo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow

/**
 * 前景服務：在通知列常駐，讓螢幕關掉、App 退到背景時還能收聽與說話。
 */
class TalkService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val name = intent?.getStringExtra(EXTRA_NAME) ?: "對講中"
        val n = notification(name)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTI_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTI_ID, n)
            }
        } catch (e: Exception) {
            Log.e("TalkService", "startForeground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (wake == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "walkie:talk").apply {
                setReferenceCounted(false); acquire(12 * 60 * 60 * 1000L)
            }
        }
        if (wifi == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi = wm.createWifiLock(mode, "walkie:wifi").apply { setReferenceCounted(false); acquire() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { wake?.release() }
        runCatching { wifi?.release() }
        wake = null; wifi = null
        super.onDestroy()
    }

    private fun notification(channelName: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "對講連線", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "在頻道中時常駐，確保背景能收聽"
                    setShowBadge(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat_talk)
            .setContentTitle("頻道：$channelName")
            .setContentText("收聽中．點此回到對講畫面")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CH = "talk"
        private const val NOTI_ID = 1
        private const val EXTRA_NAME = "name"

        fun start(ctx: Context, channelName: String) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, TalkService::class.java).putExtra(EXTRA_NAME, channelName))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, TalkService::class.java))
        }
    }
}

/** 管理目前所在的頻道（同一時間只在一個頻道） */
object SessionManager {
    private var engine: RtcEngine? = null
    private var currentChannel: ChannelInfo? = null
    private val bg = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _current = MutableStateFlow<ChannelSession?>(null)
    val current: StateFlow<ChannelSession?> = _current

    fun enter(ctx: Context, ch: ChannelInfo): Boolean {
        val app = ctx.applicationContext
        val channelId = ch.id
        val channelName = ch.name
        if (_current.value?.channelId == channelId) return true
        val me = Me.current() ?: return false
        leave(app)
        val eng = engine ?: RtcEngine(app).also { engine = it }
        AudioRoute.enter(app, speaker = true)
        TalkService.start(app, channelName)
        val s = ChannelSession(app, eng, channelId, channelName, me)
        currentChannel = ch
        _current.value = s
        s.start()
        return true
    }

    fun leave(ctx: Context) {
        val s = _current.value ?: return
        _current.value = null
        s.stop()
        AudioRoute.exit()
        TalkService.stop(ctx.applicationContext)
        // 臨時頻道：最後一個人離開房間，頻道就關閉
        val ch = currentChannel
        currentChannel = null
        if (ch != null && ch.isTemp) bg.launch { runCatching { Repo.closeTempIfEmpty(ch) } }
    }
}
