package com.th0rgal.razrairdrop

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Receives state / incoming-request / transfer-progress events from the root
 * airdropd daemon (sent with `am broadcast` as root) and the Accept / Decline
 * actions from our own notifications.
 *
 * The receiver is protected by a signature-level permission, so other apps can
 * not spoof "accept" or fake transfer events.
 */
class AirDropBroadcastReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "AirDropReceiver"
        const val ACTION_STATE_CHANGED = "com.th0rgal.razrairdrop.ACTION_STATE_CHANGED"
        const val ACTION_INCOMING_REQUEST = "com.th0rgal.razrairdrop.ACTION_INCOMING_REQUEST"
        const val ACTION_ACCEPT_REQUEST = "com.th0rgal.razrairdrop.ACTION_ACCEPT_REQUEST"
        const val ACTION_DECLINE_REQUEST = "com.th0rgal.razrairdrop.ACTION_DECLINE_REQUEST"
        const val ACTION_CANCEL_RECEIVE = "com.th0rgal.razrairdrop.ACTION_CANCEL_RECEIVE"
        const val ACTION_CANCEL_SEND = "com.th0rgal.razrairdrop.ACTION_CANCEL_SEND"
        const val ACTION_DEMO_ISLAND = "com.th0rgal.razrairdrop.ACTION_DEMO_ISLAND"
        /** Receive progress from airdropd (stage=transfer|done|failed|withdrawn|declined|cancelled|hide). */
        const val ACTION_TRANSFER_PROGRESS = "com.th0rgal.razrairdrop.ACTION_TRANSFER_PROGRESS"
        /** Send progress from airdropd (stage=preparing|asking|sending|done|declined|cancelled|failed). */
        const val ACTION_SEND_PROGRESS = "com.th0rgal.razrairdrop.ACTION_SEND_PROGRESS"

        @Volatile private var cancelledReceiveId: String? = null
        @Volatile private var receiveCancelGraceUntil: Long = 0L

        @Volatile private var rxSpeedToken: String = ""
        @Volatile private var rxLastBytes: Long = 0L
        @Volatile private var rxLastMs: Long = 0L
        @Volatile private var rxSpeedBps: Double = 0.0

        @Volatile private var txLastBytes: Long = 0L
        @Volatile private var txLastMs: Long = 0L
        @Volatile private var txSpeedBps: Double = 0.0

        private fun resetRxSpeed() {
            rxSpeedToken = ""
            rxLastBytes = 0L
            rxLastMs = 0L
            rxSpeedBps = 0.0
        }

        private fun resetTxSpeed() {
            txLastBytes = 0L
            txLastMs = 0L
            txSpeedBps = 0.0
        }

        private fun updateRxSpeed(token: String, bytes: Long): Double {
            val now = SystemClock.elapsedRealtime()
            if (token != rxSpeedToken || bytes < rxLastBytes) {
                rxSpeedToken = token
                rxLastBytes = bytes
                rxLastMs = now
                rxSpeedBps = 0.0
                return 0.0
            }
            val dt = now - rxLastMs
            if (dt >= 250L && bytes > rxLastBytes) {
                val inst = (bytes - rxLastBytes) * 1000.0 / dt
                rxSpeedBps = if (rxSpeedBps <= 0.0) inst else rxSpeedBps * 0.65 + inst * 0.35
                rxLastBytes = bytes
                rxLastMs = now
            }
            return rxSpeedBps
        }

        private fun updateTxSpeed(bytes: Long): Double {
            val now = SystemClock.elapsedRealtime()
            if (bytes < txLastBytes || txLastMs == 0L) {
                txLastBytes = bytes
                txLastMs = now
                txSpeedBps = 0.0
                return 0.0
            }
            val dt = now - txLastMs
            if (dt >= 250L && bytes > txLastBytes) {
                val inst = (bytes - txLastBytes) * 1000.0 / dt
                txSpeedBps = if (txSpeedBps <= 0.0) inst else txSpeedBps * 0.65 + inst * 0.35
                txLastBytes = bytes
                txLastMs = now
            }
            return txSpeedBps
        }

        private fun formatSize(bytes: Long): String = when {
            bytes >= 1_073_741_824L -> String.format(Locale.US, "%.1f GB", bytes / 1_073_741_824.0)
            bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
            bytes >= 1_024L -> String.format(Locale.US, "%d KB", bytes / 1_024L)
            else -> "$bytes B"
        }

        private fun formatSpeed(bps: Double): String = when {
            bps >= 1_048_576.0 -> String.format(Locale.US, "%.1f MB/s", bps / 1_048_576.0)
            bps >= 1_024.0 -> String.format(Locale.US, "%.0f KB/s", bps / 1_024.0)
            else -> ""
        }

        private fun formatTransferDetail(bytes: Long, total: Long, bps: Double): String {
            val amount = when {
                total > 0L && bytes <= total -> {
                    if (total >= 1_048_576L) {
                        String.format(Locale.US, "%.1f / %.1f MB", bytes / 1_048_576.0, total / 1_048_576.0)
                    } else {
                        "${formatSize(bytes)} / ${formatSize(total)}"
                    }
                }
                bytes > 0L -> formatSize(bytes)
                else -> ""
            }
            val spd = formatSpeed(bps)
            return when {
                amount.isNotBlank() && spd.isNotBlank() -> "$amount · $spd"
                amount.isNotBlank() -> amount
                spd.isNotBlank() -> spd
                else -> ""
            }
        }

        private val MEDIA_EXTS = setOf(
            "jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "dng", "raw",
            "avif", "tif", "tiff", "mp4", "mov", "m4v", "3gp", "mkv", "webm", "pvt", "photosasset",
        )
        private val BUNDLE_EXTS = setOf("pvt", "photosasset")

        private fun extOf(path: String): String =
            path.trimEnd('/').substringAfterLast('/').substringAfterLast('.', "").lowercase()

        private fun isMediaPath(path: String): Boolean = extOf(path) in MEDIA_EXTS

        private fun isBundlePath(path: String): Boolean = extOf(path) in BUNDLE_EXTS

        private fun toStoragePath(path: String): String = path
            .replaceFirst(Regex("^/sdcard/"), "/storage/emulated/0/")
            .replaceFirst(Regex("^/data/media/0/"), "/storage/emulated/0/")

        /** Immediately cancel any active incoming transfer and mark its History entry cancelled. */
        fun cancelReceiveNow(context: Context, entryId: String? = null) {
            val appCtx = context.applicationContext
            AirDropController.attach(appCtx)
            val targetId = entryId ?: HistoryStore.latestActiveIncoming(appCtx)?.id
            cancelledReceiveId = targetId
            receiveCancelGraceUntil = System.currentTimeMillis() + 3_000L
            if (targetId != null) {
                HistoryStore.markCancelled(appCtx, targetId)
            }
            AirDropIsland.hideReceive(appCtx)
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { AirDropController.cancelReceive(appCtx) }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val appCtx = context.applicationContext
        AirDropController.attach(appCtx)
        when (intent.action) {
            ACTION_STATE_CHANGED -> {
                val json = intent.getStringExtra("state")
                val state = json?.let { AirDropController.cacheStateJson(it) }
                if (state != null) {
                    onState(appCtx, state)
                } else {
                    val pending = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            onState(appCtx, AirDropController.getStatus())
                        } finally {
                            pending.finish()
                        }
                    }
                }
                AirDropController.requestTileSync(appCtx)
            }

            ACTION_INCOMING_REQUEST -> {
                val summary = intent.getStringExtra("summary")?.takeIf { it.isNotBlank() } ?: "Incoming AirDrop transfer"
                Log.i(TAG, "Incoming AirDrop request: $summary")
                AirDropIsland.showAsk(appCtx, AirDropIsland.parseSummary(summary))
                AirDropController.requestTileSync(appCtx)
            }

            ACTION_TRANSFER_PROGRESS -> onReceiveProgress(appCtx, intent)

            ACTION_SEND_PROGRESS -> onSendProgress(appCtx, intent)

            ACTION_DEMO_ISLAND -> {
                val p = intent.getIntExtra("progress", 48)
                val d = intent.getStringExtra("detail").orEmpty()
                val stage = intent.getStringExtra("stage")?.lowercase() ?: "hide"
                when (stage) {
                    "demo", "transfer", "transfer_expanded" ->
                        AirDropIsland.showReceiving(appCtx, "iPhone", "photo.jpg", p, d.ifBlank { "24.8 / 61.0 MB · 18.6 MB/s" })
                    "ask" ->
                        AirDropIsland.showAsk(appCtx, AirDropIsland.parseSummary("\"iPhone\" wants to send: photo.jpg"))
                    "send" ->
                        AirDropIsland.updateSending(appCtx, "iPhone", "video.mov", p, d.ifBlank { "24.8 / 61.0 MB · 18.6 MB/s" })
                    "done" ->
                        AirDropIsland.showReceived(appCtx, "iPhone", "photo.jpg", ok = true)
                    "hide_send" ->
                        AirDropIsland.hideSend(appCtx)
                    else -> {
                        AirDropIsland.hideReceive(appCtx)
                        AirDropIsland.hideSend(appCtx)
                    }
                }
            }

            ACTION_ACCEPT_REQUEST -> {
                Log.i(TAG, "User accepted incoming AirDrop")
                // Flip the live activity to "receiving" immediately; airdropd then drives progress -> done.
                AirDropIsland.showReceiving(appCtx, null, null, -1, "")
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val ok = AirDropController.acceptIncoming(appCtx)
                        if (!ok) AirDropIsland.showReceived(appCtx, null, null, ok = false, detail = "该隔空投送请求已失效")
                    } finally {
                        pending.finish()
                    }
                }
            }

            ACTION_DECLINE_REQUEST -> {
                Log.i(TAG, "User declined incoming AirDrop")
                AirDropIsland.hideReceive(appCtx)
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        AirDropController.declineIncoming(appCtx)
                    } finally {
                        pending.finish()
                    }
                }
            }

            ACTION_CANCEL_RECEIVE -> {
                Log.i(TAG, "User cancelled incoming AirDrop")
                val targetId = HistoryStore.latestActiveIncoming(appCtx)?.id
                cancelledReceiveId = targetId
                receiveCancelGraceUntil = System.currentTimeMillis() + 3_000L
                if (targetId != null) {
                    HistoryStore.markCancelled(appCtx, targetId)
                }
                AirDropIsland.hideReceive(appCtx)
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        AirDropController.cancelReceive(appCtx)
                    } finally {
                        pending.finish()
                    }
                }
            }

            ACTION_CANCEL_SEND -> {
                Log.i(TAG, "User cancelled outgoing AirDrop")
                AirDropTransferService.requestCancel(appCtx, runCtlAsync = false)
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        AirDropController.cancelSend()
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    // ── Receiving ──────────────────────────────────────────────────────────────

    private fun onReceiveProgress(ctx: Context, intent: Intent) {
        val stage = intent.getStringExtra("stage")?.lowercase() ?: "hide"
        val sender = AirDropIsland.cleanSender(intent.getStringExtra("sender"))
        val file = intent.getStringExtra("file").orEmpty()
        val progress = intent.getIntExtra("progress", -1)
        val detail = intent.getStringExtra("detail").orEmpty()
        val bytes = intent.getLongExtra("bytes", 0L)
        val total = intent.getLongExtra("total", 0L)
        val auto = intent.getStringExtra("mode") == "auto"
        val token = intent.getStringExtra("token").orEmpty().ifBlank { "rx-${System.currentTimeMillis() / 60_000}" }
        val id = "in-$token"
        Log.i(TAG, "Receive: stage=$stage sender=$sender file=$file pct=$progress bytes=$bytes/$total auto=$auto")

        fun create() = HistoryEntry(id = id, incoming = true, peer = sender.ifBlank { "附近的 Apple 设备" }, title = file.ifBlank { "文件" })

        val suppressedByCancel =
            (cancelledReceiveId != null && id == cancelledReceiveId) ||
                (cancelledReceiveId == null && System.currentTimeMillis() < receiveCancelGraceUntil)

        when (stage) {
            "transfer" -> {
                if (suppressedByCancel) return
                val bps = updateRxSpeed(id, bytes)
                val formatted = formatTransferDetail(bytes, total, bps)
                val cleanDetail = formatted.ifBlank {
                    if (total > 0 && bytes > total) formatSize(bytes) else detail
                }
                val safeProgress = when {
                    total > 0L && bytes > total -> -1
                    total > 0L && bytes in 0L..total -> ((bytes * 100L) / total).toInt().coerceIn(0, 100)
                    progress in 0..100 -> progress
                    else -> -1
                }
                HistoryStore.upsert(ctx, id, ::create) {
                    it.copy(status = HistoryEntry.Status.ACTIVE, progress = safeProgress, bytes = bytes, total = maxOf(total, bytes), detail = cleanDetail)
                }
                // Same live island + progress in Ask and Auto-accept mode (fg or bg).
                AirDropIsland.showReceiving(ctx, sender, file, safeProgress, cleanDetail)
            }
            "done" -> {
                resetRxSpeed()
                val paths = intent.getStringExtra("paths").orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
                val files = paths.map { p -> HistoryFile(File(p).name, p, runCatching { File(p).length() }.getOrDefault(0L)) }
                val scanTargets = paths.filter { !isBundlePath(it) }.map(::toStoragePath).toTypedArray()
                if (scanTargets.isNotEmpty()) {
                    runCatching { MediaScannerConnection.scanFile(ctx, scanTargets, null, null) }
                }
                val mediaPaths = paths.filter(::isMediaPath)
                val dest = when {
                    mediaPaths.isNotEmpty() && mediaPaths.size == paths.size -> AirDropIsland.SaveDestination.ALBUM
                    mediaPaths.isNotEmpty() -> AirDropIsland.SaveDestination.MIXED
                    else -> AirDropIsland.SaveDestination.FILES
                }
                val primaryMediaPath = mediaPaths.firstOrNull { !isBundlePath(it) }
                HistoryStore.upsert(ctx, id, ::create) {
                    it.copy(
                        status = HistoryEntry.Status.DONE, progress = 100,
                        files = files.ifEmpty { it.files },
                        title = files.firstOrNull()?.name ?: it.title,
                        bytes = maxOf(bytes, it.bytes), total = maxOf(bytes, it.total), detail = "",
                    )
                }
                AirDropIsland.showReceived(
                    ctx, sender, file, ok = true,
                    savedTo = dest,
                    primaryMediaPath = primaryMediaPath,
                )
                if (MotionPhotoConverter.mightContainLivePhoto(ctx, paths, id)) {
                    val pending = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            val res = MotionPhotoConverter.convertReceived(ctx, paths, id)
                            if (res != null && res.convertedFiles.isNotEmpty()) {
                                val convertedScan = res.finalPaths.filter { !isBundlePath(it) }.map(::toStoragePath).toTypedArray()
                                if (convertedScan.isNotEmpty()) {
                                    runCatching { MediaScannerConnection.scanFile(ctx, convertedScan, null, null) }
                                }
                                HistoryStore.upsert(ctx, id, ::create) {
                                    it.copy(
                                        status = HistoryEntry.Status.DONE,
                                        progress = 100,
                                        files = res.convertedFiles,
                                        title = res.convertedFiles.firstOrNull()?.name ?: it.title,
                                        detail = "动态照片",
                                    )
                                }
                                res.consumedPartnerId?.let { partnerId ->
                                    HistoryStore.remove(ctx, partnerId)
                                }
                                val convertedMedia = res.finalPaths.filter(::isMediaPath)
                                val convertedDest = when {
                                    convertedMedia.isNotEmpty() && convertedMedia.size == res.finalPaths.size -> AirDropIsland.SaveDestination.ALBUM
                                    convertedMedia.isNotEmpty() -> AirDropIsland.SaveDestination.MIXED
                                    else -> AirDropIsland.SaveDestination.FILES
                                }
                                AirDropIsland.showReceived(
                                    ctx, sender, res.convertedFiles.firstOrNull()?.name ?: file, ok = true,
                                    savedTo = convertedDest,
                                    primaryMediaPath = res.finalPaths.firstOrNull { isMediaPath(it) && !isBundlePath(it) },
                                )
                            }
                        } finally {
                            pending.finish()
                        }
                    }
                }
            }
            "failed" -> {
                resetRxSpeed()
                if (suppressedByCancel) {
                    AirDropIsland.hideReceive(ctx)
                    return
                }
                HistoryStore.upsert(ctx, id, ::create) { it.copy(status = HistoryEntry.Status.FAILED, detail = detail) }
                AirDropIsland.showReceived(ctx, sender, file, ok = false, detail = detail)
            }
            "withdrawn", "declined", "cancelled" -> {
                resetRxSpeed()
                HistoryStore.get(ctx, id)?.let {
                    HistoryStore.upsert(ctx, id, ::create) { e ->
                        e.copy(status = HistoryEntry.Status.CANCELLED, detail = if (stage == "cancelled") "" else stage)
                    }
                }
                AirDropIsland.hideReceive(ctx)
            }
            else -> {
                resetRxSpeed()
                AirDropIsland.hideReceive(ctx)
            }
        }
    }

    // ── Sending ────────────────────────────────────────────────────────────────

    private fun onSendProgress(ctx: Context, intent: Intent) {
        val stage = intent.getStringExtra("stage")?.lowercase() ?: return
        val peer = AirDropIsland.cleanPeer(intent.getStringExtra("peer"))
        val file = intent.getStringExtra("file").orEmpty()
        val progress = intent.getIntExtra("progress", -1)
        val detail = intent.getStringExtra("detail").orEmpty()
        val bytes = intent.getLongExtra("bytes", 0L)
        val total = intent.getLongExtra("total", 0L)
        Log.i(TAG, "Send: stage=$stage peer=$peer pct=$progress $bytes/$total")
        if (stage == "cancelled" || AirDropTransferService.cancelRequested) {
            resetTxSpeed()
            HistoryStore.latestActiveOutgoing(ctx)?.let { HistoryStore.markCancelled(ctx, it.id) }
            AirDropIsland.hideSend(ctx)
            return
        }
        val txDetail = if (stage == "sending") {
            val bps = updateTxSpeed(bytes)
            formatTransferDetail(bytes, total, bps).ifBlank { detail }
        } else {
            if (stage == "preparing" || stage == "done" || stage == "failed") resetTxSpeed()
            detail
        }
        val safeTxProgress = when {
            stage == "done" -> 100
            total > 0L && bytes in 0L..total -> ((bytes * 100L) / total).toInt().coerceIn(0, 100)
            progress in 0..100 -> progress
            else -> -1
        }
        val entry = HistoryStore.latestActiveOutgoing(ctx)
        if (entry != null) {
            HistoryStore.upsert(ctx, entry.id, { entry }) {
                it.copy(
                    peer = peer.ifBlank { it.peer },
                    progress = safeTxProgress,
                    bytes = bytes, total = total,
                    detail = when (stage) {
                        "preparing" -> "正在查找设备…"
                        "asking" -> "等待对方接受…"
                        else -> txDetail
                    },
                )
            }
        }
        // While the send service runs, keep its foreground notification (and island) live.
        if (AirDropTransferService.isRunning) {
            when (stage) {
                "preparing" -> AirDropIsland.updateSending(ctx, peer, file, -1, "正在查找设备…")
                "asking" -> AirDropIsland.updateSending(ctx, peer, file, -1, "等待对方接受…")
                "sending" -> AirDropIsland.updateSending(ctx, peer, file, safeTxProgress, txDetail)
                else -> Unit // final state is posted by the service when owly returns
            }
        }
    }

    private fun onState(context: Context, state: AirDropState) {
        AirDropBleWake.setDiscoverableActive(context, state.discoverable)
        when (AirDropIsland.receiveStage) {
            // Request withdrawn / timed out / answered elsewhere -> drop the prompt.
            AirDropIsland.Stage.ASK -> if (state.pendingRequest.isBlank() && AirDropIsland.receiveIdleMs() > 3_000) {
                AirDropIsland.hideReceive(context)
            }
            // AirDrop switched off while a transfer card was still shown.
            AirDropIsland.Stage.TRANSFER -> if (!state.receiveRunning || !state.discoverable) {
                AirDropIsland.hideReceive(context)
            }
            else -> Unit
        }
        if (!state.receiveRunning || !state.discoverable) {
            HistoryStore.failStaleIncoming(context)
            AirDropIsland.hideReady(context)
        } else {
            AirDropIsland.showReady(context, state.mode.wire, state.channel)
        }
    }
}
