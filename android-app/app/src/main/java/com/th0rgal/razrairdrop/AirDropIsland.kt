package com.th0rgal.razrairdrop

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * AirDrop live activity, rendered as a Xiaomi HyperOS "Super Island" / focus
 * notification ONLY when the system explicitly allows it ([canShowFocus]), and
 * as calm, non-bouncing Android notifications everywhere else.
 */
object AirDropIsland {
    private const val TAG = "AirDropIsland"

    const val CHANNEL_ASK = "airdrop_incoming"         // heads-up + sound (only for incoming Ask requests)
    const val CHANNEL_ISLAND = "airdrop_island_v4"     // silent high-importance Apple-style Dynamic Island (fg/bg/cold-start)
    const val CHANNEL_PROGRESS = "airdrop_progress_v2" // silent low-importance progress when Focus is blocked
    const val CHANNEL_QUIET = "airdrop_quiet"          // silent completion / auto-accept summary
    const val CHANNEL_BG_MIN = "airdrop_bg_min"        // minimal FGS notification while Dynamic Island overlay is active
    const val NOTIF_RECEIVE = 8771
    const val NOTIF_SEND = 8772
    const val NOTIF_QUIET = 8773
    const val NOTIF_READY = 8774
    const val EXTRA_OPEN_HISTORY = "open_history"
    const val EXTRA_OPEN_MEDIA_PATH = "open_media_path"

    private const val UI_PREFS = "airdrop_ui"
    private const val KEY_ISLAND_ENABLED = "island_enabled"
    private const val KEY_ISLAND_THEME = "island_theme"

    private const val PIC_APP = "miui.focus.pic_app"
    private const val ACT_ACCEPT = "miui.focus.action_accept"
    private const val ACT_DECLINE = "miui.focus.action_decline"
    private const val ACT_CANCEL_RECEIVE = "miui.focus.action_cancel_receive"
    private const val ACT_CANCEL_SEND = "miui.focus.action_cancel_send"

    private const val COLOR_BLUE = "#007AFF"
    private const val COLOR_GREEN = "#34C759"
    private const val COLOR_RED = "#FF3B30"
    private const val COLOR_TRACK = "#3A3A3C"
    private const val COLOR_BTN_DARK = "#242426"
    private const val COLOR_CANCEL_BG = "#00000000"
    private const val THROTTLE_MS = 1000L

    enum class Stage { NONE, ASK, TRANSFER, DONE }
    enum class SaveDestination { ALBUM, MIXED, FILES }
    enum class IslandTheme { DARK, LIGHT }

    data class ActiveBanner(
        val stage: Stage,
        val incoming: Boolean,
        val title: String,
        val detail: String,
        val progress: Int = -1,
        val ok: Boolean = true,
    )

    private val _activeBanner = MutableStateFlow<ActiveBanner?>(null)
    /** Live in-app Dynamic Island banner shown inside MainActivity during foreground transfers. */
    val activeBanner: StateFlow<ActiveBanner?> = _activeBanner
    private val mainHandler = Handler(Looper.getMainLooper())
    private var bannerClearRunnable: Runnable? = null

    private fun setBanner(banner: ActiveBanner?, autoClearMs: Long = 0L) {
        bannerClearRunnable?.let { mainHandler.removeCallbacks(it) }
        bannerClearRunnable = null
        _activeBanner.value = banner
        if (banner != null && autoClearMs > 0L) {
            val r = Runnable {
                if (_activeBanner.value === banner) _activeBanner.value = null
            }
            bannerClearRunnable = r
            mainHandler.postDelayed(r, autoClearMs)
        }
    }

    @Volatile var receiveStage: Stage = Stage.NONE
        private set
    @Volatile private var sendActive: Boolean = false
    @Volatile private var readyActive: Boolean = false
    @Volatile private var lastReadySig: String = ""
    @Volatile private var lastSender: String = ""
    @Volatile private var lastFile: String = ""
    @Volatile private var lastReceiveUpdate: Long = 0L

    @Volatile private var lastRxPostAt: Long = 0L
    @Volatile private var lastRxSig: String = ""
    @Volatile private var lastTxPostAt: Long = 0L
    @Volatile private var lastTxSig: String = ""

    @Volatile private var cachedIcon: Icon? = null
    @Volatile private var cachedCancelRingKey: String = ""
    @Volatile private var cachedCancelRingIcon: Icon? = null
    private val cachedCircleIcons = HashMap<String, Icon>()

    fun isIslandEnabled(context: Context): Boolean =
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ISLAND_ENABLED, true)

    fun setIslandEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ISLAND_ENABLED, enabled).apply()
    }

    fun getIslandTheme(context: Context): IslandTheme =
        if (context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ISLAND_THEME, "dark") == "light"
        ) IslandTheme.LIGHT else IslandTheme.DARK

    fun setIslandTheme(context: Context, theme: IslandTheme) {
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ISLAND_THEME, if (theme == IslandTheme.LIGHT) "light" else "dark").apply()
    }

    data class Incoming(val sender: String, val device: String, val files: String)

    // ── Parsing ─────────────────────────────────────────────────────────────

    /**
     * owly prints offers as:  `"Alex" ("iPhone") wants to send:` followed by file lines;
     * airdropd joins them into one summary: `<header> <file1>, <file2> (+N more)`.
     */
    fun parseSummary(summary: String): Incoming {
        val s = summary.trim()
        val m = Regex("""^(.*?)\s+wants?\s+to\s+(?:send|share):?\s*(.*)$""", RegexOption.IGNORE_CASE).find(s)
        if (m != null) {
            val header = m.groupValues[1].trim()
            val files = m.groupValues[2].trim()
            val hm = Regex("""^"?(.*?)"?\s*\(\s*"?(.*?)"?\s*\)$""").find(header)
            return if (hm != null) {
                Incoming(clean(hm.groupValues[1]), clean(hm.groupValues[2]), files)
            } else {
                Incoming(clean(header), "", files)
            }
        }
        return Incoming("附近的 Apple 设备", "", s.ifBlank { "文件" })
    }

    private fun clean(v: String) = v.trim().trim('"').trim()

    private fun senderLabel(sender: String, device: String = "") =
        when {
            sender.isBlank() || sender.equals("unknown", true) -> device.ifBlank { "附近的 Apple 设备" }
            device.isBlank() -> sender
            else -> "$sender ($device)"
        }

    fun friendlyFailure(raw: String): String {
        val s = raw.trim()
        if (s.isBlank()) return "传输未完成，请重试"
        val lower = s.lowercase()
        return when {
            lower.contains("waiting for the receiver") || lower.contains("not open") ->
                "对方未打开隔空投送或已锁屏"
            lower.contains("discover failed") || lower.contains("no peer") || lower.contains("not found") ->
                "未发现目标设备，请确认对方已开启「所有人」"
            lower.contains("timed out") || lower.contains("timeout") ->
                "连接超时，请靠近设备后重试"
            lower.contains("declined") || lower.contains("rejected") ->
                "对方已拒绝接收"
            lower.contains("cancelled") || lower.contains("canceled") ->
                "传输已取消"
            lower.contains("no longer available") || lower.contains("expired") ->
                "该隔空投送请求已失效"
            lower.contains("driver") || lower.contains("awdl") ->
                "AWDL 无线状态异常，请重新开启隔空投送"
            else -> s.take(80)
        }
    }

    // ── Capability detection ────────────────────────────────────────────────

    fun isXiaomi(): Boolean =
        Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.equals("Xiaomi", true) ||
            Build.BRAND.equals("Redmi", true) || Build.BRAND.equals("POCO", true)

    /** HyperOS focus protocol version advertised by SystemUI (0 = not available). */
    fun focusProtocol(context: Context): Int =
        runCatching { Settings.System.getInt(context.contentResolver, "notification_focus_protocol", 0) }.getOrDefault(0)

    fun canShowFocus(context: Context): Boolean = runCatching {
        val b = context.contentResolver.call(
            Uri.parse("content://miui.statusbar.notification.public"),
            "canShowFocus", null,
            Bundle().apply { putString("package", context.packageName) },
        )
        b?.getBoolean("canShowFocus", false) ?: false
    }.getOrDefault(false)

    /** Android 16+ (SDK 36+) official Live Updates / promoted ongoing capability check. */
    fun canPostPromoted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return runCatching {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return false
            val m = nm.javaClass.getMethod("canPostPromotedNotifications")
            m.invoke(nm) as? Boolean ?: false
        }.getOrDefault(false)
    }

    fun canDrawOverlay(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** True when either Xiaomi Focus Notification or Android 16+ Live Updates is permitted. */
    fun isNativeIslandReady(context: Context): Boolean =
        canShowFocus(context) || canPostPromoted(context)

    /** Open the system's native Live Updates / Notification settings page for this app. */
    fun openNativeIslandSettings(context: Context) {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= 36) {
                add(
                    Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            add(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        for (intent in candidates) {
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
    }

    @SuppressLint("PrivateApi")
    fun islandFeature(): Boolean = runCatching {
        val m = Class.forName("android.os.SystemProperties")
            .getDeclaredMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
        m.invoke(null, "persist.sys.feature.island", false) as Boolean
    }.getOrDefault(false)

    /** Human-readable status for diagnostics. */
    fun focusStatus(context: Context): Pair<Boolean, String> {
        if (!isXiaomi()) {
            val promoted = canPostPromoted(context)
            return promoted to if (promoted) "已启用 Android 原生实时更新" else "未开启系统实时更新"
        }
        val proto = focusProtocol(context)
        val allowed = canShowFocus(context)
        val promoted = canPostPromoted(context)
        val island = islandFeature()
        return when {
            allowed && promoted -> true to "超级岛与实时更新均已就绪（焦点协议 v$proto）"
            allowed -> true to "小米焦点通知已启用（协议 v$proto）"
            promoted -> true to "Android 实时更新已启用（焦点通知未放行）"
            proto > 0 || island -> false to "系统尚未放行超级岛/实时更新（canShowFocus=false, canPostPromoted=false）"
            else -> false to "当前系统不支持原生超级岛"
        }
    }

    // ── Channels / helpers ──────────────────────────────────────────────────

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        // Purge legacy high-importance bouncing channels and persistent discoverable spam.
        runCatching { nm.deleteNotificationChannel("airdrop_live") }
        runCatching { nm.deleteNotificationChannel("airdrop_transfer") }
        runCatching { nm.deleteNotificationChannel("airdrop_discoverable") }
        runCatching { nm.deleteNotificationChannel("airdrop_discoverable_v2") }
        runCatching { nm.deleteNotificationChannel("airdrop_island_v2") }
        runCatching { nm.deleteNotificationChannel("airdrop_island_v3") }

        if (nm.getNotificationChannel(CHANNEL_ASK) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ASK, "隔空投送接收请求", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "收到附近设备的隔空投送请求时提示接受或拒绝"
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_ISLAND) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ISLAND, "隔空投送实况状态", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "超级岛实时传输进度与结果（前台/后台均即时弹出，静音无震动）"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_PROGRESS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, "隔空投送传输进度", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "在通知栏静默显示传输进度，不反复弹窗打扰"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_QUIET) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_QUIET, "隔空投送完成提醒", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "静默显示已接收或已发送的文件结果"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_BG_MIN) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_BG_MIN, "隔空投送后台传输", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "灵动岛悬浮提示生效时的极简前台占位通知"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildMinimalFgsNotification(context: Context): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_BG_MIN)
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle("隔空投送")
            .setContentText("正在后台传输")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openAppIntent(context, history = true))
            .build()
    }

    private fun liveChannel(context: Context): String =
        if (isIslandEnabled(context) && isNativeIslandReady(context)) CHANNEL_ISLAND else CHANNEL_PROGRESS

    private fun resultChannel(context: Context): String =
        if (isIslandEnabled(context) && canShowFocus(context)) CHANNEL_ISLAND else CHANNEL_QUIET

    /**
     * Opt into Android 16+ (SDK 36+) Live Updates so HyperOS 4 maps the ongoing
     * notification directly onto the native Super Island status-bar pill.
     */
    private fun applyPromotedLiveUpdate(
        builder: Notification.Builder,
        shortText: String? = null,
        progress: Int? = null,
    ) {
        builder.addExtras(Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
        if (Build.VERSION.SDK_INT < 36) return
        runCatching {
            val m = builder.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
            m.invoke(builder, true)
        }
        if (!shortText.isNullOrBlank()) {
            runCatching {
                val m = builder.javaClass.getMethod("setShortCriticalText", String::class.java)
                m.invoke(builder, shortText.take(7))
            }
        }
        if (progress != null && progress in 0..100) {
            val styled = runCatching {
                val styleCls = Class.forName("android.app.Notification\$ProgressStyle")
                val segCls = Class.forName("android.app.Notification\$ProgressStyle\$Segment")
                val style = styleCls.getDeclaredConstructor().newInstance()
                val seg = segCls.getDeclaredConstructor(Int::class.javaPrimitiveType).newInstance(100)
                segCls.getMethod("setColor", Int::class.javaPrimitiveType)
                    .invoke(seg, Color.parseColor(COLOR_BLUE))
                styleCls.getMethod("setProgressSegments", java.util.List::class.java)
                    .invoke(style, listOf(seg))
                styleCls.getMethod("setProgress", Int::class.javaPrimitiveType)
                    .invoke(style, progress)
                builder.setStyle(style as Notification.Style)
                true
            }.getOrDefault(false)
            if (!styled) {
                builder.setProgress(100, progress, false)
            }
        }
    }

    /** Trigger a short 8-second native Super Island preview with miui.focus.rv. */
    fun showNativePreview(context: Context) {
        val canFocus = canShowFocus(context)
        val canPromoted = canPostPromoted(context)
        val proto = focusProtocol(context)
        val prop = islandFeature()
        Log.i(TAG, "showNativePreview: canShowFocus=$canFocus canPostPromoted=$canPromoted focusProto=v$proto islandProp=$prop")
        ensureChannels(context)
        val previewTitle = "正在从 iPhone 接收"
        val previewDetail = "24.8 / 61.0 MB · 18.6 MB/s"
        val cancelIntent = broadcastIntent(context, AirDropBroadcastReceiver.ACTION_CANCEL_RECEIVE, 3)
        val cancelAction = CancelRingAction(ACT_CANCEL_RECEIVE, cancelIntent, 48, COLOR_BLUE)
        val rv = buildTransferRemoteViews(context, previewTitle, previewDetail, 48, cancelIntent)
        val lightRv = buildTransferRemoteViews(context, previewTitle, previewDetail, 48, cancelIntent, IslandTheme.LIGHT)
        val darkRv = buildTransferRemoteViews(context, previewTitle, previewDetail, 48, cancelIntent, IslandTheme.DARK)
        setBanner(ActiveBanner(Stage.TRANSFER, true, previewTitle, previewDetail, 48, true), autoClearMs = 8_000L)
        val b = Notification.Builder(context, liveChannel(context))
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle(previewTitle)
            .setContentText(previewDetail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setTimeoutAfter(8_000)
            .setContentIntent(openAppIntent(context, history = true))
            .addAction(Notification.Action.Builder(cancelRingIcon(48, COLOR_BLUE), "×", cancelIntent).build())
        if (canPromoted) {
            applyPromotedLiveUpdate(b, shortText = "48%", progress = 48)
        }
        val json = if (canFocus) focusJson(
            context, business = "airdrop_receive", ticker = previewTitle,
            title = previewTitle, content = previewDetail,
            ring = 48, accent = COLOR_BLUE, cancelAction = cancelAction,
            firstFloat = true, enableFloat = true,
        ) else ""
        post(context, NOTIF_RECEIVE, finishNative(b, context, canFocus, json, emptyList(), cancelAction, rv, lightRv, darkRv))
    }

    private fun buildTransferRemoteViews(
        context: Context,
        title: String,
        detail: String,
        pct: Int,
        cancelIntent: PendingIntent,
        themeOverride: IslandTheme? = null,
    ): RemoteViews {
        val isLight = (themeOverride ?: getIslandTheme(context)) == IslandTheme.LIGHT
        val layout = if (isLight) {
            R.layout.notif_airdrop_transfer_light
        } else {
            R.layout.notif_airdrop_transfer
        }
        return RemoteViews(context.packageName, layout).apply {
            setContentDescription(R.id.island_root, if (isLight) "airdrop_island_light" else "airdrop_island_dark")
            setTextViewText(R.id.island_title, title)
            setTextViewText(R.id.island_pct, "${pct.coerceIn(0, 100)}%")
            setTextViewText(R.id.island_detail, detail)
            setProgressBar(R.id.island_progress, 100, pct.coerceIn(0, 100), false)
            setOnClickPendingIntent(R.id.island_btn_cancel, cancelIntent)
        }
    }

    private fun buildAskRemoteViews(
        context: Context,
        title: String,
        detail: String,
        declineIntent: PendingIntent,
        acceptIntent: PendingIntent,
        themeOverride: IslandTheme? = null,
    ): RemoteViews {
        val isLight = (themeOverride ?: getIslandTheme(context)) == IslandTheme.LIGHT
        val titleColor = if (isLight) Color.BLACK else Color.WHITE
        val detailColor = if (isLight) Color.parseColor("#FF111111") else Color.parseColor("#FFD1D1D6")
        return RemoteViews(context.packageName, R.layout.notif_airdrop_ask).apply {
            setContentDescription(R.id.island_root, if (isLight) "airdrop_island_light" else "airdrop_island_dark")
            setTextViewText(R.id.island_title, title)
            setTextViewText(R.id.island_detail, detail)
            setTextColor(R.id.island_title, titleColor)
            setTextColor(R.id.island_detail, detailColor)
            setOnClickPendingIntent(R.id.island_btn_decline, declineIntent)
            setOnClickPendingIntent(R.id.island_btn_accept, acceptIntent)
        }
    }

    private fun buildDoneRemoteViews(
        context: Context,
        title: String,
        detail: String,
        ok: Boolean,
        themeOverride: IslandTheme? = null,
    ): RemoteViews {
        val isLight = (themeOverride ?: getIslandTheme(context)) == IslandTheme.LIGHT
        val titleColor = if (isLight) Color.BLACK else Color.WHITE
        val detailColor = if (isLight) Color.parseColor("#FF111111") else Color.parseColor("#FFD1D1D6")
        return RemoteViews(context.packageName, R.layout.notif_airdrop_done).apply {
            setContentDescription(R.id.island_root, if (isLight) "airdrop_island_light" else "airdrop_island_dark")
            setTextViewText(R.id.island_title, title)
            setTextViewText(R.id.island_detail, detail)
            setTextColor(R.id.island_title, titleColor)
            setTextColor(R.id.island_detail, detailColor)
            setInt(
                R.id.island_status_badge,
                "setBackgroundResource",
                if (ok) R.drawable.bg_island_btn_accept else R.drawable.bg_island_btn_decline,
            )
            setImageViewResource(
                R.id.island_status_badge,
                if (ok) R.drawable.ic_apple_check else R.drawable.ic_apple_x,
            )
        }
    }

    private fun canPost(context: Context) =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun appIcon(context: Context): Icon {
        cachedIcon?.let { return it }
        val icon = runCatching {
            val d = ContextCompat.getDrawable(context, R.drawable.ic_airdrop_circle)!!
            val size = 128
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, size, size)
            d.draw(c)
            Icon.createWithBitmap(bmp)
        }.getOrElse { Icon.createWithResource(context, R.drawable.ic_airdrop_circle) }
        cachedIcon = icon
        return icon
    }

    /**
     * Mi Share-style circular progress ring (12 o'clock clockwise, dark gray track,
     * blue progress arc with rounded caps) wrapping a sleek white X cancel icon.
     */
    private fun cancelRingIcon(progress: Int?, accentHex: String): Icon {
        val pVal = progress?.coerceIn(0, 100)
        val cacheKey = "${pVal ?: -1}:$accentHex"
        if (cacheKey == cachedCancelRingKey) {
            cachedCancelRingIcon?.let { return it }
        }
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(COLOR_BTN_DARK)
            style = Paint.Style.FILL
        }
        c.drawCircle(cx, cy, 58f, fillPaint)

        val strokeW = 9f
        val inset = 9f
        val oval = RectF(inset, inset, size - inset, size - inset)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(COLOR_TRACK)
            style = Paint.Style.STROKE
            strokeWidth = strokeW
        }
        c.drawOval(oval, trackPaint)

        if (pVal != null && pVal > 0) {
            val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = runCatching { Color.parseColor(accentHex) }.getOrDefault(Color.parseColor(COLOR_BLUE))
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = Paint.Cap.ROUND
            }
            c.drawArc(oval, -90f, pVal * 3.6f, false, arcPaint)
        }

        val xPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 9f
            strokeCap = Paint.Cap.ROUND
        }
        val half = 17.5f
        c.drawLine(cx - half, cy - half, cx + half, cy + half, xPaint)
        c.drawLine(cx + half, cy - half, cx - half, cy + half, xPaint)

        val icon = Icon.createWithBitmap(bmp)
        cachedCancelRingKey = cacheKey
        cachedCancelRingIcon = icon
        return icon
    }

    /** Apple-style crisp circular cross (×) button icon. */
    private fun appleCrossIcon(bgHex: String = COLOR_RED): Icon {
        val key = "x:$bgHex"
        synchronized(cachedCircleIcons) {
            cachedCircleIcons[key]?.let { return it }
        }
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = size / 2f
        val cy = size / 2f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(bgHex) }.getOrDefault(Color.parseColor(COLOR_RED))
            style = Paint.Style.FILL
        }
        c.drawCircle(cx, cy, 56f, bgPaint)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 10.5f
            strokeCap = Paint.Cap.ROUND
        }
        val half = 20f
        c.drawLine(cx - half, cy - half, cx + half, cy + half, p)
        c.drawLine(cx + half, cy - half, cx - half, cy + half, p)
        val icon = Icon.createWithBitmap(bmp)
        synchronized(cachedCircleIcons) { cachedCircleIcons[key] = icon }
        return icon
    }

    /** Apple-style crisp circular checkmark (✓) button icon. */
    private fun appleCheckIcon(bgHex: String = COLOR_GREEN): Icon {
        val key = "v:$bgHex"
        synchronized(cachedCircleIcons) {
            cachedCircleIcons[key]?.let { return it }
        }
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = runCatching { Color.parseColor(bgHex) }.getOrDefault(Color.parseColor(COLOR_GREEN))
            style = Paint.Style.FILL
        }
        c.drawCircle(size / 2f, size / 2f, 56f, bgPaint)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 10.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val path = android.graphics.Path().apply {
            moveTo(41f, 65f)
            lineTo(57f, 81f)
            lineTo(88f, 48f)
        }
        c.drawPath(path, p)
        val icon = Icon.createWithBitmap(bmp)
        synchronized(cachedCircleIcons) { cachedCircleIcons[key] = icon }
        return icon
    }

    private fun openAppIntent(context: Context, history: Boolean = false): PendingIntent =
        PendingIntent.getActivity(
            context, if (history) 11 else 10,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_HISTORY, history),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun openMediaIntent(context: Context, mediaPath: String): PendingIntent =
        PendingIntent.getActivity(
            context, 12,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_MEDIA_PATH, mediaPath)
                .putExtra(EXTRA_OPEN_HISTORY, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** Peer names come in several shapes: `"Name" ("iPhone")`, `c2cb9202de25 "Name"`, plain. */
    fun cleanPeer(raw: String?): String {
        var v = raw?.trim().orEmpty()
        Regex("""^[0-9a-fA-F]{12}\s+"(.*)"$""").find(v)?.let { v = it.groupValues[1] }
        return cleanSender(v)
    }

    private fun broadcastIntent(context: Context, action: String, req: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, req,
            Intent(context, AirDropBroadcastReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private data class FocusButton(val key: String, val title: String, val bg: String, val intent: PendingIntent, val icon: Icon? = null)
    private data class CancelRingAction(val key: String, val intent: PendingIntent, val progress: Int?, val accent: String = COLOR_BLUE)

    /**
     * Build the miui.focus.param JSON (param_v2).
     * Only attached when [canShowFocus] is true so HyperOS never falls back to glitchy partial banners.
     */
    private fun focusJson(
        context: Context,
        business: String,
        ticker: String,
        title: String,
        content: String,
        ring: Int? = null,
        islandLabel: String? = null,
        accent: String,
        buttons: List<FocusButton> = emptyList(),
        cancelAction: CancelRingAction? = null,
        firstFloat: Boolean = false,
        enableFloat: Boolean = false,
    ): String {
        val proto = focusProtocol(context).let { if (it in 1..3) it else 3 }
        val pic = JSONObject().put("type", 1).put("pic", PIC_APP)
        fun ringJson(p: Int) = JSONObject()
            .put("progress", p.coerceIn(0, 100)).put("colorReach", accent)
            .put("colorUnReach", COLOR_TRACK).put("isCCW", false)

        val isLight = getIslandTheme(context) == IslandTheme.LIGHT
        val bgHex = if (isLight) "#FFFFFFFF" else "#FF000000"
        val titleHex = if (isLight) "#FF000000" else "#FFFFFFFF"
        val contentHex = if (isLight) "#FF111111" else "#FFD1D1D6"

        val baseInfo = JSONObject()
            .put("type", 1)
            .put("title", title)
            .put("content", content)
            .put("colorTitle", titleHex)
            .put("colorContent", contentHex)
            .put("colorTitleDark", titleHex)
            .put("colorContentDark", contentHex)

        val bgInfo = JSONObject()
            .put("type", 1)
            .put("colorBg", bgHex)
            .put("colorBgDark", bgHex)

        val small = if (ring != null) {
            JSONObject().put("combinePicInfo", JSONObject().put("picInfo", pic).put("progressInfo", ringJson(ring)))
        } else {
            JSONObject().put("picInfo", pic)
        }
        val big = JSONObject().put("imageTextInfoLeft", JSONObject().put("type", 1).put("picInfo", pic))
        when {
            ring != null -> big.put(
                "textInfo",
                JSONObject().put("title", "${ring.coerceIn(0, 100)}%").put("showHighlightColor", true).put("narrowFont", true),
            )
            !islandLabel.isNullOrBlank() -> big.put(
                "textInfo",
                JSONObject().put("title", islandLabel.take(12)).put("showHighlightColor", false).put("narrowFont", true),
            )
        }

        val island = JSONObject()
            .put("islandProperty", 1)
            .put("islandPriority", 2)
            .put("islandOrder", false)
            .put("dismissIsland", false)
            .put("maxSize", false)
            .put("needCloseAnimation", true)
            .put("highlightColor", accent)
            .put("smallIslandArea", small)
            .put("bigIslandArea", big)

        val v2 = JSONObject()
            .put("protocol", proto)
            .put("business", business)
            .put("updatable", true)
            .put("ticker", ticker)
            .put("enableFloat", enableFloat)
            .put("isShowNotification", true)
            .put("islandFirstFloat", firstFloat)
            .put("baseInfo", baseInfo)
            .put("bgInfo", bgInfo)
            .put("param_island", island)

        if (ring != null) {
            v2.put(
                "progressInfo",
                JSONObject()
                    .put("progress", ring.coerceIn(0, 100))
                    .put("colorProgress", "#FF007AFF")
                    .put("colorProgressEnd", "#FF007AFF")
                    .put("colorProgressBg", "#FF3A3A3C")
                    .put("isCCW", false),
            )
        }
        if (cancelAction != null) {
            val actObj = JSONObject()
                .put("type", 0)
                .put("action", cancelAction.key)
                .put("actionIntentType", 2)
                .put("actionBgColor", COLOR_CANCEL_BG)
                .put("actionBgColorDark", COLOR_CANCEL_BG)
            v2.put("actions", JSONArray().put(actObj))
        } else if (buttons.isNotEmpty() && buttons.all { it.icon != null }) {
            val arr = JSONArray()
            buttons.forEach { b ->
                arr.put(
                    JSONObject()
                        .put("type", 0)
                        .put("action", b.key)
                        .put("actionIntentType", 2)
                        .put("actionBgColor", COLOR_CANCEL_BG)
                        .put("actionBgColorDark", COLOR_CANCEL_BG),
                )
            }
            v2.put("actions", arr)
        }
        if (buttons.isNotEmpty() && !buttons.all { it.icon != null }) {
            val arr = JSONArray()
            buttons.forEach { b ->
                arr.put(
                    JSONObject()
                        .put("type", 1)
                        .put("actionTitle", b.title)
                        .put("actionBgColor", b.bg)
                        .put("actionBgColorDark", b.bg)
                        .put("actionTitleColor", "#FFFFFF")
                        .put("actionTitleColorDark", "#FFFFFF")
                        .put("actionIntentType", 2)
                        .put("actionIntent", b.key)
                        .put("action", b.key),
                )
            }
            v2.put("textButton", arr)
        }
        return JSONObject().put("param_v2", v2).put("isShowNotification", true).toString()
    }

    /** `"Alex's iPhone" ("iPhone")` -> `Alex's iPhone`. */
    fun cleanSender(raw: String?): String {
        val v = raw?.trim().orEmpty()
        if (v.isBlank()) return ""
        Regex("""^"?(.*?)"?\s*\(\s*"?(.*?)"?\s*\)$""").find(v)?.let { return clean(it.groupValues[1]) }
        return clean(v)
    }

    private fun shortName(name: String): String =
        name.substringBefore(' ').ifBlank { name }.let { if (it.length > 10) it.take(9) + "\u2026" else it }

    private fun focusExtras(context: Context, buttons: List<FocusButton>, cancelAction: CancelRingAction? = null): Bundle {
        val pics = Bundle().apply {
            putParcelable(PIC_APP, appIcon(context))
        }
        val acts = Bundle()
        buttons.forEach { b ->
            if (b.icon != null) {
                acts.putParcelable(b.key, Notification.Action.Builder(b.icon, null, b.intent).build())
            } else {
                acts.putParcelable(b.key, Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_qs_airdrop), b.title, b.intent).build())
            }
        }
        if (cancelAction != null) {
            val icon = cancelRingIcon(cancelAction.progress, cancelAction.accent)
            acts.putParcelable(cancelAction.key, Notification.Action.Builder(icon, null, cancelAction.intent).build())
        }
        return Bundle().apply {
            putBundle("miui.focus.pics", pics)
            putBundle("miui.focus.actions", acts)
        }
    }

    private fun finishNative(
        builder: Notification.Builder,
        context: Context,
        useFocus: Boolean,
        json: String,
        buttons: List<FocusButton>,
        cancelAction: CancelRingAction? = null,
        remoteViews: RemoteViews? = null,
        lightRemoteViews: RemoteViews? = null,
        darkRemoteViews: RemoteViews? = null,
        noFloat: Boolean = false,
    ): Notification {
        if (useFocus) {
            builder.addExtras(focusExtras(context, buttons, cancelAction))
        }
        val n = builder.build()
        n.extras.putBoolean("airdrop.no_float", noFloat)
        n.extras.putString("airdrop.island_theme", if (getIslandTheme(context) == IslandTheme.LIGHT) "light" else "dark")
        if (remoteViews != null) {
            val shadeLight = lightRemoteViews ?: remoteViews
            val shadeDark = darkRemoteViews ?: remoteViews
            n.extras.putParcelable("airdrop.custom.rv", remoteViews)
            n.extras.putParcelable("airdrop.custom.rv.light", shadeLight)
            n.extras.putParcelable("airdrop.custom.rv.dark", shadeDark)
            if (useFocus) {
                n.extras.putString("miui.focus.param", json)
                val customJson = runCatching {
                    JSONObject(json).optJSONObject("param_v2")?.toString()
                }.getOrNull() ?: json
                n.extras.putString("miui.focus.param.custom", customJson)
                n.extras.putParcelable("miui.focus.rv", shadeLight)
                n.extras.putParcelable("miui.focus.rvNight", shadeDark)
                n.extras.putParcelable("miui.focus.rv.island.expand", remoteViews)
            }
        } else if (useFocus) {
            n.extras.putString("miui.focus.param", json)
        }
        return n
    }

    private fun post(context: Context, id: Int, n: Notification) {
        if (!canPost(context)) {
            Log.w(TAG, "POST_NOTIFICATIONS not granted")
            return
        }
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
            .onFailure { Log.w(TAG, "notify failed: ${it.message}") }
    }

    // ── Receiving ───────────────────────────────────────────────────────────

    fun showReady(context: Context, mode: String, channel: Int) {
        if (receiveStage == Stage.ASK || receiveStage == Stage.TRANSFER || sendActive) {
            hideReady(context)
            return
        }
        if (receiveStage == Stage.DONE && receiveIdleMs() < 8_000L) {
            hideReady(context)
            return
        }
        if (receiveStage == Stage.DONE) {
            receiveStage = Stage.NONE
        }
        ensureChannels(context)
        val islandOn = isIslandEnabled(context)
        val useFocus = islandOn && canShowFocus(context)
        val canPromoted = islandOn && canPostPromoted(context)
        val theme = getIslandTheme(context)
        val modeLabel = when (mode.lowercase()) {
            "auto" -> "自动接收 · 随时可传"
            "ask" -> "询问接收 · 随时可传"
            else -> "所有人可见 · 随时可接收"
        }
        val sig = "$mode|$channel|${theme.name}|$useFocus|$canPromoted|$islandOn"
        if (readyActive && sig == lastReadySig) return
        readyActive = true
        lastReadySig = sig

        val readyTitle = "隔空投送已就绪"
        val readyDetail = modeLabel
        val rv = buildDoneRemoteViews(context, readyTitle, readyDetail, ok = true)
        val lightRv = buildDoneRemoteViews(context, readyTitle, readyDetail, ok = true, IslandTheme.LIGHT)
        val darkRv = buildDoneRemoteViews(context, readyTitle, readyDetail, ok = true, IslandTheme.DARK)
        val b = Notification.Builder(context, liveChannel(context))
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle(readyTitle)
            .setContentText(readyDetail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context, history = false))
        if (canPromoted) {
            applyPromotedLiveUpdate(b, shortText = "就绪", progress = null)
        }
        val json = if (useFocus) focusJson(
            context, business = "airdrop_ready", ticker = readyTitle,
            title = readyTitle, content = readyDetail,
            ring = null, islandLabel = "已就绪",
            accent = COLOR_BLUE,
            firstFloat = false, enableFloat = false,
        ) else ""
        post(context, NOTIF_READY, finishNative(b, context, useFocus, json, emptyList(), null, rv, lightRv, darkRv, noFloat = true))
    }

    fun hideReady(context: Context) {
        if (!readyActive && lastReadySig.isEmpty()) return
        readyActive = false
        lastReadySig = ""
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_READY) }
    }

    private fun restoreReadyIfDiscoverable(context: Context) {
        val state = AirDropController.readCachedState(Long.MAX_VALUE) ?: return
        if (state.discoverable && receiveStage != Stage.ASK && receiveStage != Stage.TRANSFER && !sendActive) {
            showReady(context, state.mode.wire, state.channel)
        }
    }

    fun showAsk(context: Context, incoming: Incoming) {
        hideReady(context)
        ensureChannels(context)
        if (receiveStage == Stage.DONE) {
            runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_RECEIVE) }
        }
        val islandOn = isIslandEnabled(context)
        val useFocus = islandOn && canShowFocus(context)
        val who = senderLabel(incoming.sender, incoming.device)
        val files = incoming.files.ifBlank { "文件" }
        lastSender = senderLabel(incoming.sender)
        lastFile = incoming.files
        lastRxSig = ""
        lastRxPostAt = 0L
        val declineIcon = appleCrossIcon(COLOR_RED)
        val acceptIcon = appleCheckIcon(COLOR_GREEN)
        val buttons = listOf(
            FocusButton(ACT_DECLINE, "拒绝", COLOR_RED, broadcastIntent(context, AirDropBroadcastReceiver.ACTION_DECLINE_REQUEST, 2), declineIcon),
            FocusButton(ACT_ACCEPT, "接受", COLOR_BLUE, broadcastIntent(context, AirDropBroadcastReceiver.ACTION_ACCEPT_REQUEST, 1), acceptIcon),
        )
        receiveStage = Stage.ASK
        lastReceiveUpdate = System.currentTimeMillis()
        val askTitle = who
        val askDetail = "想要共享 $files"
        val rv = buildAskRemoteViews(context, askTitle, askDetail, buttons[0].intent, buttons[1].intent)
        val lightRv = buildAskRemoteViews(context, askTitle, askDetail, buttons[0].intent, buttons[1].intent, IslandTheme.LIGHT)
        val darkRv = buildAskRemoteViews(context, askTitle, askDetail, buttons[0].intent, buttons[1].intent, IslandTheme.DARK)
        setBanner(ActiveBanner(Stage.ASK, true, askTitle, askDetail, -1, true))
        val b = Notification.Builder(context, CHANNEL_ASK)
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle(askTitle)
            .setContentText(askDetail)
            .setStyle(Notification.BigTextStyle().bigText(askDetail))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(false)
            .setTimeoutAfter(120_000)
            .setContentIntent(openAppIntent(context))
            .addAction(Notification.Action.Builder(declineIcon, "×", buttons[0].intent).build())
            .addAction(Notification.Action.Builder(acceptIcon, "✓", buttons[1].intent).build())
        if (islandOn && canPostPromoted(context)) {
            applyPromotedLiveUpdate(b, shortText = shortName(senderLabel(incoming.sender)), progress = null)
        }
        val json = if (useFocus) focusJson(
            context, business = "airdrop_receive", ticker = "来自 ${senderLabel(incoming.sender)} 的隔空投送",
            title = who, content = askDetail,
            islandLabel = shortName(senderLabel(incoming.sender)),
            accent = COLOR_BLUE, buttons = buttons, firstFloat = true, enableFloat = true,
        ) else ""
        post(context, NOTIF_RECEIVE, finishNative(b, context, useFocus, json, buttons, null, rv, lightRv, darkRv))
    }

    fun showReceiving(context: Context, sender: String?, file: String?, progress: Int, detail: String) {
        hideReady(context)
        ensureChannels(context)
        val who = cleanSender(sender).takeIf { it.isNotBlank() && !it.equals("unknown", true) }
            ?: lastSender.ifBlank { "附近的 Apple 设备" }
        lastSender = who
        file?.let { if (it.isNotBlank() && it != "file") lastFile = it }
        val pct = if (progress in 0..100) progress else 0
        val text = detail.takeIf { it.isNotBlank() && it != "0 B" } ?: "准备接收…"
        val sig = "$who|$pct|$text"
        val now = System.currentTimeMillis()
        val prevStage = receiveStage
        val isInitial = prevStage != Stage.TRANSFER
        if (!isInitial) {
            if (sig == lastRxSig) return
            if (pct in 1..99 && now - lastRxPostAt < THROTTLE_MS) return
        } else if (prevStage == Stage.DONE) {
            runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_RECEIVE) }
        }
        lastRxSig = sig
        lastRxPostAt = now

        val islandOn = isIslandEnabled(context)
        val useFocus = islandOn && canShowFocus(context)
        val canPromoted = islandOn && canPostPromoted(context)
        Log.i(TAG, "showReceiving: progress=$pct init=$isInitial canShowFocus=$useFocus canPostPromoted=$canPromoted")
        val cancelIntent = broadcastIntent(context, AirDropBroadcastReceiver.ACTION_CANCEL_RECEIVE, 3)
        receiveStage = Stage.TRANSFER
        lastReceiveUpdate = now
        val rxTitle = "正在从 $who 接收"
        val rv = buildTransferRemoteViews(context, rxTitle, text, pct, cancelIntent)
        val lightRv = buildTransferRemoteViews(context, rxTitle, text, pct, cancelIntent, IslandTheme.LIGHT)
        val darkRv = buildTransferRemoteViews(context, rxTitle, text, pct, cancelIntent, IslandTheme.DARK)
        setBanner(ActiveBanner(Stage.TRANSFER, true, rxTitle, text, pct, true))
        val cancelAction = CancelRingAction(ACT_CANCEL_RECEIVE, cancelIntent, pct, COLOR_BLUE)
        val b = Notification.Builder(context, liveChannel(context))
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle(rxTitle)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(!isInitial)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setTimeoutAfter(120_000)
            .setContentIntent(openAppIntent(context, history = true))
            .addAction(Notification.Action.Builder(cancelRingIcon(pct, COLOR_BLUE), "×", cancelIntent).build())
        if (canPromoted) {
            applyPromotedLiveUpdate(
                b,
                shortText = "$pct%",
                progress = pct,
            )
        }
        val json = if (useFocus) focusJson(
            context, business = "airdrop_receive", ticker = rxTitle,
            title = rxTitle, content = text,
            ring = pct,
            islandLabel = null,
            accent = COLOR_BLUE,
            cancelAction = cancelAction,
            firstFloat = isInitial, enableFloat = isInitial,
        ) else ""
        post(context, NOTIF_RECEIVE, finishNative(b, context, useFocus, json, emptyList(), cancelAction, rv, lightRv, darkRv, noFloat = !isInitial))
    }

    fun showReceived(
        context: Context,
        sender: String?,
        file: String?,
        ok: Boolean,
        detail: String = "",
        savedTo: SaveDestination = SaveDestination.FILES,
        primaryMediaPath: String? = null,
    ) {
        ensureChannels(context)
        val useFocus = isIslandEnabled(context) && canShowFocus(context)
        val who = cleanSender(sender).takeIf { it.isNotBlank() && !it.equals("unknown", true) }
            ?: lastSender.ifBlank { "附近的 Apple 设备" }
        val title = when {
            ok && savedTo == SaveDestination.ALBUM -> "已接收来自 $who 的照片"
            ok && savedTo == SaveDestination.MIXED -> "已接收来自 $who 的内容"
            ok -> "已接收来自 $who 的文件"
            else -> "未能接收来自 $who 的文件"
        }
        val text = when {
            ok && savedTo == SaveDestination.ALBUM -> "已保存至「相册 · AirDrop」"
            ok && savedTo == SaveDestination.MIXED -> "照片已存至「相册 · AirDrop」，其余已存至下载"
            ok -> "已保存至「下载 / AirDrop」"
            else -> friendlyFailure(detail)
        }
        val contentIntent = if (ok && !primaryMediaPath.isNullOrBlank()) {
            openMediaIntent(context, primaryMediaPath)
        } else {
            openAppIntent(context, history = true)
        }
        lastRxSig = ""
        lastRxPostAt = 0L
        val prevStage = receiveStage
        val shouldFloat = prevStage == Stage.NONE
        receiveStage = Stage.DONE
        lastReceiveUpdate = System.currentTimeMillis()
        val rv = buildDoneRemoteViews(context, title, text, ok)
        val lightRv = buildDoneRemoteViews(context, title, text, ok, IslandTheme.LIGHT)
        val darkRv = buildDoneRemoteViews(context, title, text, ok, IslandTheme.DARK)
        setBanner(ActiveBanner(Stage.DONE, true, title, text, if (ok) 100 else -1, ok), autoClearMs = 4_000L)
        val b = Notification.Builder(context, resultChannel(context))
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(false)
            .setAutoCancel(true)
            .setOnlyAlertOnce(!shouldFloat)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent)
        if (useFocus) {
            b.setTimeoutAfter(8_000)
        }
        val json = if (useFocus) focusJson(
            context, business = "airdrop_receive", ticker = title,
            title = title, content = text,
            ring = if (ok) 100 else null, islandLabel = if (ok) null else "失败",
            accent = if (ok) COLOR_GREEN else COLOR_RED,
            firstFloat = shouldFloat, enableFloat = shouldFloat,
        ) else ""
        post(context, NOTIF_RECEIVE, finishNative(b, context, useFocus, json, emptyList(), null, rv, lightRv, darkRv, noFloat = !shouldFloat))
    }

    fun hideReceive(context: Context) {
        receiveStage = Stage.NONE
        lastRxSig = ""
        lastRxPostAt = 0L
        if (_activeBanner.value?.incoming == true) setBanner(null)
        AirDropDynamicIslandOverlay.hide(context)
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_RECEIVE) }
        restoreReadyIfDiscoverable(context)
    }

    fun hideSend(context: Context) {
        sendActive = false
        lastTxSig = ""
        lastTxPostAt = 0L
        if (_activeBanner.value?.incoming == false) setBanner(null)
        AirDropDynamicIslandOverlay.hide(context)
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_SEND) }
        restoreReadyIfDiscoverable(context)
    }

    /** Millis since the receive live activity was last updated. */
    fun receiveIdleMs(): Long = System.currentTimeMillis() - lastReceiveUpdate

    // ── Sending (used by AirDropTransferService as its foreground notification) ──

    fun buildSending(context: Context, peerName: String, what: String, progress: Int = -1, detail: String = ""): Notification {
        hideReady(context)
        ensureChannels(context)
        val islandOn = isIslandEnabled(context)
        val useFocus = islandOn && canShowFocus(context)
        val isInitial = !sendActive
        sendActive = true
        val who = cleanPeer(peerName).ifBlank { "附近的 Apple 设备" }
        val pct = if (progress in 0..100) progress else 0
        val text = when {
            detail.isNotBlank() -> detail
            what.isNotBlank() -> what
            else -> "准备发送…"
        }
        lastTxSig = "$peerName|$pct|$text"
        lastTxPostAt = System.currentTimeMillis()

        val cancelIntent = broadcastIntent(context, AirDropBroadcastReceiver.ACTION_CANCEL_SEND, 4)
        val txTitle = "正在发送到 $who"
        val rv = buildTransferRemoteViews(context, txTitle, text, pct, cancelIntent)
        val lightRv = buildTransferRemoteViews(context, txTitle, text, pct, cancelIntent, IslandTheme.LIGHT)
        val darkRv = buildTransferRemoteViews(context, txTitle, text, pct, cancelIntent, IslandTheme.DARK)
        setBanner(ActiveBanner(Stage.TRANSFER, false, txTitle, text, pct, true))
        val cancelAction = CancelRingAction(ACT_CANCEL_SEND, cancelIntent, pct, COLOR_BLUE)
        val b = Notification.Builder(context, liveChannel(context))
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle(txTitle)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context, history = true))
            .addAction(Notification.Action.Builder(cancelRingIcon(pct, COLOR_BLUE), "×", cancelIntent).build())
        if (islandOn && canPostPromoted(context)) {
            applyPromotedLiveUpdate(
                b,
                shortText = "$pct%",
                progress = pct,
            )
        }
        val json = if (useFocus) focusJson(
            context, business = "airdrop_send", ticker = txTitle,
            title = txTitle, content = text,
            ring = pct,
            islandLabel = null,
            accent = COLOR_BLUE,
            cancelAction = cancelAction,
            firstFloat = isInitial, enableFloat = isInitial,
        ) else ""
        return finishNative(b, context, useFocus, json, emptyList(), cancelAction, rv, lightRv, darkRv, noFloat = !isInitial)
    }

    /** Live update of the outgoing transfer (driven by owly's tx_status via airdropd). */
    fun updateSending(context: Context, peerName: String, what: String, progress: Int, detail: String) {
        val sig = "$peerName|$progress|$detail"
        val now = System.currentTimeMillis()
        if (sig == lastTxSig) return
        if (progress in 1..99 && now - lastTxPostAt < THROTTLE_MS) return
        post(context, NOTIF_SEND, buildSending(context, peerName, what, progress, detail))
    }

    /** Auto-accept mode: a silent shade entry only (no heads-up, no island). */
    fun showQuietReceived(
        context: Context,
        sender: String?,
        count: Int,
        ok: Boolean,
        detail: String = "",
        savedTo: SaveDestination = SaveDestination.FILES,
        primaryMediaPath: String? = null,
    ) {
        ensureChannels(context)
        val who = cleanSender(sender).ifBlank { "附近的 Apple 设备" }
        val title = if (ok) {
            if (count > 1) "已接收来自 $who 的 $count 项内容" else "已接收来自 $who 的内容"
        } else {
            "未能接收来自 $who 的文件"
        }
        val text = when {
            ok && savedTo == SaveDestination.ALBUM -> "已保存至「相册 · AirDrop」"
            ok && savedTo == SaveDestination.MIXED -> "照片已存至「相册 · AirDrop」，其余已存至下载"
            ok -> "已保存至「下载 / AirDrop」"
            else -> friendlyFailure(detail)
        }
        val contentIntent = if (ok && !primaryMediaPath.isNullOrBlank()) {
            openMediaIntent(context, primaryMediaPath)
        } else {
            openAppIntent(context, history = true)
        }
        val n = NotificationCompat.Builder(context, CHANNEL_QUIET)
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()
        receiveStage = Stage.NONE
        lastRxSig = ""
        lastRxPostAt = 0L
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_RECEIVE) }
        post(context, NOTIF_QUIET, n)
    }

    fun showSent(context: Context, peerNameRaw: String, ok: Boolean, message: String) {
        ensureChannels(context)
        sendActive = false
        val useFocus = isIslandEnabled(context) && canShowFocus(context)
        val peerName = cleanPeer(peerNameRaw).ifBlank { "附近的 Apple 设备" }
        val title = if (ok) "已发送到 $peerName" else "未能发送到 $peerName"
        val text = if (ok) "已通过隔空投送发送" else friendlyFailure(message)
        lastTxSig = ""
        lastTxPostAt = 0L
        val rv = buildDoneRemoteViews(context, title, text, ok)
        val lightRv = buildDoneRemoteViews(context, title, text, ok, IslandTheme.LIGHT)
        val darkRv = buildDoneRemoteViews(context, title, text, ok, IslandTheme.DARK)
        setBanner(ActiveBanner(Stage.DONE, false, title, text, if (ok) 100 else -1, ok), autoClearMs = 4_000L)
        val b = Notification.Builder(context, resultChannel(context))
            .setSmallIcon(R.drawable.ic_qs_airdrop)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(false)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context, history = true))
        if (useFocus) {
            b.setTimeoutAfter(if (ok) 8_000 else 20_000)
        }
        val json = if (useFocus) focusJson(
            context, business = "airdrop_send", ticker = title,
            title = title, content = text,
            ring = if (ok) 100 else null, islandLabel = if (ok) null else "失败",
            accent = if (ok) COLOR_GREEN else COLOR_RED,
            firstFloat = false, enableFloat = false,
        ) else ""
        post(context, NOTIF_SEND, finishNative(b, context, useFocus, json, emptyList(), null, rv, lightRv, darkRv, noFloat = true))
    }
}
