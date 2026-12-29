package com.th0rgal.razrairdrop

import android.app.Notification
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
 * advertising alive while the device is Discoverable, preventing HyperOS's
 * app freezer from freezing the process and tearing down BLE.
 */
class AirDropWakeService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            isRunning = false
            AirDropBleWake.setDiscoverableActive(applicationContext, false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        AirDropIsland.ensureChannels(this)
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
            isRunning = true
        } catch (e: Exception) {
            isRunning = false
            Log.w(TAG, "Failed to enter foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }

        AirDropBleWake.setDiscoverableActive(applicationContext, true)
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, AirDropIsland.CHANNEL_BG_MIN)
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle("隔空投送可被发现")
            .setContentText("附近 Apple 设备可发现并发送到 Xiaomi 15 Pro")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val TAG = "AirDropWakeService"
        private const val NOTIF_ID = 4201
        private const val ACTION_STOP = "com.th0rgal.razrairdrop.WAKE_STOP"

        @Volatile
        var isRunning: Boolean = false

        fun sync(context: Context, active: Boolean) {
            val appCtx = context.applicationContext
            if (active) {
                AirDropBleWake.setDiscoverableActive(appCtx, true)
                if (!isRunning) {
                    val intent = Intent(appCtx, AirDropWakeService::class.java)
                    runCatching {
                        ContextCompat.startForegroundService(appCtx, intent)
                    }.onFailure { e ->
                        Log.w(TAG, "startForegroundService failed; keeping direct BLE wake", e)
                    }
                }
            } else {
                AirDropBleWake.setDiscoverableActive(appCtx, false)
                if (isRunning) {
                    runCatching {
                        appCtx.stopService(Intent(appCtx, AirDropWakeService::class.java))
                    }
                }
            }
        }
    }
}
