package com.th0rgal.razrairdrop

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.th0rgal.razrairdrop.ui.theme.LocalOrbPalette
import com.th0rgal.razrairdrop.ui.theme.RazrAirDropTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val UI_PREFS = "airdrop_ui"
private const val KEY_ONBOARDING_SHOWN = "onboarding_tip_v1_shown"

// Unified Home layout geometry constants
private val CARD_CORNER = 14.dp
private val GROUP_GAP = 16.dp
private val ROW_HEIGHT = 56.dp

class MainActivity : ComponentActivity() {

    private val showHistory = mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val mediaPath = intent?.getStringExtra(AirDropIsland.EXTRA_OPEN_MEDIA_PATH)
        if (!mediaPath.isNullOrBlank()) {
            if (FileActions.mediaUri(this, mediaPath) != null) {
                FileActions.open(this, mediaPath)
                return
            }
            showHistory.value = true
            return
        }
        if (intent?.getBooleanExtra(AirDropIsland.EXTRA_OPEN_HISTORY, false) == true) {
            showHistory.value = true
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.BLUETOOTH_ADVERTISE] == true) {
            AirDropController.readCachedState()?.let { state ->
                AirDropBleWake.setDiscoverableActive(applicationContext, state.discoverable)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AirDropController.attach(applicationContext)
        HistoryStore.load(applicationContext)
        handleLaunchIntent(intent)

        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        val missingPermissions = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_ADVERTISE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_SCAN)
                != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (missingPermissions.isNotEmpty()) {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        }

        AirDropIsland.ensureChannels(applicationContext)

        setContent {
            val useDark = isSystemInDarkTheme()
            SideEffect {
                enableEdgeToEdge(
                    statusBarStyle = if (useDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (useDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                )
            }

            RazrAirDropTheme(darkTheme = useDark) {
                val downloadDir = AirDropController.stateFlow.collectAsState().value?.downloadDir
                    ?: AirDropController.readCachedState(Long.MAX_VALUE)?.downloadDir
                    ?: "/sdcard/Download/AirDrop"
                if (showHistory.value) {
                    HistoryScreen(
                        downloadDir = downloadDir,
                        onBack = { showHistory.value = false },
                    )
                } else {
                    AirDropHomeScreen(
                        onOpenHistory = { showHistory.value = true },
                        onRequestAddTile = { requestAddQuickSettingsTile() },
                    )
                }
            }
        }
    }

    private fun requestAddQuickSettingsTile() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, "请在控制中心编辑页面添加 AirDrop 磁贴", Toast.LENGTH_LONG).show()
            return
        }
        val sbm = getSystemService(StatusBarManager::class.java) ?: return
        sbm.requestAddTileService(
            ComponentName(this, AirDropTileService::class.java),
            getString(R.string.tile_label),
            Icon.createWithResource(this, R.drawable.ic_qs_airdrop),
            mainExecutor,
        ) { resultCode ->
            val msg = when (resultCode) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "已添加到控制中心"
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "控制中心中已存在该磁贴"
                else -> "已取消添加"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun AirDropHomeScreen(
    onOpenHistory: () -> Unit,
    onRequestAddTile: () -> Unit,
) {
    val palette = LocalOrbPalette.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val initialCached = remember { AirDropController.readCachedState(Long.MAX_VALUE) }
    var state by remember { mutableStateOf(initialCached ?: AirDropState()) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var showAboutSheet by remember { mutableStateOf(false) }
    var showRestoreStockConfirm by remember { mutableStateOf(false) }
    var showDebugSheet by remember { mutableStateOf(false) }
    var convertLivePhotos by remember { mutableStateOf(MotionPhotoConverter.isEnabled(context)) }
    var sendLivePhotos by remember { mutableStateOf(LivePhotoEncoder.isEnabled(context)) }
    var nativeIslandReady by remember { mutableStateOf(AirDropIsland.isNativeIslandReady(context)) }
    var islandEnabled by remember { mutableStateOf(AirDropIsland.isIslandEnabled(context)) }
    var islandTheme by remember { mutableStateOf(AirDropIsland.getIslandTheme(context)) }
    var showOnboardingTip by remember {
        mutableStateOf(
            !context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ONBOARDING_SHOWN, false)
        )
    }
    var askBeforeReceive by remember {
        mutableStateOf(
            (initialCached?.preferredMode ?: ReceiveMode.ASK) != ReceiveMode.AUTO
        )
    }

    fun applyState(s: AirDropState) {
        state = s
        if (s.mode == ReceiveMode.ASK) askBeforeReceive = true
        else if (s.mode == ReceiveMode.AUTO) askBeforeReceive = false
        AirDropBleWake.setDiscoverableActive(context, s.discoverable)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                HistoryStore.load(context)
                nativeIslandReady = AirDropIsland.isNativeIslandReady(context)
                islandEnabled = AirDropIsland.isIslandEnabled(context)
                islandTheme = AirDropIsland.getIslandTheme(context)
                scope.launch { applyState(AirDropController.recheckRoot()) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        initialCached?.let { AirDropBleWake.setDiscoverableActive(context, it.discoverable) }
        val fresh = AirDropController.recheckRoot()
        applyState(fresh)
        if (fresh.rootAvailable && fresh.moduleInstalled && fresh.driverLoaded && !fresh.discoverable && !busy) {
            busy = true
            val target = if (askBeforeReceive) ReceiveMode.ASK else ReceiveMode.AUTO
            val s = AirDropController.setMode(target, context)
            applyState(s)
            if (!s.discoverable) {
                feedback = s.lastError.ifBlank { "开启失败" }
            }
            busy = false
        }
        while (true) {
            delay(5000)
            if (!busy) {
                val polled = AirDropController.readCachedState() ?: AirDropController.getStatus()
                applyState(polled)
            }
        }
    }

    LaunchedEffect(Unit) {
        AirDropController.stateFlow.collect { s ->
            if (s != null && !busy) applyState(s)
        }
    }

    LaunchedEffect(feedback) {
        if (feedback != null && !busy) {
            delay(3000)
            feedback = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            // ── Hero Header: Emblem + Title (auto-enabled on launch) ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 20.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AirDropLogoBadge(active = state.discoverable, size = 48.dp)
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "隔空投送",
                        style = MaterialTheme.typography.displaySmall,
                        color = palette.fgStrong,
                        maxLines = 1,
                    )
                    val alertText = when {
                        busy -> "处理中…"
                        !state.rootAvailable -> "未获得 Root 权限"
                        !state.moduleInstalled -> "未检测到内核模块"
                        !state.driverLoaded -> "当前为官方驱动"
                        else -> null
                    }
                    if (alertText != null) {
                        Text(
                            text = alertText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (busy) palette.fgMuted else palette.red,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // ── Error / Feedback Banner (unified corner radius & spacing) ──
            val bannerText = feedback ?: state.lastError.takeIf { it.isNotBlank() }
            if (bannerText != null) {
                val isErr = state.lastError.isNotBlank() && feedback == null
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(CARD_CORNER),
                    color = if (isErr) palette.red.copy(alpha = 0.12f) else palette.blue.copy(alpha = 0.10f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = ROW_HEIGHT)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = if (isErr) Icons.Rounded.ErrorOutline else Icons.Rounded.Info,
                            contentDescription = null,
                            tint = if (isErr) palette.red else palette.blue,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isErr) palette.red else palette.fgStrong,
                            modifier = Modifier.weight(1f),
                        )
                        if (!state.rootAvailable) {
                            TextButton(
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        val s = AirDropController.recheckRoot()
                                        applyState(s)
                                        busy = false
                                    }
                                },
                            ) {
                                Text("重试", color = palette.blue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(GROUP_GAP))
            }

            // ── Pending Incoming Transfer Prompt (unified corner radius & spacing) ──
            if (state.pendingRequest.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(CARD_CORNER),
                    color = palette.surface,
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            AirDropLogoBadge(active = true, size = 34.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "收到隔空投送请求",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    color = palette.fgStrong,
                                )
                                Text(
                                    text = state.pendingRequest,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.fgMuted,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        AirDropController.declineIncoming(context)
                                        applyState(AirDropController.getStatus())
                                        busy = false
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(CARD_CORNER),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.red.copy(alpha = 0.14f),
                                    contentColor = palette.red,
                                ),
                                elevation = null,
                            ) {
                                Text("拒绝", fontWeight = FontWeight.SemiBold)
                            }
                            Button(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        AirDropController.acceptIncoming(context)
                                        applyState(AirDropController.getStatus())
                                        busy = false
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(CARD_CORNER),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.blue,
                                    contentColor = Color.White,
                                ),
                                elevation = null,
                            ) {
                                Text("接受", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(GROUP_GAP))
            }

            // ── Section 1: 隔空投送 ──
            IosSectionHeader("隔空投送")
            IosGroupCard {
                IosSwitchRow(
                    icon = Icons.Rounded.VerifiedUser,
                    iconBg = palette.blue,
                    title = "接收前先询问",
                    checked = askBeforeReceive,
                    enabled = !busy,
                    onCheckedChange = { ask ->
                        askBeforeReceive = ask
                        if (state.discoverable && state.moduleInstalled && state.rootAvailable) {
                            scope.launch {
                                busy = true
                                val target = if (ask) ReceiveMode.ASK else ReceiveMode.AUTO
                                applyState(AirDropController.setMode(target, context))
                                busy = false
                            }
                        }
                    },
                )
                IosDivider(startIndent = 56.dp)
                IosNavRow(
                    icon = Icons.Rounded.History,
                    iconBg = palette.blue,
                    title = "传输记录",
                    onClick = onOpenHistory,
                )
            }

            // ── Section 2: 体验与快捷方式 ──
            Spacer(Modifier.height(GROUP_GAP))
            IosSectionHeader("体验与快捷方式")
            IosGroupCard {
                IosSwitchRow(
                    icon = Icons.Rounded.MotionPhotosOn,
                    iconBg = palette.blue,
                    title = "实况照片自动互转",
                    checked = convertLivePhotos && sendLivePhotos,
                    onCheckedChange = { enabled ->
                        convertLivePhotos = enabled
                        sendLivePhotos = enabled
                        MotionPhotoConverter.setEnabled(context, enabled)
                        LivePhotoEncoder.setEnabled(context, enabled)
                    },
                )
                IosDivider(startIndent = 56.dp)
                IosSwitchRow(
                    icon = Icons.Rounded.WifiTethering,
                    iconBg = palette.blue,
                    title = "小米原生超级岛",
                    checked = islandEnabled && nativeIslandReady,
                    onCheckedChange = { enable ->
                        if (enable) {
                            if (!nativeIslandReady) {
                                AirDropIsland.openNativeIslandSettings(context)
                            } else {
                                islandEnabled = true
                                AirDropIsland.setIslandEnabled(context, true)
                                AirDropIsland.showNativePreview(context)
                            }
                        } else {
                            islandEnabled = false
                            AirDropIsland.setIslandEnabled(context, false)
                            AirDropIsland.hideReceive(context)
                            AirDropIsland.hideSend(context)
                        }
                    },
                )
                if (islandEnabled && nativeIslandReady) {
                    IosDivider(startIndent = 56.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(ROW_HEIGHT)
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IosIconSquare(Icons.Rounded.DarkMode, palette.blue)
                        Text(
                            text = "超级岛外观",
                            fontSize = 15.sp,
                            color = palette.fgStrong,
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.bg)
                                .padding(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            listOf(
                                AirDropIsland.IslandTheme.DARK to "深色",
                                AirDropIsland.IslandTheme.LIGHT to "浅色",
                            ).forEach { (themeOpt, label) ->
                                val selected = islandTheme == themeOpt
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) palette.blue else Color.Transparent)
                                        .clickable {
                                            if (islandTheme != themeOpt) {
                                                islandTheme = themeOpt
                                                AirDropIsland.setIslandTheme(context, themeOpt)
                                            }
                                            AirDropIsland.showNativePreview(context)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) Color.White else palette.fgMuted,
                                    )
                                }
                            }
                        }
                    }
                }
                IosDivider(startIndent = 56.dp)
                IosNavRow(
                    icon = Icons.AutoMirrored.Rounded.AddToHomeScreen,
                    iconBg = palette.blue,
                    title = "控制中心快捷磁贴",
                    onClick = onRequestAddTile,
                )
            }

            // ── Section 3: Wi-Fi 驱动 ──
            Spacer(Modifier.height(GROUP_GAP))
            IosSectionHeader("Wi-Fi 驱动")
            IosGroupCard {
                IosSwitchRow(
                    icon = Icons.Rounded.Memory,
                    iconBg = palette.blue,
                    title = "AWDL 增强驱动",
                    checked = state.driverLoaded,
                    enabled = !busy && state.rootAvailable && state.moduleInstalled,
                    onCheckedChange = { enable ->
                        if (enable) {
                            scope.launch {
                                busy = true
                                feedback = "正在加载增强驱动，Wi-Fi 将短暂重连…"
                                val s = AirDropController.loadDriver(context = context)
                                applyState(s)
                                feedback = if (s.driverLoaded) "已加载增强驱动" else s.lastError.ifBlank { "加载失败" }
                                busy = false
                            }
                        } else {
                            showRestoreStockConfirm = true
                        }
                    },
                )
            }

            // ── Section 4: 高级 ──
            Spacer(Modifier.height(GROUP_GAP))
            IosSectionHeader("高级")
            IosGroupCard {
                IosNavRow(
                    icon = Icons.Rounded.BugReport,
                    iconBg = palette.blue,
                    title = "调试信息",
                    onClick = { showDebugSheet = true },
                )
            }

            // ── Footer ──
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                TextButton(onClick = { showAboutSheet = true }) {
                    Text("关于 v1.0.0", color = palette.fgMuted, fontSize = 13.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showRestoreStockConfirm) {
        AlertDialog(
            onDismissRequest = { if (!busy) showRestoreStockConfirm = false },
            containerColor = palette.surface,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = "还原为官方原始 Wi-Fi 驱动？",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.fgStrong,
                )
            },
            text = {
                Text(
                    text = "将停止隔空投送、卸载内存中的 AWDL 驱动并重新加载小米官方原版驱动，同时关闭开机自动加载。期间 Wi-Fi 会短暂重连约 5 秒。",
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = palette.fgMuted,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        showRestoreStockConfirm = false
                        scope.launch {
                            busy = true
                            feedback = "正在还原官方原始驱动…"
                            val s = AirDropController.restoreStockDriver(context)
                            applyState(s)
                            feedback = if (!s.driverLoaded) "已还原为官方原始驱动" else s.lastError.ifBlank { "还原失败" }
                            busy = false
                        }
                    },
                ) {
                    Text("立即还原", color = palette.red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showRestoreStockConfirm = false }) {
                    Text("取消", color = palette.blue)
                }
            },
        )
    }

    if (showDebugSheet) {
        DebugBottomSheet(
            state = state,
            onDismiss = { showDebugSheet = false },
        )
    }

    if (showAboutSheet) {
        AboutBottomSheet(onDismiss = { showAboutSheet = false })
    }

    if (showOnboardingTip) {
        AlertDialog(
            onDismissRequest = {
                context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_ONBOARDING_SHOWN, true).apply()
                showOnboardingTip = false
            },
            containerColor = palette.surface,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = "使用提示",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.fgStrong,
                )
            },
            text = {
                Text(
                    text = "平时无需打开本应用，直接从控制中心快捷开关启停、在系统相册点「分享 → 隔空投送」即可发送；照片与实况照片会自动直存「相册 · AirDrop」。",
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    color = palette.fgMuted,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
                            .edit().putBoolean(KEY_ONBOARDING_SHOWN, true).apply()
                        showOnboardingTip = false
                    },
                ) {
                    Text("开始使用", color = palette.blue, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutBottomSheet(onDismiss: () -> Unit) {
    val palette = LocalOrbPalette.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AirDropLogoBadge(active = true, size = 44.dp)
                Column {
                    Text("隔空投送 · 小米 15 Pro 定制版", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = palette.fgStrong)
                    Text("v1.0.0", style = MaterialTheme.typography.bodySmall, color = palette.fgMuted)
                }
            }
            AboutBlock(
                title = "本机硬件与内核适配",
                body = "机型：Xiaomi 15 Pro (haotian)\n系统：HyperOS 4 (OS4.0.100.1.XEQCNXM)\n内核：GKI 6.6.118-android15-8-4k\n驱动：qca_cld3_peach_v2 (5.2.1.119O · 13/13 ABI PASS)\n修改方式：纯内存热加载，支持一键还原官方原版驱动",
            )
            AboutBlock(
                title = "开源致谢与来源",
                body = "• 原作者：Th0rgal/qualcomm-airdrop (MIT / GPL-2.0)\n• 小米 15 (dada) 移植：DarkXonline/qualcomm-airdrop\n• 底层协议：seemoo-lab/owl & t4t5/omdrop-owl",
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebugBottomSheet(
    state: AirDropState,
    onDismiss: () -> Unit,
) {
    val palette = LocalOrbPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bleDevices by AirDropBleScanner.devices.collectAsState()
    var logsText by remember { mutableStateOf("") }
    var scannedPeers by remember { mutableStateOf<List<AirDropPeer>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        AirDropBleScanner.start(context)
        onDispose { AirDropBleScanner.stop() }
    }

    LaunchedEffect(Unit) {
        logsText = AirDropController.readLogs()
    }

    val sortedPeers = remember(state.peers, scannedPeers) {
        val merged = linkedMapOf<String, AirDropPeer>()
        scannedPeers.forEach { merged[it.mac ?: it.id] = it }
        state.peers.forEach { p ->
            val key = p.mac ?: p.id
            val ex = merged[key]
            merged[key] = if (ex == null) p else ex.copy(
                name = ex.name.ifBlank { p.name },
                rssi = p.rssi ?: ex.rssi,
            )
        }
        merged.values.sortedByDescending { it.rssi ?: Int.MIN_VALUE }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 6.dp)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("调试信息", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = palette.fgStrong)
                TextButton(
                    enabled = !scanning,
                    onClick = {
                        scope.launch {
                            scanning = true
                            val (found, _) = AirDropController.browse(4)
                            scannedPeers = found
                            logsText = AirDropController.readLogs()
                            scanning = false
                        }
                    },
                ) {
                    Text(if (scanning) "扫描中…" else "刷新", color = palette.blue, fontWeight = FontWeight.Medium)
                }
            }

            val islandDiag = remember(state) {
                val canFocus = AirDropIsland.canShowFocus(context)
                val canPromoted = AirDropIsland.canPostPromoted(context)
                val proto = AirDropIsland.focusProtocol(context)
                val prop = AirDropIsland.islandFeature()
                "canShowFocus=$canFocus\ncanPostPromoted=$canPromoted\nfocusProtocol=v$proto\nislandFeature=$prop"
            }
            AboutBlock(title = "原生超级岛状态", body = islandDiag)

            if (state.awdlStatus.isNotBlank()) {
                AboutBlock(title = "驱动状态 (awdl_status)", body = state.awdlStatus)
            }

            val peerLines = if (sortedPeers.isEmpty()) {
                "无活跃 AWDL 节点"
            } else {
                sortedPeers.joinToString("\n") { p ->
                    val rssiTxt = p.rssi?.let { "${it} dBm" } ?: "N/A"
                    val nameTxt = p.name.ifBlank { "(未解析)" }
                    "$rssiTxt  ${p.mac ?: p.id}  $nameTxt"
                }
            }
            AboutBlock(title = "附近 AWDL 节点（按信号从强到弱）", body = peerLines)

            val bleLines = if (bleDevices.isEmpty()) {
                "无附近 Apple BLE 广播"
            } else {
                bleDevices.sortedByDescending { it.rssi }.joinToString("\n") { d ->
                    "${d.proximityLabel} ${d.rssi} dBm  ${d.kind.name}  active=${d.isAirDropActive}"
                }
            }
            AboutBlock(title = "BLE 嗅探（前五）", body = bleLines)

            Text("运行与驱动日志", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.fgStrong)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp, max = 300.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.bg)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = logsText.ifBlank { "暂无日志" },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = palette.fgMuted,
                )
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun AboutBlock(title: String, body: String) {
    val palette = LocalOrbPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.bg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = palette.fgStrong)
        Text(
            text = body,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            color = palette.fgMuted,
            fontFamily = FontFamily.Monospace,
        )
    }
}

/** Crisp Apple AirDrop concentric radar emblem drawn cleanly via Canvas. */
@Composable
fun AirDropLogoBadge(active: Boolean, size: Dp = 44.dp) {
    val palette = LocalOrbPalette.current
    val bgColor = if (active) palette.blue else palette.surfaceHover
    val fgColor = if (active) Color.White else palette.fgMuted
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size * 0.68f)) {
            val strokeW = this.size.minDimension * 0.105f
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val radii = listOf(0.46f, 0.31f, 0.16f)
            radii.forEach { frac ->
                val r = this.size.minDimension * frac
                drawArc(
                    color = fgColor,
                    startAngle = 140f,
                    sweepAngle = 260f,
                    useCenter = false,
                    topLeft = Offset(cx - r, cy - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = strokeW, cap = StrokeCap.Round),
                )
            }
            drawCircle(color = fgColor, radius = strokeW * 0.65f, center = Offset(cx, cy))
        }
    }
}

@Composable
private fun IosSectionHeader(text: String) {
    val palette = LocalOrbPalette.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = palette.fgMuted,
        modifier = Modifier.padding(start = 12.dp, bottom = 6.dp),
    )
}

@Composable
private fun IosGroupCard(content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalOrbPalette.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CARD_CORNER),
        color = palette.surface,
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun IosDivider(startIndent: Dp = 16.dp) {
    val palette = LocalOrbPalette.current
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent),
        thickness = 0.5.dp,
        color = palette.border.copy(alpha = if (palette.isDark) 0.7f else 0.55f),
    )
}

@Composable
private fun IosIconSquare(icon: ImageVector, bg: Color) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun IosSwitchRow(
    icon: ImageVector,
    iconBg: Color,
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalOrbPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosIconSquare(icon, iconBg)
        Text(
            text = title,
            fontSize = 15.sp,
            color = palette.fgStrong,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = palette.blue,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = palette.surfaceHover,
                uncheckedBorderColor = Color.Transparent,
                checkedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun IosNavRow(
    icon: ImageVector,
    iconBg: Color,
    title: String,
    titleColor: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val palette = LocalOrbPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IosIconSquare(icon, iconBg)
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = if (titleColor != null) FontWeight.Medium else FontWeight.Normal,
            color = titleColor ?: palette.fgStrong,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = palette.fgSubtle,
            modifier = Modifier.size(18.dp),
        )
    }
}
