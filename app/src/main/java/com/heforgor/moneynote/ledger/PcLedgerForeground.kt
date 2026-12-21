package com.heforgor.moneynote.ledger

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.heforgor.moneynote.MainActivity
import kotlinx.coroutines.*

class PcLedgerForeground : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var monitoring: Job? = null
    private var awake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val server = server(this)
        if (intent?.action != START) {
            server.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        if (monitoring != null) return START_NOT_STICKY
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "PC 가계부", NotificationManager.IMPORTANCE_LOW))
        if (!notificationsAvailable(this) || !pcNetworkGranted(this)) {
            server.stop("PC 연결에는 로컬 네트워크 및 알림 권한이 필요합니다.")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, NOTICE, notification("연결 준비 중"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            awake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MONEYNOTE:PcLedger").apply { acquire(65 * 60_000L) }
            server.start()
            monitoring = scope.launch {
                server.connection.collect { state ->
                    if (!state.active) stopSelf()
                    else if (!notificationsAvailable(this@PcLedgerForeground)) {
                        server.stop("PC 연결 알림이 비활성화되어 연결을 종료했습니다.")
                    } else {
                        val label = when {
                            state.connected -> "PC 연결됨"
                            state.addresses.isNotEmpty() -> "PC 인증 대기 중"
                            else -> "연결 준비 중"
                        }
                        try {
                            manager.notify(NOTICE, notification(label))
                        } catch (_: SecurityException) {
                            server.stop("PC 연결 알림 권한이 해제되었습니다.")
                        }
                    }
                }
            }
        } catch (_: RuntimeException) {
            server.stop("PC 연결 서비스를 시작할 수 없습니다.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(label: String) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_upload)
        .setContentTitle("MONEYNOTE PC 가계부")
        .setContentText(label)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .addAction(0, "연결 종료", PendingIntent.getService(this, 1,
            Intent(this, PcLedgerForeground::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE))
        .build()

    override fun onDestroy() {
        scope.cancel()
        val server = server(this)
        if (server.connection.value.active) server.stop()
        awake?.takeIf { it.isHeld }?.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "pc-ledger"
        private const val NOTICE = 8080
        private const val START = "com.heforgor.moneynote.pc.START"
        private const val STOP = "com.heforgor.moneynote.pc.STOP"
        private var instance: PcLedgerServer? = null

        @Synchronized internal fun server(context: Context): PcLedgerServer =
            instance ?: context.applicationContext.let { PcLedgerServer(it, PcLedgerApi(it)) }.also { instance = it }

        internal fun notificationsAvailable(context: Context): Boolean {
            val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)
            return (android.os.Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) &&
                NotificationManagerCompat.from(context).areNotificationsEnabled() &&
                channel?.importance != NotificationManager.IMPORTANCE_NONE
        }

        internal fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, PcLedgerForeground::class.java).setAction(START))
            } catch (_: RuntimeException) {
                server(context).stop("PC 연결 서비스를 시작할 수 없습니다.")
            }
        }
    }
}
