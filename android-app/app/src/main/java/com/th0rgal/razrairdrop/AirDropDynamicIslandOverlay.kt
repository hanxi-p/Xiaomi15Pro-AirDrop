package com.th0rgal.razrairdrop

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Native OLED-black Apple-style Dynamic Island overlay aligned to the physical
 * display cutout on HyperOS devices where third-party `miui.focus.param` is
 * blocked by SystemUI's whitelist.
 */
object AirDropDynamicIslandOverlay {
    private const val TAG = "AirDropIslandOverlay"

    private const val COLOR_BG = 0xFF000000.toInt()
    private const val COLOR_RIM = 0xFF2C2C2E.toInt()
    private const val COLOR_TRACK = 0xFF3A3A3C.toInt()
    private const val COLOR_BTN_DARK = 0xFF2C2C2E.toInt()
    private const val COLOR_BTN_DARK_PRESS = 0xFF3A3A3E.toInt()
    private const val COLOR_BLUE = 0xFF0A84FF.toInt()
    private const val COLOR_BLUE_PRESS = 0xFF006AE0.toInt()
    private const val COLOR_GREEN = 0xFF30D158.toInt()
    private const val COLOR_RED = 0xFFFF453A.toInt()
    private const val COLOR_TEXT_PRIMARY = 0xFFFFFFFF.toInt()
    private const val COLOR_TEXT_MUTED = 0xFF98989D.toInt()

    private enum class Mode { HIDDEN, ASK, TRANSFER_COMPACT, TRANSFER_EXPANDED, DONE }

    private data class IslandState(
        val mode: Mode = Mode.HIDDEN,
        val incoming: Boolean = true,
        val title: String = "",
        val subtitle: String = "",
        val progress: Int = -1,
        val ok: Boolean = true,
        val demo: Boolean = false,
        val onAccept: PendingIntent? = null,
        val onDecline: PendingIntent? = null,
        val onCancel: PendingIntent? = null,
        val onOpen: PendingIntent? = null,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var windowManager: WindowManager? = null
    private var overlayView: IslandCanvasView? = null
    private var state: IslandState = IslandState()
    private var hideRunnable: Runnable? = null
    private var demoRunnable: Runnable? = null
    private var demoStep: Int = 0

    fun canUseOverlay(context: Context): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val km = context.getSystemService(KeyguardManager::class.java)
        return km?.isKeyguardLocked != true
    }

    fun isShowing(): Boolean = state.mode != Mode.HIDDEN && overlayView != null

    fun showAsk(
        context: Context,
        sender: String,
        files: String,
        onAccept: PendingIntent,
        onDecline: PendingIntent,
    ) {
        val ctx = context.applicationContext
        runOnMain {
            if (!canUseOverlay(ctx)) return@runOnMain
            cancelTimers()
            val who = sender.ifBlank { "附近的 Apple 设备" }
            val body = "想要共享 ${files.ifBlank { "文件" }}"
            state = IslandState(
                mode = Mode.ASK,
                incoming = true,
                title = who,
                subtitle = body,
                onAccept = onAccept,
                onDecline = onDecline,
            )
            ensureAttached(ctx)
            overlayView?.applyState(state, animate = true)
        }
    }

    fun showTransfer(
        context: Context,
        incoming: Boolean,
        peer: String,
        progress: Int,
        detail: String,
        onCancel: PendingIntent,
        onOpen: PendingIntent,
        startExpanded: Boolean = false,
    ) {
        val ctx = context.applicationContext
        runOnMain {
            if (!canUseOverlay(ctx)) return@runOnMain
            cancelTimers()
            val who = peer.ifBlank { "附近的 Apple 设备" }
            val mode = when {
                startExpanded -> Mode.TRANSFER_EXPANDED
                state.mode == Mode.TRANSFER_EXPANDED -> Mode.TRANSFER_EXPANDED
                else -> Mode.TRANSFER_COMPACT
            }
            val title = if (incoming) "正在从 $who 接收" else "正在发送到 $who"
            val pct = if (progress in 0..100) progress else 0
            val subtitle = detail.takeIf { it.isNotBlank() && it != "0 B" }
                ?: if (incoming) "准备接收…" else "准备发送…"
            state = IslandState(
                mode = mode,
                incoming = incoming,
                title = title,
                subtitle = subtitle,
                progress = pct,
                onCancel = onCancel,
                onOpen = onOpen,
            )
            ensureAttached(ctx)
            overlayView?.applyState(state, animate = true)
        }
    }

    fun showDone(
        context: Context,
        title: String,
        subtitle: String,
        ok: Boolean,
        onOpen: PendingIntent,
    ) {
        val ctx = context.applicationContext
        runOnMain {
            if (!canUseOverlay(ctx)) return@runOnMain
            cancelTimers()
            state = IslandState(
                mode = Mode.DONE,
                title = title,
                subtitle = subtitle,
                ok = ok,
                progress = if (ok) 100 else -1,
                onOpen = onOpen,
            )
            ensureAttached(ctx)
            overlayView?.applyState(state, animate = true)
            scheduleAutoHide(if (ok) 3500L else 5500L)
        }
    }

    fun hide(context: Context? = null) {
        runOnMain {
            if (context != null) appContext = context.applicationContext
            cancelTimers()
            if (state.mode == Mode.HIDDEN && overlayView == null) return@runOnMain
            state = IslandState(mode = Mode.HIDDEN)
            val v = overlayView ?: return@runOnMain
            v.animateOutAndRemove {
                detachView()
            }
        }
    }

    /** Local interactive demo (no interaction with airdropd). */
    fun startInteractivePreview(context: Context) {
        val ctx = context.applicationContext
        runOnMain {
            if (!Settings.canDrawOverlays(ctx)) return@runOnMain
            cancelTimers()
            state = IslandState(
                mode = Mode.ASK,
                incoming = true,
                title = "Mimosa 的 iPhone",
                subtitle = "想要共享 1 张照片 (HEIC · 4.8 MB)",
                demo = true,
            )
            ensureAttached(ctx)
            overlayView?.applyState(state, animate = true)
        }
    }

    fun showDemoStage(context: Context, stage: String, progress: Int = 47, detail: String = "") {
        val ctx = context.applicationContext
        runOnMain {
            if (!Settings.canDrawOverlays(ctx)) return@runOnMain
            cancelTimers()
            when (stage.lowercase()) {
                "ask" -> state = IslandState(
                    mode = Mode.ASK,
                    incoming = true,
                    title = "Mimosa 的 iPhone",
                    subtitle = "想要共享 IMG_0386.HEIC (4.8 MB)",
                    demo = true,
                )
                "transfer" -> state = IslandState(
                    mode = Mode.TRANSFER_COMPACT,
                    incoming = true,
                    title = "正在从 Mimosa 的 iPhone 接收",
                    subtitle = detail.ifBlank { "24.8 / 61.0 MB · 18.6 MB/s" },
                    progress = progress.coerceIn(0, 100),
                    demo = true,
                )
                "transfer_expanded" -> state = IslandState(
                    mode = Mode.TRANSFER_EXPANDED,
                    incoming = true,
                    title = "正在从 Mimosa 的 iPhone 接收",
                    subtitle = detail.ifBlank { "24.8 / 61.0 MB · 18.6 MB/s" },
                    progress = progress.coerceIn(0, 100),
                    demo = true,
                )
                "done" -> {
                    state = IslandState(
                        mode = Mode.DONE,
                        title = "已接收来自 Mimosa 的照片",
                        subtitle = "已保存至「相册 · AirDrop」",
                        ok = true,
                        progress = 100,
                        demo = true,
                    )
                    scheduleAutoHide(4000L)
                }
                else -> {
                    hide(ctx)
                    return@runOnMain
                }
            }
            ensureAttached(ctx)
            overlayView?.applyState(state, animate = true)
        }
    }

    private fun startDemoTransferLoop() {
        cancelDemoLoop()
        demoStep = 0
        state = state.copy(
            mode = Mode.TRANSFER_COMPACT,
            title = "正在从 Mimosa 的 iPhone 接收",
            subtitle = "0% · 0.0 MB / 4.8 MB",
            progress = 0,
            demo = true,
        )
        overlayView?.applyState(state, animate = true)
        val tick = object : Runnable {
            override fun run() {
                if (!state.demo || (state.mode != Mode.TRANSFER_COMPACT && state.mode != Mode.TRANSFER_EXPANDED)) {
                    return
                }
                demoStep += 1
                val p = min(100, demoStep * 7)
                val mb = String.format(java.util.Locale.US, "%.1f MB / 4.8 MB", 4.8f * p / 100f)
                if (p < 100) {
                    state = state.copy(progress = p, subtitle = "$p% · $mb")
                    overlayView?.applyState(state, animate = true)
                    mainHandler.postDelayed(this, 160L)
                } else {
                    state = state.copy(
                        mode = Mode.DONE,
                        title = "已接收来自 Mimosa 的照片",
                        subtitle = "已保存至「相册 · AirDrop」",
                        ok = true,
                        progress = 100,
                    )
                    overlayView?.applyState(state, animate = true)
                    scheduleAutoHide(3500L)
                }
            }
        }
        demoRunnable = tick
        mainHandler.postDelayed(tick, 220L)
    }

    private fun scheduleAutoHide(delayMs: Long) {
        hideRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { hide() }
        hideRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelDemoLoop() {
        demoRunnable?.let { mainHandler.removeCallbacks(it) }
        demoRunnable = null
    }

    private fun cancelTimers() {
        hideRunnable?.let { mainHandler.removeCallbacks(it) }
        hideRunnable = null
        cancelDemoLoop()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun queryCutoutBottomPx(wm: WindowManager, density: Float): Float {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val rect = runCatching {
                wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRectTop
            }.getOrNull()
            if (rect != null && rect.bottom > 0) {
                return rect.bottom.toFloat()
            }
        }
        return 40f * density
    }

    private fun ensureAttached(ctx: Context) {
        appContext = ctx
        val wm = windowManager ?: ctx.getSystemService(WindowManager::class.java).also { windowManager = it }
        val density = ctx.resources.displayMetrics.density
        val cutoutBottomPx = queryCutoutBottomPx(wm, density)

        val existing = overlayView
        if (existing != null) {
            existing.updateCutout(cutoutBottomPx)
            return
        }

        val view = IslandCanvasView(ctx, cutoutBottomPx) { action ->
            handleViewAction(action)
        }
        val params = WindowManager.LayoutParams(
            view.surfaceWidthPx,
            view.surfaceHeightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 0
            layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            title = "AirDropDynamicIsland"
        }

        runCatching {
            wm.addView(view, params)
            overlayView = view
        }.onFailure {
            Log.e(TAG, "Failed to add Dynamic Island overlay: ${it.message}")
            overlayView = null
        }
    }

    private fun detachView() {
        val v = overlayView ?: return
        overlayView = null
        v.release()
        runCatching { windowManager?.removeViewImmediate(v) }
            .onFailure { runCatching { windowManager?.removeView(v) } }
    }

    private enum class Action { ACCEPT, DECLINE, CANCEL, EXPAND, COLLAPSE, OPEN }

    private fun handleViewAction(action: Action) {
        when (action) {
            Action.ACCEPT -> {
                if (state.demo) {
                    startDemoTransferLoop()
                } else {
                    val pi = state.onAccept
                    runCatching { pi?.send() }
                }
            }
            Action.DECLINE -> {
                if (!state.demo) runCatching { state.onDecline?.send() }
                hide()
            }
            Action.CANCEL -> {
                if (!state.demo) runCatching { state.onCancel?.send() }
                hide()
            }
            Action.EXPAND -> {
                if (state.mode == Mode.TRANSFER_COMPACT) {
                    state = state.copy(mode = Mode.TRANSFER_EXPANDED)
                    overlayView?.applyState(state, animate = true)
                }
            }
            Action.COLLAPSE -> {
                if (state.mode == Mode.TRANSFER_EXPANDED) {
                    state = state.copy(mode = Mode.TRANSFER_COMPACT)
                    overlayView?.applyState(state, animate = true)
                }
            }
            Action.OPEN -> {
                if (!state.demo) runCatching { state.onOpen?.send() }
                if (state.mode == Mode.DONE) hide()
            }
        }
    }

    @SuppressLint("ViewConstructor")
    private class IslandCanvasView(
        context: Context,
        private var cutoutBottomPx: Float,
        private val onAction: (Action) -> Unit,
    ) : View(context) {
        private val d = context.resources.displayMetrics.density
        private fun dp(v: Float) = v * d

        private val compactTopY = dp(8f)
        private val maxCardW = dp(356f)
        private val maxCardH = dp(136f)
        private val sidePad = dp(16f)
        private val bottomPad = dp(20f)

        val surfaceWidthPx: Int = (maxCardW + sidePad * 2f).toInt()
        val surfaceHeightPx: Int = (compactTopY + max(dp(44f), cutoutBottomPx) + dp(110f) + bottomPad).toInt()

        private var curTopY = compactTopY
        private var curW = dp(90f)
        private var curH = dp(32f)
        private var curR = dp(16f)
        private var curAlpha = 0f
        private var curProgress = 0f
        private var targetProgress = 0f
        private var spinAngle = 0f
        private var pulsePhase = 0f
        private var contentAlpha = 0f

        private var startTopY = curTopY
        private var startW = curW
        private var startH = curH
        private var startR = curR
        private var startAlpha = curAlpha
        private var targetTopY = curTopY
        private var targetW = curW
        private var targetH = curH
        private var targetR = curR
        private var targetAlpha = 1f

        private var currentState: IslandState = IslandState(mode = Mode.HIDDEN)
        private var pressedZone: Action? = null

        private var morphAnim: ValueAnimator? = null
        private var progAnim: ValueAnimator? = null
        private var spinAnim: ValueAnimator? = null

        private val pillRect = RectF()
        private val declineRect = RectF()
        private val acceptRect = RectF()
        private val cancelRect = RectF()
        private val headerRect = RectF()
        private val badgePath = Path()

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BG
            style = Paint.Style.FILL
            setShadowLayer(dp(12f), 0f, dp(5f), 0x80000000.toInt())
        }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_RIM
            style = Paint.Style.STROKE
            strokeWidth = max(1f, dp(0.75f))
        }
        private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            textSize = dp(15.5f)
        }
        private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            textSize = dp(12.5f)
        }
        private val btnPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            textSize = dp(15f)
            textAlign = Paint.Align.CENTER
        }
        private val pctPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BLUE
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            textSize = dp(13f)
            fontFeatureSettings = "tnum"
        }

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        fun updateCutout(bottomPx: Float) {
            if (bottomPx > 0f && bottomPx != cutoutBottomPx) {
                cutoutBottomPx = bottomPx
                invalidate()
            }
        }

        private fun expandedTopY(): Float = compactTopY

        private fun contentTopInset(): Float = max(dp(34f), cutoutBottomPx - compactTopY + dp(4f))

        fun applyState(newState: IslandState, animate: Boolean) {
            val prevMode = currentState.mode
            currentState = newState

            val topInset = contentTopInset()
            val (ttop, tw, th, tr) = when (newState.mode) {
                Mode.HIDDEN -> listOf(compactTopY, dp(72f), dp(28f), dp(14f))
                Mode.TRANSFER_COMPACT -> listOf(compactTopY, dp(164f), dp(34f), dp(17f))
                Mode.TRANSFER_EXPANDED -> listOf(compactTopY, dp(356f), topInset + dp(88f), dp(32f))
                Mode.ASK -> listOf(compactTopY, dp(356f), topInset + dp(76f), dp(32f))
                Mode.DONE -> listOf(compactTopY, dp(344f), topInset + dp(68f), dp(30f))
            }

            if (newState.mode != Mode.HIDDEN) {
                val p = newState.progress.coerceIn(0, 100) / 100f
                if (prevMode != newState.mode || !animate) {
                    curProgress = p
                    targetProgress = p
                } else if (p != targetProgress) {
                    targetProgress = p
                    progAnim?.cancel()
                    val from = curProgress
                    progAnim = ValueAnimator.ofFloat(from, p).apply {
                        duration = 200L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener {
                            curProgress = it.animatedValue as Float
                            invalidate()
                        }
                        start()
                    }
                }
            }

            stopSpinner()

            if (!animate) {
                curTopY = ttop; curW = tw; curH = th; curR = tr
                curAlpha = 1f; contentAlpha = 1f
                invalidate()
                return
            }

            if (prevMode == newState.mode) {
                invalidate()
                return
            }

            morphAnim?.cancel()
            startTopY = curTopY; startW = curW; startH = curH; startR = curR; startAlpha = curAlpha
            targetTopY = ttop; targetW = tw; targetH = th; targetR = tr; targetAlpha = 1f
            contentAlpha = 0f

            val expanding = th > startH || tw > startW
            morphAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (expanding) 380L else 280L
                interpolator = if (expanding) OvershootInterpolator(0.85f) else DecelerateInterpolator(1.6f)
                addUpdateListener { va ->
                    val f = va.animatedFraction
                    val v = va.animatedValue as Float
                    curTopY = startTopY + (targetTopY - startTopY) * v
                    curW = startW + (targetW - startW) * v
                    curH = startH + (targetH - startH) * v
                    curR = startR + (targetR - startR) * v
                    curAlpha = (startAlpha + (targetAlpha - startAlpha) * f).coerceIn(0f, 1f)
                    contentAlpha = ((f - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    invalidate()
                }
                start()
            }
        }

        fun animateOutAndRemove(onDone: () -> Unit) {
            stopSpinner()
            morphAnim?.cancel()
            startTopY = curTopY; startW = curW; startH = curH; startR = curR; startAlpha = curAlpha
            morphAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 240L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    val f = va.animatedFraction
                    curTopY = startTopY + (compactTopY - startTopY) * f
                    curW = startW + (dp(68f) - startW) * f
                    curH = startH + (dp(28f) - startH) * f
                    curR = startR + (dp(14f) - startR) * f
                    curAlpha = (1f - f).coerceIn(0f, 1f)
                    contentAlpha = (1f - f * 2.5f).coerceIn(0f, 1f)
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = onDone()
                    override fun onAnimationCancel(animation: Animator) = onDone()
                })
                start()
            }
        }

        private fun ensureSpinner() {
            if (spinAnim?.isRunning == true) return
            spinAnim = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 1100L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    spinAngle = it.animatedValue as Float
                    pulsePhase = (spinAngle / 360f) * (2f * Math.PI.toFloat())
                    invalidate()
                }
                start()
            }
        }

        private fun stopSpinner() {
            spinAnim?.cancel()
            spinAnim = null
        }

        fun release() {
            stopSpinner()
            morphAnim?.cancel()
            progAnim?.cancel()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val left = cx - curW / 2f
            val right = cx + curW / 2f
            val bottom = curTopY + curH
            pillRect.set(left, curTopY, right, bottom)

            bgPaint.alpha = (curAlpha * 255).toInt()
            rimPaint.alpha = (curAlpha * 210).toInt()
            canvas.drawRoundRect(pillRect, curR, curR, bgPaint)
            canvas.drawRoundRect(pillRect, curR, curR, rimPaint)

            if (contentAlpha <= 0.02f) return

            badgePath.reset()
            badgePath.addRoundRect(pillRect, curR, curR, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(badgePath)

            val alphaInt = (contentAlpha * curAlpha * 255).toInt()
            when (currentState.mode) {
                Mode.TRANSFER_COMPACT -> drawCompactTransfer(canvas, pillRect, cx, alphaInt)
                Mode.TRANSFER_EXPANDED -> drawExpandedTransfer(canvas, pillRect, alphaInt)
                Mode.ASK -> drawAsk(canvas, pillRect, alphaInt)
                Mode.DONE -> drawDone(canvas, pillRect, alphaInt)
                Mode.HIDDEN -> Unit
            }
            canvas.restore()
        }

        private fun drawAirDropBadge(canvas: Canvas, cx: Float, cy: Float, radius: Float, alpha: Int) {
            solidPaint.alpha = alpha
            solidPaint.shader = LinearGradient(
                cx, cy - radius, cx, cy + radius,
                intArrayOf(0xFF1E90FF.toInt(), 0xFF007AFF.toInt(), 0xFF0062E6.toInt()),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, radius, solidPaint)
            solidPaint.shader = null

            val arcCy = cy + radius * 0.08f
            strokePaint.color = Color.WHITE
            strokePaint.alpha = alpha
            strokePaint.strokeWidth = radius * 0.135f
            val radii = floatArrayOf(0.62f, 0.42f, 0.22f)
            val tmp = RectF()
            for (rf in radii) {
                val r = radius * rf
                tmp.set(cx - r, arcCy - r, cx + r, arcCy + r)
                canvas.drawArc(tmp, 140f, 260f, false, strokePaint)
            }
            solidPaint.color = Color.WHITE
            solidPaint.alpha = alpha
            canvas.drawCircle(cx, arcCy, radius * 0.09f, solidPaint)
        }

        private fun drawCompactTransfer(canvas: Canvas, rect: RectF, cx: Float, alpha: Int) {
            val midY = rect.centerY()
            val badgeR = dp(10.5f)
            val badgeCx = rect.left + dp(18f)
            drawAirDropBadge(canvas, badgeCx, midY, badgeR, alpha)

            // Pure percentage right of camera dead-zone
            val pct = currentState.progress.coerceIn(0, 100)
            pctPaint.alpha = alpha
            pctPaint.textSize = dp(12.5f)
            pctPaint.textAlign = Paint.Align.RIGHT
            pctPaint.color = COLOR_BLUE
            val fm = pctPaint.fontMetrics
            canvas.drawText("$pct%", rect.right - dp(14f), midY - (fm.ascent + fm.descent) / 2f, pctPaint)

            // Keep center 36dp purely black to absorb physical punch-hole camera.
            solidPaint.color = COLOR_BG
            solidPaint.alpha = 255
            canvas.drawRect(cx - dp(18f), rect.top, cx + dp(18f), rect.bottom, solidPaint)
        }

        private fun drawAsk(canvas: Canvas, rect: RectF, alpha: Int) {
            val padX = dp(18f)
            val bodyTop = rect.top + contentTopInset()
            val bodyCy = (bodyTop + rect.bottom - dp(8f)) / 2f
            val badgeR = dp(19f)
            val badgeCx = rect.left + padX + badgeR
            drawAirDropBadge(canvas, badgeCx, bodyCy, badgeR, alpha)

            val btnR = dp(18f)
            val gap = dp(10f)
            val acceptCx = rect.right - padX - btnR
            val declineCx = acceptCx - btnR * 2f - gap
            declineRect.set(declineCx - btnR, bodyCy - btnR, declineCx + btnR, bodyCy + btnR)
            acceptRect.set(acceptCx - btnR, bodyCy - btnR, acceptCx + btnR, bodyCy + btnR)

            solidPaint.color = if (pressedZone == Action.DECLINE) 0xFFD9362E.toInt() else COLOR_RED
            solidPaint.alpha = alpha
            canvas.drawCircle(declineCx, bodyCy, btnR, solidPaint)
            strokePaint.color = Color.WHITE
            strokePaint.alpha = alpha
            strokePaint.strokeWidth = dp(2.3f)
            val xh = dp(5.5f)
            canvas.drawLine(declineCx - xh, bodyCy - xh, declineCx + xh, bodyCy + xh, strokePaint)
            canvas.drawLine(declineCx + xh, bodyCy - xh, declineCx - xh, bodyCy + xh, strokePaint)

            solidPaint.color = if (pressedZone == Action.ACCEPT) 0xFF28B84E.toInt() else COLOR_GREEN
            solidPaint.alpha = alpha
            canvas.drawCircle(acceptCx, bodyCy, btnR, solidPaint)
            val checkPath = Path().apply {
                moveTo(acceptCx - dp(6.2f), bodyCy + dp(0.3f))
                lineTo(acceptCx - dp(1.8f), bodyCy + dp(4.8f))
                lineTo(acceptCx + dp(6.5f), bodyCy - dp(4.5f))
            }
            canvas.drawPath(checkPath, strokePaint)

            val textX = badgeCx + badgeR + dp(12f)
            val textMaxW = (declineRect.left - dp(12f)) - textX

            titlePaint.alpha = alpha
            titlePaint.textSize = dp(15f)
            val title = TextUtils.ellipsize(currentState.title, titlePaint, textMaxW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(title, textX, bodyCy - dp(3f), titlePaint)

            subPaint.alpha = alpha
            subPaint.textSize = dp(12.5f)
            val sub = TextUtils.ellipsize(currentState.subtitle, subPaint, textMaxW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(sub, textX, bodyCy + dp(15f), subPaint)
        }

        private fun drawExpandedTransfer(canvas: Canvas, rect: RectF, alpha: Int) {
            val padX = dp(18f)
            val bodyTop = rect.top + contentTopInset()
            val badgeR = dp(19f)
            val badgeCx = rect.left + padX + badgeR
            val badgeCy = bodyTop + dp(6f) + badgeR
            drawAirDropBadge(canvas, badgeCx, badgeCy, badgeR, alpha)

            // Cancel X circular button on right
            val cancelR = dp(17f)
            val cancelCx = rect.right - padX - cancelR
            val cancelCy = badgeCy
            cancelRect.set(cancelCx - cancelR, cancelCy - cancelR, cancelCx + cancelR, cancelCy + cancelR)
            solidPaint.color = if (pressedZone == Action.CANCEL) COLOR_BTN_DARK_PRESS else COLOR_BTN_DARK
            solidPaint.alpha = alpha
            canvas.drawCircle(cancelCx, cancelCy, cancelR, solidPaint)

            strokePaint.color = Color.WHITE
            strokePaint.alpha = alpha
            strokePaint.strokeWidth = dp(2.1f)
            val xh = dp(5.2f)
            canvas.drawLine(cancelCx - xh, cancelCy - xh, cancelCx + xh, cancelCy + xh, strokePaint)
            canvas.drawLine(cancelCx + xh, cancelCy - xh, cancelCx - xh, cancelCy + xh, strokePaint)

            val textX = badgeCx + badgeR + dp(12f)
            val pctRightX = cancelRect.left - dp(12f)
            headerRect.set(rect.left, rect.top, cancelRect.left - dp(4f), badgeCy + badgeR + dp(6f))

            val pctText = "${currentState.progress.coerceIn(0, 100)}%"
            pctPaint.alpha = alpha
            pctPaint.textSize = dp(13f)
            pctPaint.textAlign = Paint.Align.RIGHT
            pctPaint.color = COLOR_BLUE
            val pctW = pctPaint.measureText(pctText)
            canvas.drawText(pctText, pctRightX, badgeCy - dp(3f), pctPaint)

            val titleMaxW = (pctRightX - pctW - dp(8f)) - textX
            titlePaint.alpha = alpha
            titlePaint.textSize = dp(15f)
            val title = TextUtils.ellipsize(currentState.title, titlePaint, max(0f, titleMaxW), TextUtils.TruncateAt.END).toString()
            canvas.drawText(title, textX, badgeCy - dp(3f), titlePaint)

            val subMaxW = (cancelRect.left - dp(10f)) - textX
            subPaint.alpha = alpha
            subPaint.textSize = dp(12.5f)
            val sub = TextUtils.ellipsize(currentState.subtitle, subPaint, max(0f, subMaxW), TextUtils.TruncateAt.END).toString()
            canvas.drawText(sub, textX, badgeCy + dp(15f), subPaint)

            // Single solid Apple-Blue progress bar (no gap, no stop dot, no indeterminate bounce)
            val barH = dp(5.5f)
            val barTop = rect.bottom - dp(14f) - barH
            val barLeft = rect.left + padX
            val barRight = rect.right - padX
            val barRect = RectF(barLeft, barTop, barRight, barTop + barH)
            solidPaint.color = COLOR_TRACK
            solidPaint.alpha = alpha
            canvas.drawRoundRect(barRect, barH / 2f, barH / 2f, solidPaint)

            val pFrac = curProgress.coerceIn(0f, 1f)
            if (pFrac > 0f) {
                solidPaint.color = COLOR_BLUE
                solidPaint.alpha = alpha
                val fillW = max(barH, barRect.width() * pFrac)
                val fillRect = RectF(barLeft, barTop, min(barRight, barLeft + fillW), barTop + barH)
                canvas.drawRoundRect(fillRect, barH / 2f, barH / 2f, solidPaint)
            }
        }

        private fun drawDone(canvas: Canvas, rect: RectF, alpha: Int) {
            val padX = dp(18f)
            val bodyTop = rect.top + contentTopInset()
            val iconR = dp(18f)
            val iconCx = rect.left + padX + iconR
            val iconCy = (bodyTop + rect.bottom - dp(10f)) / 2f

            solidPaint.color = if (currentState.ok) COLOR_GREEN else COLOR_RED
            solidPaint.alpha = alpha
            canvas.drawCircle(iconCx, iconCy, iconR, solidPaint)

            strokePaint.color = Color.WHITE
            strokePaint.alpha = alpha
            strokePaint.strokeWidth = dp(2.8f)
            if (currentState.ok) {
                val p = Path().apply {
                    moveTo(iconCx - dp(7f), iconCy + dp(0.5f))
                    lineTo(iconCx - dp(2f), iconCy + dp(5.5f))
                    lineTo(iconCx + dp(7.5f), iconCy - dp(5f))
                }
                canvas.drawPath(p, strokePaint)
            } else {
                val xh = dp(6f)
                canvas.drawLine(iconCx - xh, iconCy - xh, iconCx + xh, iconCy + xh, strokePaint)
                canvas.drawLine(iconCx + xh, iconCy - xh, iconCx - xh, iconCy + xh, strokePaint)
            }

            val textX = iconCx + iconR + dp(13f)
            val textMaxW = (rect.right - padX) - textX
            titlePaint.alpha = alpha
            titlePaint.textSize = dp(15.5f)
            val title = TextUtils.ellipsize(currentState.title, titlePaint, textMaxW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(title, textX, iconCy - dp(3f), titlePaint)

            subPaint.alpha = alpha
            subPaint.textSize = dp(12.5f)
            val sub = TextUtils.ellipsize(currentState.subtitle, subPaint, textMaxW, TextUtils.TruncateAt.END).toString()
            canvas.drawText(sub, textX, iconCy + dp(15f), subPaint)
        }

        private fun hitTest(x: Float, y: Float): Action? = when (currentState.mode) {
            Mode.ASK -> when {
                declineRect.contains(x, y) -> Action.DECLINE
                acceptRect.contains(x, y) -> Action.ACCEPT
                else -> null
            }
            Mode.TRANSFER_COMPACT -> if (pillRect.contains(x, y)) Action.EXPAND else null
            Mode.TRANSFER_EXPANDED -> when {
                cancelRect.contains(x, y) -> Action.CANCEL
                headerRect.contains(x, y) -> Action.COLLAPSE
                pillRect.contains(x, y) -> Action.COLLAPSE
                else -> null
            }
            Mode.DONE -> if (pillRect.contains(x, y)) Action.OPEN else null
            Mode.HIDDEN -> null
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                if (currentState.mode == Mode.TRANSFER_EXPANDED) {
                    onAction(Action.COLLAPSE)
                }
                return false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressedZone = hitTest(event.x, event.y)
                    if (pressedZone != null) {
                        invalidate()
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    val cur = hitTest(event.x, event.y)
                    if (cur != pressedZone) {
                        pressedZone = null
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val target = pressedZone
                    pressedZone = null
                    invalidate()
                    if (target != null && hitTest(event.x, event.y) == target) {
                        onAction(target)
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressedZone = null
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
