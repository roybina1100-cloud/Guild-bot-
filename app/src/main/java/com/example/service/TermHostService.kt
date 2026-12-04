package com.example.service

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.engine.BotRuntimeController
import com.example.engine.EngineStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class TermHostService : Service() {

    companion object {
        const val CHANNEL_ID = "sr_termhost_engine"
        const val NOTIFICATION_ID = 2401
        const val ACTION_START = "com.example.service.ACTION_START"
        const val ACTION_STOP = "com.example.service.ACTION_STOP"
        const val EXTRA_REGION = "extra_region"
        const val EXTRA_CLAN_ID = "extra_clan_id"

        fun startService(context: Context, region: String, clanId: String) {
            val intent = Intent(context, TermHostService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_REGION, region)
                putExtra(EXTRA_CLAN_ID, clanId)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stopService(context: Context) {
            runCatching {
                context.stopService(Intent(context, TermHostService::class.java))
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = BotRuntimeController.getInstance(applicationContext)
        if (intent?.action == ACTION_STOP) {
            controller.stopEngine()
            releaseWakeLock()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val region = intent?.getStringExtra(EXTRA_REGION) ?: "BD"
        val clanId = intent?.getStringExtra(EXTRA_CLAN_ID) ?: ""
        controller.setConfiguredRegionAndClan(region, clanId)

        val initialNotif = buildNotification("Active • Standby", 0, 0)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        val startedForeground = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotif, fgsType)
        }.isSuccess
        if (!startedForeground) {
            runCatching {
                val nm = ContextCompat.getSystemService(this, NotificationManager::class.java)
                nm?.notify(NOTIFICATION_ID, initialNotif)
            }
        }
        runCatching { acquireWakeLock() }

        if (observerJob == null) {
            observerJob = serviceScope.launch {
                val nm = ContextCompat.getSystemService(this@TermHostService, NotificationManager::class.java)
                controller.state.collectLatest { snapshot ->
                    val statusText = when (snapshot.engineStatus) {
                        EngineStatus.RUNNING -> "Live • ${snapshot.activeSquadCount} Squad(s) • ${snapshot.activeUdpMatches} UDP"
                        EngineStatus.WAITING_INPUT -> "Waiting for console input (${snapshot.activeRegion})"
                        EngineStatus.IDLE -> "Ready (${snapshot.activeRegion})"
                        EngineStatus.PAUSED -> "Stopped"
                    }
                    nm?.notify(
                        NOTIFICATION_ID,
                        buildNotification(statusText, snapshot.gloryCount, snapshot.matchesCompleted)
                    )
                }
            }
        }
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        BotRuntimeController.getInstance(applicationContext).stopEngine()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = ContextCompat.getSystemService(this, PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SRTermHost::EngineWakeLock").apply {
            setReferenceCounted(false)
            acquire(24 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            ContextCompat.getSystemService(this, NotificationManager::class.java)
                ?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String, glory: Int, matches: Int): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TermHostService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_terminal)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("$statusText | Glory: $glory | Matches: $matches")
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.action_stop), stopPending)
            .build()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
