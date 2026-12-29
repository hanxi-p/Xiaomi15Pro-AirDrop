package com.th0rgal.razrairdrop

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class BleAppleDevice(
    val id: String,
    val bleAddress: String,
    val localName: String,
    val rssi: Int,
    val isAirDropActive: Boolean,
    val kind: DeviceKind,
    val activityHint: String,
    val lastSeenMs: Long,
) {
    val proximityLabel: String
        get() = when {
            rssi >= -45 -> "极近"
            rssi >= -65 -> "很近"
            else -> "附近"
        }

    val displayTitle: String
        get() = localName.ifBlank {
            when (kind) {
                DeviceKind.PHONE -> "附近的 iPhone"
                DeviceKind.TABLET -> "附近的 iPad"
                DeviceKind.LAPTOP -> "附近的 Mac"
                DeviceKind.OTHER -> "附近的 Apple 设备"
            }
        }
}

/**
 * Apple-style Stage 1 BLE Continuity (0x004C) sniffer.
 * Detects nearby iPhone / iPad / Mac devices in <300ms via Bluetooth Low Energy
 * before Wi-Fi AWDL discovery finishes exchanging /Discover names.
 */
object AirDropBleScanner {
    private const val TAG = "AirDropBleScanner"
    private const val APPLE_COMPANY_ID = 0x004C
    private const val STALE_MS = 12_000L
    private const val PRUNE_INTERVAL_MS = 2_000L
    private const val MIN_RSSI_DBM = -75
    private const val MAX_REPORTED_DEVICES = 5
    private const val EMIT_THROTTLE_MS = 1_000L

    private val lock = Any()
    private var scanner: BluetoothLeScanner? = null
    private var activeCallback: ScanCallback? = null
    private var lastEmitMs = 0L
    private val discovered = linkedMapOf<String, BleAppleDevice>()
    private val _devices = MutableStateFlow<List<BleAppleDevice>>(emptyList())
    val devices: StateFlow<List<BleAppleDevice>> = _devices

    private val handler = Handler(Looper.getMainLooper())
    private val pruneRunnable = object : Runnable {
        override fun run() {
            val active = synchronized(lock) {
                pruneLocked(System.currentTimeMillis(), forceEmit = true)
                activeCallback != null
            }
            if (active) {
                handler.postDelayed(this, PRUNE_INTERVAL_MS)
            }
        }
    }

    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_SCAN,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    fun hasConnectPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    @SuppressLint("MissingPermission")
    fun start(context: Context): Boolean {
        val appCtx = context.applicationContext
        if (!hasPermission(appCtx)) {
            Log.d(TAG, "BLUETOOTH_SCAN not granted; skipping Apple BLE sniff")
            return false
        }
        val btManager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) return false

        synchronized(lock) {
            if (activeCallback != null) return true
            val sc = adapter.bluetoothLeScanner ?: return false
            val filter = ScanFilter.Builder()
                .setManufacturerData(APPLE_COMPANY_ID, byteArrayOf())
                .build()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                .setReportDelay(0L)
                .build()
            val canReadName = hasConnectPermission(appCtx)

            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    handleResult(result, canReadName)
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>) {
                    for (r in results) handleResult(r, canReadName)
                }

                override fun onScanFailed(errorCode: Int) {
                    Log.w(TAG, "BLE Continuity scan failed: code=$errorCode")
                    synchronized(lock) {
                        if (activeCallback === this) {
                            scanner = null
                            activeCallback = null
                        }
                    }
                }
            }

            return runCatching {
                sc.startScan(listOf(filter), settings, cb)
                scanner = sc
                activeCallback = cb
                lastEmitMs = 0L
                handler.removeCallbacks(pruneRunnable)
                handler.postDelayed(pruneRunnable, PRUNE_INTERVAL_MS)
                Log.i(TAG, "Apple Continuity BLE sniffer started")
                true
            }.getOrElse { e ->
                Log.w(TAG, "Failed to start Apple Continuity BLE sniffer", e)
                false
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        handler.removeCallbacks(pruneRunnable)
        val sc: BluetoothLeScanner?
        val cb: ScanCallback?
        synchronized(lock) {
            sc = scanner
            cb = activeCallback
            scanner = null
            activeCallback = null
            lastEmitMs = 0L
        }
        if (sc != null && cb != null) {
            runCatching {
                sc.stopScan(cb)
                Log.i(TAG, "Apple Continuity BLE sniffer stopped")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleResult(result: ScanResult, canReadName: Boolean) {
        val record = result.scanRecord ?: return
        val mfg = record.getManufacturerSpecificData(APPLE_COMPANY_ID) ?: return
        val parsed = parseContinuityTlvs(mfg) ?: return
        if (result.rssi < MIN_RSSI_DBM && !parsed.isAirDropActive) return
        val addr = result.device?.address ?: return
        val rawName = (record.deviceName ?: if (canReadName) runCatching { result.device?.name }.getOrNull() else null)
            ?.trim()
            .orEmpty()

        val inferredKind = when {
            rawName.isNotBlank() -> inferDeviceKind(rawName)
            parsed.isAirPlay -> DeviceKind.LAPTOP
            parsed.isAirDropActive && result.rssi >= -55 -> DeviceKind.PHONE
            else -> DeviceKind.OTHER
        }

        val now = System.currentTimeMillis()
        synchronized(lock) {
            val prev = discovered[addr]
            val bestName = rawName.ifBlank { prev?.localName.orEmpty() }
            val bestAirDrop = parsed.isAirDropActive || (prev?.isAirDropActive == true && now - prev.lastSeenMs < 4_000L)
            val bestHint = if (bestAirDrop) "隔空投送待命" else parsed.hint
            val bestKind = if (bestName.isNotBlank()) inferDeviceKind(bestName) else inferredKind
            discovered[addr] = BleAppleDevice(
                id = "ble-$addr",
                bleAddress = addr,
                localName = bestName,
                rssi = result.rssi,
                isAirDropActive = bestAirDrop,
                kind = bestKind,
                activityHint = bestHint,
                lastSeenMs = now,
            )
            pruneLocked(now, forceEmit = false)
        }
    }

    private fun pruneLocked(now: Long, forceEmit: Boolean = false) {
        val it = discovered.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.lastSeenMs > STALE_MS) it.remove()
        }
        if (!forceEmit && _devices.value.isNotEmpty() && now - lastEmitMs < EMIT_THROTTLE_MS) {
            return
        }
        lastEmitMs = now
        _devices.value = discovered.values
            .sortedWith(compareByDescending<BleAppleDevice> { it.isAirDropActive }.thenByDescending { it.rssi })
            .take(MAX_REPORTED_DEVICES)
    }

    private data class ContinuityInfo(
        val isAirDropActive: Boolean,
        val isAirPlay: Boolean,
        val hint: String,
    )

    private fun parseContinuityTlvs(data: ByteArray): ContinuityInfo? {
        var i = 0
        var hasRelevant = false
        var airDropActive = false
        var airPlay = false
        var hint = "附近 Apple 设备"

        while (i + 1 < data.size) {
            val type = data[i].toInt() and 0xFF
            val len = data[i + 1].toInt() and 0xFF
            val next = i + 2 + len
            if (next > data.size) break
            when (type) {
                0x05 -> { // AirDrop Continuity advertisement
                    hasRelevant = true
                    airDropActive = true
                    hint = "隔空投送待命"
                }
                0x10 -> { // Nearby Info
                    hasRelevant = true
                    if (!airDropActive) hint = "附近 Apple 设备"
                }
                0x0C -> { // Handoff
                    hasRelevant = true
                    if (!airDropActive) hint = "接力活跃"
                }
                0x09, 0x0A -> { // AirPlay Target / Source
                    hasRelevant = true
                    airPlay = true
                    if (!airDropActive) hint = "隔空播放设备"
                }
                0x0F -> { // Nearby Action
                    hasRelevant = true
                    if (!airDropActive) hint = "附近 Apple 设备"
                }
            }
            i = next
        }
        return if (hasRelevant) ContinuityInfo(airDropActive, airPlay, hint) else null
    }
}
