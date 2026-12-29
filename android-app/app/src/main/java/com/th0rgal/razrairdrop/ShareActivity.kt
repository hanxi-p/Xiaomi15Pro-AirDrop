package com.th0rgal.razrairdrop

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size as AndroidSize
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.TabletMac
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.th0rgal.razrairdrop.ui.theme.LocalOrbPalette
import com.th0rgal.razrairdrop.ui.theme.OrbPalette
import com.th0rgal.razrairdrop.ui.theme.RazrAirDropTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private sealed interface SharePayload {
    data class Files(
        val uris: List<Uri>,
        val displayNames: List<String>,
        val totalBytes: Long,
        val mimeHint: String,
    ) : SharePayload

    data class Link(val url: String) : SharePayload
    data object Empty : SharePayload
}

private enum class PeerTransferPhase { IDLE, WAITING, SENDING, SENT, FAILED }

private data class PeerTransferUi(
    val phase: PeerTransferPhase = PeerTransferPhase.IDLE,
    val progress: Int = -1,
    val reason: String = "",
)

class ShareActivity : ComponentActivity() {

    private var stagingDir: File? = null
    private var transferHandedOff = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AirDropController.attach(applicationContext)
        HistoryStore.load(applicationContext)

        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        val demoUi = intent?.getBooleanExtra("demo_ui", false) == true
        val demoRadar = intent?.getBooleanExtra("demo_radar", false) == true
        val payload = extractPayload(intent)
        if (!demoUi && !demoRadar) {
            AirDropBleWake.pulseShareWake(this)
            AirDropBleScanner.start(this)
            AirDropController.readCachedState(Long.MAX_VALUE)?.let { state ->
                AirDropBleWake.setDiscoverableActive(this, state.discoverable)
            }
        }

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
                ShareSheetScreen(
                    payload = payload,
                    demoUi = demoUi,
                    demoRadar = demoRadar,
                    stageFiles = { uris -> stageContentUris(uris) },
                    onHandOffToService = { peer, filePaths, url, convertMotionPhotos ->
                        transferHandedOff = true
                        val dir = stagingDir
                        stagingDir = null
                        if (filePaths != null) {
                            AirDropTransferService.startSend(
                                this,
                                peer,
                                filePaths,
                                dir,
                                convertMotionPhotos = convertMotionPhotos,
                            )
                        } else if (url != null) {
                            AirDropTransferService.startSendUrl(this, peer, url, dir)
                        }
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        AirDropBleScanner.stop()
        AirDropController.readCachedState(Long.MAX_VALUE)?.let { state ->
            AirDropBleWake.setDiscoverableActive(this, state.discoverable)
        }
        if (!transferHandedOff) {
            AirDropBleWake.setShareActive(this, false)
            val dirToClean = stagingDir
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { dirToClean?.deleteRecursively() }
                AirDropController.releaseRadio()
            }
        }
    }

    private fun extractPayload(intent: Intent?): SharePayload {
        if (intent == null) return SharePayload.Empty
        val intentMime = intent.type.orEmpty()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val streamUri = getParcelableUri(intent, Intent.EXTRA_STREAM)
                if (streamUri != null) {
                    val name = queryDisplayName(streamUri)
                    val bytes = queryFileSize(streamUri)
                    val mime = contentResolver.getType(streamUri).orEmpty().ifBlank { intentMime }
                    SharePayload.Files(listOf(streamUri), listOf(name), bytes, mime)
                } else {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                    if (text.startsWith("http://") || text.startsWith("https://")) {
                        SharePayload.Link(text)
                    } else if (text.isNotBlank()) {
                        val dir = File(cacheDir, "share-${System.currentTimeMillis()}").apply { mkdirs() }
                        stagingDir = dir
                        val txtFile = File(dir, "shared-note.txt").apply { writeText(text) }
                        SharePayload.Files(
                            listOf(Uri.fromFile(txtFile)),
                            listOf("shared-note.txt"),
                            txtFile.length(),
                            "text/plain",
                        )
                    } else {
                        SharePayload.Empty
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = getParcelableUriList(intent, Intent.EXTRA_STREAM)
                if (uris.isNotEmpty()) {
                    val names = uris.map { queryDisplayName(it) }
                    val total = uris.sumOf { queryFileSize(it) }
                    val mime = contentResolver.getType(uris.first()).orEmpty().ifBlank { intentMime }
                    SharePayload.Files(uris, names, total, mime)
                } else {
                    SharePayload.Empty
                }
            }
            else -> SharePayload.Empty
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUri(intent: Intent, key: String): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }

    @Suppress("DEPRECATION")
    private fun getParcelableUriList(intent: Intent, key: String): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(key).orEmpty()
        }

    private fun queryDisplayName(uri: Uri): String {
        if (uri.scheme == "file") {
            return uri.lastPathSegment ?: "file"
        }
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "shared-file" } ?: "shared-file"
    }

    private fun queryFileSize(uri: Uri): Long {
        if (uri.scheme == "file" && uri.path != null) {
            return runCatching { File(uri.path!!).length() }.getOrDefault(0L)
        }
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx)
                }
            }
        }
        return 0L
    }

    private suspend fun stageContentUris(uris: List<Uri>): List<String> = withContext(Dispatchers.IO) {
        val dir = File(cacheDir, "airdrop-stage-${System.currentTimeMillis()}").apply { mkdirs() }
        stagingDir = dir
        val usedNames = hashSetOf<String>()
        buildList {
            for (uri in uris) {
                if (uri.scheme == "file" && uri.path != null) {
                    add(uri.path!!)
                    continue
                }
                val rawName = queryDisplayName(uri)
                    .replace(Regex("[/\\\\\u0000]"), "_")
                    .ifBlank { "file" }
                var safeName = rawName
                var n = 2
                while (!usedNames.add(safeName)) {
                    val dot = rawName.lastIndexOf('.')
                    safeName = if (dot > 0) {
                        "${rawName.substring(0, dot)}_$n${rawName.substring(dot)}"
                    } else {
                        "${rawName}_$n"
                    }
                    n++
                }
                val outFile = File(dir, safeName)
                contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                if (outFile.exists()) {
                    add(outFile.absolutePath)
                }
            }
        }
    }
}

@Composable
private fun ShareSheetScreen(
    payload: SharePayload,
    demoUi: Boolean,
    demoRadar: Boolean,
    stageFiles: suspend (List<Uri>) -> List<String>,
    onHandOffToService: (peer: AirDropPeer, filePaths: List<String>?, url: String?, convertMotionPhotos: Boolean?) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalOrbPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var visible by remember { mutableStateOf(false) }
    var thumbnail by remember { mutableStateOf<ImageBitmap?>(null) }
    var peers by remember { mutableStateOf<List<AirDropPeer>>(emptyList()) }
    var scanning by remember { mutableStateOf(true) }
    var motionPhotoCount by remember { mutableIntStateOf(0) }
    var sendAsLivePhoto by remember { mutableStateOf(LivePhotoEncoder.isEnabled(context)) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var scanTrigger by remember { mutableIntStateOf(0) }

    var activePeerId by remember { mutableStateOf<String?>(null) }
    var activeStartMs by remember { mutableStateOf(0L) }
    var localPhaseOverride by remember { mutableStateOf<Map<String, PeerTransferUi>>(emptyMap()) }
    val historyEntries by HistoryStore.entries.collectAsState()
    val bleDevices by AirDropBleScanner.devices.collectAsState()

    val demoPeerMap = remember {
        mapOf(
            "demo-iphone" to PeerTransferUi(PeerTransferPhase.IDLE),
            "demo-ipad" to PeerTransferUi(PeerTransferPhase.WAITING),
            "demo-mac" to PeerTransferUi(PeerTransferPhase.SENDING, progress = 64),
            "demo-pro" to PeerTransferUi(PeerTransferPhase.SENT, progress = 100),
        )
    }

    fun scanPeers() {
        scanError = null
        scanning = true
        AirDropBleWake.pulseShareWake(context)
        scanTrigger++
    }

    // Continuous radar discovery loop: keeps probing every ~4s until a transfer starts or sheet closes.
    LaunchedEffect(payload, activePeerId, scanTrigger) {
        if (demoUi || demoRadar || payload is SharePayload.Empty || activePeerId != null) {
            return@LaunchedEffect
        }
        scanning = true
        scanError = null
        val state = AirDropController.ensureRadio()
        AirDropBleWake.setDiscoverableActive(context, state.discoverable)
        if (!state.moduleInstalled || !state.rootAvailable) {
            scanError = state.lastError.ifBlank { "隔空投送后台不可用" }
            scanning = false
            return@LaunchedEffect
        }
        val sticky = linkedMapOf<String, Pair<AirDropPeer, Long>>()
        while (true) {
            val (found, err) = AirDropController.browse(4)
            val now = System.currentTimeMillis()
            for (p in found) {
                val key = p.mac?.lowercase() ?: p.id
                val prev = sticky[key]?.first
                val merged = if (prev != null) {
                    val bestName = when {
                        p.hasResolvedName -> p.name
                        prev.hasResolvedName -> prev.name
                        else -> p.name.ifBlank { prev.name }
                    }
                    p.copy(
                        name = bestName,
                        rssi = p.rssi ?: prev.rssi,
                        discoveredViaAirDrop = p.discoveredViaAirDrop || prev.discoveredViaAirDrop,
                        kind = inferDeviceKind(bestName),
                    )
                } else {
                    p
                }
                sticky[key] = merged to now
            }
            val fresh = sticky.entries
                .filter { now - it.value.second <= 15_000L }
                .also { keep ->
                    val keepKeys = keep.map { it.key }.toSet()
                    sticky.keys.retainAll(keepKeys)
                }
                .map { it.value.first }
            val resolved = fresh.filter { it.discoveredViaAirDrop || it.hasResolvedName }
            val displayPool = if (resolved.isNotEmpty()) resolved else fresh
            val sorted = displayPool.sortedWith(
                compareByDescending<AirDropPeer> { it.rssi ?: Int.MIN_VALUE }
                    .thenByDescending { it.discoveredViaAirDrop }
                    .thenByDescending { it.hasResolvedName },
            )
            peers = sorted
            if (err != null && sorted.isEmpty()) {
                scanError = err
            } else if (sorted.isNotEmpty()) {
                scanError = null
            }
            scanning = sorted.isEmpty()
            delay(600L)
        }
    }

    // Load preview thumbnail off the main thread
    LaunchedEffect(payload) {
        if (payload is SharePayload.Files && payload.uris.isNotEmpty()) {
            val first = payload.uris.first()
            val mime = payload.mimeHint
            val firstName = payload.displayNames.firstOrNull().orEmpty()
            val bmp = withContext(Dispatchers.IO) {
                loadPreviewThumbnail(context, first, mime, firstName)
            }
            thumbnail = bmp?.asImageBitmap()
        }
    }

    LaunchedEffect(Unit) {
        visible = true
        when {
            demoUi -> {
                scanning = false
                peers = listOf(
                    AirDropPeer("demo-iphone", "Mimosa 的 iPhone", "0e:cd:37:ca:50:d8", -45, true, DeviceKind.PHONE),
                    AirDropPeer("demo-ipad", "iPad Pro", "0e:cd:37:ca:50:d9", -50, true, DeviceKind.TABLET),
                    AirDropPeer("demo-mac", "MacBook Pro", "0e:cd:37:ca:50:da", -48, true, DeviceKind.LAPTOP),
                    AirDropPeer("demo-pro", "工作室 Mac", "0e:cd:37:ca:50:db", -52, true, DeviceKind.LAPTOP),
                )
                localPhaseOverride = demoPeerMap
            }
            demoRadar -> {
                scanning = true
                peers = emptyList()
            }
            payload is SharePayload.Empty -> {
                scanning = false
                scanError = "没有可分享的内容"
            }
            else -> {
                if (payload is SharePayload.Files) {
                    launch(Dispatchers.IO) {
                        val count = LivePhotoEncoder.countMotionPhotos(context, payload.uris)
                        withContext(Dispatchers.Main) { motionPhotoCount = count }
                    }
                }
            }
        }
    }

    // Derive live transfer ring state from HistoryStore for the active peer
    val liveActiveEntry = remember(historyEntries, activePeerId, activeStartMs) {
        if (activePeerId == null) null
        else historyEntries.firstOrNull { !it.incoming && it.time >= activeStartMs - 1_500L }
    }

    val activeUi = remember(liveActiveEntry, activePeerId) {
        val entry = liveActiveEntry ?: return@remember null
        when (entry.status) {
            HistoryEntry.Status.ACTIVE -> {
                when {
                    entry.progress in 0..100 -> PeerTransferUi(PeerTransferPhase.SENDING, progress = entry.progress)
                    entry.detail.contains("接受") || entry.detail.contains("查找") || entry.detail.contains("等待") ->
                        PeerTransferUi(PeerTransferPhase.WAITING)
                    else -> PeerTransferUi(PeerTransferPhase.SENDING, progress = -1)
                }
            }
            HistoryEntry.Status.DONE -> PeerTransferUi(PeerTransferPhase.SENT, progress = 100)
            HistoryEntry.Status.FAILED -> PeerTransferUi(
                PeerTransferPhase.FAILED,
                reason = shortFailReason(entry.detail),
            )
            HistoryEntry.Status.CANCELLED -> PeerTransferUi(PeerTransferPhase.IDLE)
        }
    }

    LaunchedEffect(activeUi?.phase) {
        if (!demoUi && activeUi?.phase == PeerTransferPhase.SENT) {
            delay(1_400L)
            onDismiss()
        } else if (!demoUi && activeUi?.phase == PeerTransferPhase.IDLE && activePeerId != null && liveActiveEntry?.status == HistoryEntry.Status.CANCELLED) {
            activePeerId = null
        }
    }

    val (headerTitle, headerSubtitle) = remember(payload) { formatPayloadHeader(payload) }
    val sheetBg = if (palette.isDark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)
    val cardBg = if (palette.isDark) Color(0xFF2C2C2E) else Color.White
    val rimColor = if (palette.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f)
    val hasActiveTransfer = activePeerId != null && activeUi?.phase in setOf(PeerTransferPhase.WAITING, PeerTransferPhase.SENDING)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                initialOffsetY = { it / 2 },
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            ) + fadeIn(tween(180)),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .border(
                        width = 0.5.dp,
                        color = rimColor,
                        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                    ),
                shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                color = sheetBg,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(top = 9.dp, bottom = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // iOS 18 sheet grabber
                    Box(
                        modifier = Modifier
                            .size(width = 36.dp, height = 5.dp)
                            .clip(CircleShape)
                            .background(if (palette.isDark) Color(0xFF48484A) else Color(0xFFC7C7CC)),
                    )

                    Spacer(Modifier.height(14.dp))

                    // Header bar: thumbnail + smart title/subtitle + optional Live capsule + circular close
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PayloadThumbnailTile(
                            payload = payload,
                            thumbnail = thumbnail,
                            palette = palette,
                        )

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = headerTitle,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.fgStrong,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = headerSubtitle,
                                fontSize = 13.sp,
                                color = palette.fgMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (motionPhotoCount > 0) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(
                                        if (sendAsLivePhoto) palette.blue.copy(alpha = 0.14f)
                                        else palette.surfaceHover,
                                    )
                                    .clickable { sendAsLivePhoto = !sendAsLivePhoto }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MotionPhotosOn,
                                    contentDescription = null,
                                    tint = if (sendAsLivePhoto) palette.blue else palette.fgMuted,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = if (sendAsLivePhoto) "实况 · 开" else "实况 · 关",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (sendAsLivePhoto) palette.blue else palette.fgMuted,
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (palette.isDark) Color(0xFF3A3A3C) else Color(0xFFE3E3E8))
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭",
                                tint = palette.fgMuted,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = if (palette.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f),
                    )
                    Spacer(Modifier.height(14.dp))

                    // Section header: subtle label + inline refresh
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "隔空投送",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.fgMuted,
                        )
                        if (scanning && peers.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.6.dp,
                                    color = palette.blue,
                                )
                                Text(
                                    text = "查找中",
                                    fontSize = 13.sp,
                                    color = palette.fgMuted,
                                )
                            }
                        } else if (!demoUi && payload !is SharePayload.Empty && !scanning && !hasActiveTransfer) {
                            Text(
                                text = "刷新",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.blue,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { scanPeers() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Main AirDrop Stage
                    when {
                        scanning && peers.isEmpty() -> {
                            AppleRadarCard(
                                cardBg = cardBg,
                                palette = palette,
                                title = if (bleDevices.any { it.isAirDropActive }) {
                                    "发现附近 Apple 设备，正在获取名称…"
                                } else {
                                    "正在查找附近的设备…"
                                },
                                subtitle = "请确保对方已开启「隔空投送 → 所有人」",
                            )
                        }
                        peers.isEmpty() -> {
                            AppleEmptyCard(
                                cardBg = cardBg,
                                palette = palette,
                                title = scanError ?: "附近未找到设备",
                                subtitle = "请确认对方屏幕点亮且设为「所有人 10 分钟」",
                                showRetry = payload !is SharePayload.Empty,
                                onRetry = { scanPeers() },
                            )
                        }
                        else -> {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                shape = RoundedCornerShape(22.dp),
                                color = cardBg,
                            ) {
                                val tileContent: @Composable (AirDropPeer) -> Unit = { peer ->
                                    val ui = when {
                                        demoUi -> localPhaseOverride[peer.id] ?: PeerTransferUi()
                                        peer.id == activePeerId && activeUi != null -> activeUi
                                        else -> localPhaseOverride[peer.id] ?: PeerTransferUi()
                                    }
                                    val otherBusy = !demoUi &&
                                        activePeerId != null &&
                                        activePeerId != peer.id &&
                                        activeUi?.phase in setOf(PeerTransferPhase.WAITING, PeerTransferPhase.SENDING)

                                    AppleAirDropPeerTile(
                                        peer = peer,
                                        ui = ui,
                                        dimmed = otherBusy,
                                        palette = palette,
                                        onClick = {
                                            if (demoUi || otherBusy || payload is SharePayload.Empty) return@AppleAirDropPeerTile
                                            if (ui.phase == PeerTransferPhase.WAITING || ui.phase == PeerTransferPhase.SENDING) {
                                                AirDropTransferService.requestCancel(context)
                                                activePeerId = null
                                                localPhaseOverride = localPhaseOverride - peer.id
                                            } else if (ui.phase == PeerTransferPhase.IDLE || ui.phase == PeerTransferPhase.FAILED) {
                                                activePeerId = peer.id
                                                activeStartMs = System.currentTimeMillis()
                                                localPhaseOverride = localPhaseOverride + (peer.id to PeerTransferUi(PeerTransferPhase.WAITING))
                                                scope.launch {
                                                    val filePaths: List<String>?
                                                    val url: String?
                                                    when (payload) {
                                                        is SharePayload.Files -> {
                                                            filePaths = stageFiles(payload.uris)
                                                            url = null
                                                        }
                                                        is SharePayload.Link -> {
                                                            filePaths = null
                                                            url = payload.url
                                                        }
                                                        SharePayload.Empty -> {
                                                            filePaths = null
                                                            url = null
                                                        }
                                                    }
                                                    val liveOverride = if (motionPhotoCount > 0) sendAsLivePhoto else null
                                                    onHandOffToService(peer, filePaths, url, liveOverride)
                                                }
                                            }
                                        },
                                    )
                                }

                                if (peers.size <= 3) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 24.dp),
                                        horizontalArrangement = Arrangement.SpaceEvenly,
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        peers.forEach { tileContent(it) }
                                    }
                                } else {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 24.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        items(peers, key = { it.id }) { tileContent(it) }
                                    }
                                }
                            }
                        }
                    }

                    if (hasActiveTransfer) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "关闭此窗口仍会在后台继续传输",
                            fontSize = 12.sp,
                            color = palette.fgSubtle,
                            textAlign = TextAlign.Center,
                        )
                    } else if (peers.isNotEmpty() && !demoUi) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "轻点头像即可开始发送",
                            fontSize = 12.sp,
                            color = palette.fgSubtle,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PayloadThumbnailTile(
    payload: SharePayload,
    thumbnail: ImageBitmap?,
    palette: OrbPalette,
) {
    val count = (payload as? SharePayload.Files)?.uris?.size ?: 0
    val tileShape = RoundedCornerShape(12.dp)
    Box(modifier = Modifier.size(48.dp)) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(tileShape)
                    .border(0.5.dp, Color.Black.copy(alpha = 0.08f), tileShape),
            )
        } else {
            val icon = when (payload) {
                is SharePayload.Link -> Icons.Rounded.Link
                is SharePayload.Files -> when {
                    payload.mimeHint.startsWith("image/") -> Icons.Rounded.Photo
                    payload.mimeHint.startsWith("video/") -> Icons.Rounded.Videocam
                    else -> Icons.Rounded.Description
                }
                SharePayload.Empty -> Icons.Rounded.Description
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(tileShape)
                    .background(palette.blue.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = palette.blue, modifier = Modifier.size(24.dp))
            }
        }

        if (count > 1) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "+${count - 1}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun AppleRadarCard(
    cardBg: Color,
    palette: OrbPalette,
    title: String,
    subtitle: String,
) {
    val infinite = rememberInfiniteTransition(label = "appleRadar")
    val p0 by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "r0",
    )
    val p1 = (p0 + 0.33f) % 1f
    val p2 = (p0 + 0.66f) % 1f

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.size(132.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val maxR = size.minDimension / 2f
                    val minR = 28.dp.toPx()
                    listOf(p0, p1, p2).forEach { phase ->
                        val r = minR + (maxR - minR) * phase
                        val alpha = (1f - phase) * (1f - phase) * 0.42f
                        drawCircle(
                            color = palette.blue.copy(alpha = alpha),
                            radius = r,
                            center = center,
                            style = Stroke(width = 1.8.dp.toPx()),
                        )
                    }
                }
                AirDropLogoBadge(active = true, size = 58.dp)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.fgStrong,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = palette.fgMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AppleEmptyCard(
    cardBg: Color,
    palette: OrbPalette,
    title: String,
    subtitle: String,
    showRetry: Boolean,
    onRetry: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(modifier = Modifier.alpha(0.38f)) {
                AirDropLogoBadge(active = false, size = 52.dp)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.fgStrong,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = palette.fgMuted,
                textAlign = TextAlign.Center,
            )
            if (showRetry) {
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.blue.copy(alpha = 0.14f))
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "重新查找",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.blue,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleAirDropPeerTile(
    peer: AirDropPeer,
    ui: PeerTransferUi,
    dimmed: Boolean,
    palette: OrbPalette,
    onClick: () -> Unit,
) {
    val avatarSize = 74.dp
    val ringBox = 84.dp

    val animatedProgress by animateFloatAsState(
        targetValue = if (ui.progress in 0..100) ui.progress / 100f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "peerProg",
    )
    val tileScale by animateFloatAsState(
        targetValue = if (ui.phase == PeerTransferPhase.SENDING || ui.phase == PeerTransferPhase.WAITING) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium),
        label = "tileScale",
    )

    val infinite = rememberInfiniteTransition(label = "peerRing")
    val waitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "waitAngle",
    )

    val avatarBrush = if (palette.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF48484A), Color(0xFF2C2C2E)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEAF0F7), Color(0xFFD5DFEC)))
    }
    val iconTint = if (palette.isDark) Color(0xFFE5E5EA) else Color(0xFF4A5568)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(92.dp)
            .alpha(if (dimmed) 0.4f else 1f)
            .scale(tileScale)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = !dimmed,
                onClick = onClick,
            ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(ringBox),
        ) {
            // Radial Apple progress ring
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeW = 3.5.dp.toPx()
                val diameter = size.minDimension - strokeW
                val tl = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
                val arcSize = Size(diameter, diameter)
                val stroke = Stroke(width = strokeW, cap = StrokeCap.Round)

                when (ui.phase) {
                    PeerTransferPhase.IDLE -> Unit
                    PeerTransferPhase.WAITING -> {
                        drawArc(
                            color = palette.blue.copy(alpha = 0.16f),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = tl,
                            size = arcSize,
                            style = stroke,
                        )
                        drawArc(
                            color = palette.blue.copy(alpha = 0.72f),
                            startAngle = waitAngle,
                            sweepAngle = 95f,
                            useCenter = false,
                            topLeft = tl,
                            size = arcSize,
                            style = stroke,
                        )
                    }
                    PeerTransferPhase.SENDING -> {
                        drawArc(
                            color = palette.border.copy(alpha = 0.45f),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = tl,
                            size = arcSize,
                            style = stroke,
                        )
                        if (ui.progress in 0..100) {
                            drawArc(
                                color = palette.blue,
                                startAngle = -90f,
                                sweepAngle = (animatedProgress * 360f).coerceAtLeast(6f),
                                useCenter = false,
                                topLeft = tl,
                                size = arcSize,
                                style = stroke,
                            )
                        } else {
                            drawArc(
                                color = palette.blue,
                                startAngle = waitAngle,
                                sweepAngle = 140f,
                                useCenter = false,
                                topLeft = tl,
                                size = arcSize,
                                style = stroke,
                            )
                        }
                    }
                    PeerTransferPhase.SENT -> {
                        drawArc(
                            color = palette.green,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = tl,
                            size = arcSize,
                            style = stroke,
                        )
                    }
                    PeerTransferPhase.FAILED -> {
                        drawArc(
                            color = palette.red,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = tl,
                            size = arcSize,
                            style = stroke,
                        )
                    }
                }
            }

            // Circular metallic Apple avatar
            Box(
                modifier = Modifier
                    .size(avatarSize)
                    .clip(CircleShape)
                    .background(avatarBrush),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = peer.kind.toAppleIcon(),
                    contentDescription = peer.displayTitle,
                    tint = iconTint,
                    modifier = Modifier.size(34.dp),
                )

                if (ui.phase == PeerTransferPhase.SENT) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.green.copy(alpha = 0.86f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "已发送",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(7.dp))

        Text(
            text = peer.displayTitle,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = palette.fgStrong,
            maxLines = 2,
            lineHeight = 16.sp,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(2.dp))

        val (caption, captionColor) = when (ui.phase) {
            PeerTransferPhase.IDLE -> deviceKindLabel(peer.kind) to palette.fgMuted
            PeerTransferPhase.WAITING -> "等待中…" to palette.fgMuted
            PeerTransferPhase.SENDING -> if (ui.progress in 0..100) {
                "正在发送 ${ui.progress}%" to palette.blue
            } else {
                "正在发送…" to palette.blue
            }
            PeerTransferPhase.SENT -> "已发送" to palette.green
            PeerTransferPhase.FAILED -> ui.reason.ifBlank { "发送失败" } to palette.red
        }
        Text(
            text = caption,
            fontSize = 11.5.sp,
            fontWeight = if (ui.phase == PeerTransferPhase.IDLE) FontWeight.Normal else FontWeight.Medium,
            color = captionColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private fun deviceKindLabel(kind: DeviceKind): String = when (kind) {
    DeviceKind.PHONE -> "iPhone"
    DeviceKind.LAPTOP -> "Mac"
    DeviceKind.TABLET -> "iPad"
    DeviceKind.OTHER -> "Apple 设备"
}

private fun DeviceKind.toAppleIcon(): ImageVector = when (this) {
    DeviceKind.PHONE -> Icons.Rounded.Smartphone
    DeviceKind.LAPTOP -> Icons.Rounded.LaptopMac
    DeviceKind.TABLET -> Icons.Rounded.TabletMac
    DeviceKind.OTHER -> Icons.Rounded.Devices
}

private fun shortFailReason(raw: String): String {
    val l = raw.lowercase(Locale.ROOT)
    return when {
        l.contains("declined") || l.contains("rejected") || l.contains("拒绝") -> "已拒绝"
        l.contains("timeout") || l.contains("timed out") || l.contains("超时") -> "连接超时"
        l.contains("cancel") || l.contains("取消") -> "已取消"
        else -> "发送失败"
    }
}

private fun formatPayloadHeader(payload: SharePayload): Pair<String, String> = when (payload) {
    is SharePayload.Link -> {
        val host = runCatching { Uri.parse(payload.url).host }.getOrNull().orEmpty()
        "链接" to host.ifBlank { payload.url }
    }
    is SharePayload.Files -> {
        val count = payload.uris.size
        val first = payload.displayNames.firstOrNull().orEmpty()
        val mime = payload.mimeHint.lowercase(Locale.ROOT)
        val ext = first.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val isImg = mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "dng")
        val isVid = mime.startsWith("video/") || ext in setOf("mp4", "mov", "m4v", "mkv", "webm")
        val title = when {
            isImg && count > 1 -> "$count 张照片"
            isImg -> "照片"
            isVid && count > 1 -> "$count 个视频"
            isVid -> "视频"
            count > 1 -> "$count 个项目"
            else -> first.ifBlank { "文件" }
        }
        val sizeStr = if (payload.totalBytes > 0L) formatShortBytes(payload.totalBytes) else ""
        val sub = when {
            title == first -> sizeStr.ifBlank { "准备隔空投送" }
            first.isNotBlank() && sizeStr.isNotBlank() -> "$first · $sizeStr"
            first.isNotBlank() -> first
            else -> sizeStr.ifBlank { "准备隔空投送" }
        }
        title to sub
    }
    SharePayload.Empty -> "隔空投送" to "无内容"
}

private fun formatShortBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
    else -> "$bytes B"
}

@Suppress("DEPRECATION")
private fun loadPreviewThumbnail(
    context: android.content.Context,
    uri: Uri,
    mime: String,
    fileName: String,
): Bitmap? = runCatching {
    val lowerMime = mime.lowercase(Locale.ROOT)
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val isImg = lowerMime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "heic", "heif", "webp")
    val isVid = lowerMime.startsWith("video/") || ext in setOf("mp4", "mov", "m4v", "mkv", "webm")
    if (!isImg && !isVid) return@runCatching null

    if (uri.scheme == "content" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        return@runCatching context.contentResolver.loadThumbnail(uri, AndroidSize(192, 192), null)
    }

    val path = uri.path ?: return@runCatching null
    if (isVid) {
        return@runCatching ThumbnailUtils.createVideoThumbnail(path, MediaStore.Images.Thumbnails.MINI_KIND)
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 384 && bounds.outHeight / sample > 384) {
        sample *= 2
    }
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()
