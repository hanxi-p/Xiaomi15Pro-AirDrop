package com.th0rgal.razrairdrop

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.security.SecureRandom

/**
 * Broadcasts the standard Apple Continuity AirDrop BLE wake-up advertisement
 * (Apple Company ID 0x004C, Type 0x05, Length 0x12, Version 0x03) so nearby
 * iPhones/iPads/Macs wake their AWDL radio and respond to AirDrop discovery.
 */
object AirDropBleWake {
    private const val TAG = "AirDropBleWake"
    private const val APPLE_COMPANY_ID = 0x004C
    private const val SHARE_REFRESH_MS = 3_000L
    private const val DISCOVERABLE_REFRESH_MS = 8_000L
    private const val RETRY_AFTER_FAILURE_MS = 2_000L
    private val rng = SecureRandom()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var refreshAppContext: Context? = null
    private val refreshRunnable = object : Runnable {
        override fun run() {
            val ctx: Context
            val isShare: Boolean
            val intervalMs: Long
            synchronized(lock) {
                if (!shareActive && !discoverableActive) return
                ctx = refreshAppContext ?: return
                isShare = shareActive
                intervalMs = if (isShare) SHARE_REFRESH_MS else DISCOVERABLE_REFRESH_MS
                if (activeCallback != null) {
                    stopLocked()
                }
                startLocked(ctx, lowPower = !isShare)
            }
            mainHandler.postDelayed(this, intervalMs)
        }
    }

    private fun scheduleRefreshLocked(appContext: Context) {
        refreshAppContext = appContext
        mainHandler.removeCallbacks(refreshRunnable)
        when {
            shareActive -> mainHandler.postDelayed(refreshRunnable, SHARE_REFRESH_MS)
            discoverableActive -> mainHandler.postDelayed(refreshRunnable, DISCOVERABLE_REFRESH_MS)
        }
    }

    private fun cancelRefreshLocked() {
        mainHandler.removeCallbacks(refreshRunnable)
        refreshAppContext = null
    }

    // Apple Continuity AirDrop BLE-5 advert layout (matches omdrop-owl proto/ble.rs):
    // [0..1]=0x05,0x12  [2]=0x40  [3..5]=random 3-byte tag  [6..9]=0x00
    // [10]=0x03 (VERSION_3)  [11..18]=contact hashes (0=Everyone)  [19]=0x00
    private fun buildWakePayload(): ByteArray {
        val tag = ByteArray(3)
        rng.nextBytes(tag)
        return byteArrayOf(
            0x05, 0x12,
            0x40, tag[0], tag[1], tag[2],
            0x00, 0x00, 0x00, 0x00,
            0x03,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00,
        )
    }

    private val lock = Any()
    private var advertiser: BluetoothLeAdvertiser? = null
    private var activeCallback: AdvertiseCallback? = null
    private var activeLowPower: Boolean? = null
    private var shareActive: Boolean = false
    private var discoverableActive: Boolean = false

    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    fun setShareActive(context: Context, active: Boolean): Boolean = synchronized(lock) {
        shareActive = active
        if (!active) cancelRefreshLocked()
        syncLocked(context.applicationContext)
    }

    /**
     * Restart BLE wake advertising with a fresh random 3-byte tag (BLE-5) so nearby
     * Apple devices immediately re-open port 8770 when ShareActivity opens, even if
     * background AirDrop receive advertising was already running.
     */
    fun pulseShareWake(context: Context): Boolean = synchronized(lock) {
        shareActive = true
        val appContext = context.applicationContext
        if (activeCallback != null) {
            stopLocked()
        }
        val ok = startLocked(appContext, lowPower = false)
        scheduleRefreshLocked(appContext)
        ok
    }

    fun setDiscoverableActive(context: Context, active: Boolean): Boolean = synchronized(lock) {
        discoverableActive = active
        syncLocked(context.applicationContext)
    }

    internal fun startInternal(context: Context, lowPower: Boolean = false): Boolean = synchronized(lock) {
        startLocked(context.applicationContext, lowPower)
    }

    internal fun stopInternal() = synchronized(lock) {
        stopLocked()
    }

    fun start(context: Context, lowPower: Boolean = false): Boolean = synchronized(lock) {
        startLocked(context.applicationContext, lowPower)
    }

    fun stop() = synchronized(lock) {
        shareActive = false
        discoverableActive = false
        cancelRefreshLocked()
        stopLocked()
    }

    private fun syncLocked(appContext: Context): Boolean = when {
        shareActive || discoverableActive -> {
            val ok = startLocked(appContext, lowPower = !shareActive)
            scheduleRefreshLocked(appContext)
            ok
        }
        else -> {
            cancelRefreshLocked()
            stopLocked()
            false
        }
    }

    private fun startLocked(appContext: Context, lowPower: Boolean): Boolean {
        if (!hasPermission(appContext)) {
            Log.w(TAG, "BLUETOOTH_ADVERTISE not granted; skipping Apple BLE wake")
            stopLocked()
            return false
        }

        val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Log.w(TAG, "Bluetooth adapter disabled; skipping Apple BLE wake")
            advertiser = null
            activeCallback = null
            activeLowPower = null
            return false
        }

        if (activeCallback != null && activeLowPower == lowPower) {
            return true
        }
        if (activeCallback != null) {
            stopLocked()
        }

        val adv = adapter.bluetoothLeAdvertiser ?: run {
            Log.w(TAG, "BLE advertising unsupported on this adapter")
            return false
        }

        val advertiseMode = if (lowPower) {
            AdvertiseSettings.ADVERTISE_MODE_BALANCED
        } else {
            AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
        }
        val txPowerLevel = AdvertiseSettings.ADVERTISE_TX_POWER_HIGH

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(advertiseMode)
            .setTxPowerLevel(txPowerLevel)
            .setConnectable(false)
            .setTimeout(0)
            .build()

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addManufacturerData(APPLE_COMPANY_ID, buildWakePayload())
            .build()

        val modeLabel = if (lowPower) "balanced/medium" else "low-latency/high"
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                Log.i(TAG, "Apple AirDrop BLE wake advertising started ($modeLabel)")
            }

            override fun onStartFailure(errorCode: Int) {
                Log.w(TAG, "Apple AirDrop BLE wake advertising failed ($modeLabel): code=$errorCode")
                synchronized(lock) {
                    if (activeCallback === this) {
                        advertiser = null
                        activeCallback = null
                        activeLowPower = null
                    }
                    if (shareActive || discoverableActive) {
                        mainHandler.removeCallbacks(refreshRunnable)
                        mainHandler.postDelayed(refreshRunnable, RETRY_AFTER_FAILURE_MS)
                    }
                }
            }
        }

        return runCatching {
            @Suppress("MissingPermission")
            adv.startAdvertising(settings, data, cb)
            advertiser = adv
            activeCallback = cb
            activeLowPower = lowPower
            true
        }.getOrElse { e ->
            Log.w(TAG, "Failed to start BLE wake advertising ($modeLabel)", e)
            false
        }
    }

    private fun stopLocked() {
        val adv = advertiser
        val cb = activeCallback
        advertiser = null
        activeCallback = null
        activeLowPower = null
        if (adv != null && cb != null) {
            runCatching {
                @Suppress("MissingPermission")
                adv.stopAdvertising(cb)
                Log.i(TAG, "Apple AirDrop BLE wake advertising stopped")
            }
        }
    }
}
