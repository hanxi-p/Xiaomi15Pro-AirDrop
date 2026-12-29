package com.th0rgal.razrairdrop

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service (connectedDevice) that keeps Apple Continuity BLE wake
 * advertising alive while the Razr is Discoverable, preventing Android 15 /
 * Motorola's app freezer from freezing the process and tearing down BLE.
 */
class AirDropWakeService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AirDropBleWake.stopInternal()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to enter foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }

        val lowPower = intent?.getBooleanExtra(EXTRA_LOW_POWER, false) ?: false
        AirDropBleWake.startInternal(applicationContext, lowPower)
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.deleteNotificationChannel("airdrop_discoverable") }
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "隔空投送可被发现",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "保持蓝牙唤醒以便附近 Apple 设备发现本机"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle("隔空投送可被发现")
            .setContentText("附近 Apple 设备可发现并发送到 Xiaomi 15 Pro")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val TAG = "AirDropWakeService"
        private const val CHANNEL_ID = "airdrop_discoverable_v2"
        private const val NOTIF_ID = 4201
        private const val ACTION_STOP = "com.th0rgal.razrairdrop.WAKE_STOP"
        private const val EXTRA_LOW_POWER = "low_power"

        fun sync(context: Context, active: Boolean, lowPower: Boolean) {
            val appCtx = context.applicationContext
            if (active) {
                val intent = Intent(appCtx, AirDropWakeService::class.java)
                    .putExtra(EXTRA_LOW_POWER, lowPower)
                runCatching {
                    ContextCompat.startForegroundService(appCtx, intent)
                }.onFailure { e ->
                    Log.w(TAG, "startForegroundService failed; falling back to direct BLE", e)
                    AirDropBleWake.startInternal(appCtx, lowPower)
                }
            } else {
                val intent = Intent(appCtx, AirDropWakeService::class.java).setAction(ACTION_STOP)
                runCatching { appCtx.stopService(intent) }
                AirDropBleWake.stopInternal()
            }
        }
    }
}
