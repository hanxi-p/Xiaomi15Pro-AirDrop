package com.th0rgal.razrairdrop

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Size
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.th0rgal.razrairdrop.ui.theme.LocalOrbPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object FileActions {
    const val AIRDROP_ALBUM_DIR = "/sdcard/DCIM/AirDrop"

    private fun storagePath(p: String) = p
        .replaceFirst(Regex("^/sdcard/"), "/storage/emulated/0/")
        .replaceFirst(Regex("^/data/media/0/"), "/storage/emulated/0/")

    fun mimeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "*/*"

    fun mediaUri(ctx: Context, path: String): Uri? = runCatching {
        val sp = storagePath(path)
        val mime = mimeOf(path)
        val collections = buildList {
            when {
                mime.startsWith("image/") -> add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                mime.startsWith("video/") -> add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            }
            add(MediaStore.Files.getContentUri("external"))
        }
        for (coll in collections) {
            val found = ctx.contentResolver.query(
                coll, arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DATA}=?", arrayOf(sp), null,
            )?.use { c -> if (c.moveToFirst()) Uri.withAppendedPath(coll, c.getLong(0).toString()) else null }
            if (found != null) return@runCatching found
        }
        null
    }.getOrNull()

    fun openGalleryAlbum(ctx: Context) {
        val latest = runCatching {
            val coll = MediaStore.Files.getContentUri("external")
            ctx.contentResolver.query(
                coll,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.MIME_TYPE),
                "${MediaStore.MediaColumns.DATA} LIKE ? AND (${MediaStore.MediaColumns.MIME_TYPE} LIKE ? OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE ?)",
                arrayOf("%/DCIM/AirDrop/%", "image/%", "video/%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { c ->
                if (c.moveToFirst()) {
                    val id = c.getLong(0)
                    val mime = c.getString(1) ?: "image/*"
                    val base = if (mime.startsWith("video/")) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    Uri.withAppendedPath(base, id.toString()) to mime
                } else null
            }
        }.getOrNull()
        if (latest != null) {
            try {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(latest.first, latest.second)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return
            } catch (_: Exception) {
            }
        }
        val galleryAttempts = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY),
            ctx.packageManager.getLaunchIntentForPackage("com.miui.gallery"),
        )
        for (i in galleryAttempts) {
            if (i == null) continue
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
        openFolder(ctx, AIRDROP_ALBUM_DIR)
    }

    suspend fun thumbnail(ctx: Context, path: String): Bitmap? = withContext(Dispatchers.IO) {
        val mime = mimeOf(path)
        if (!mime.startsWith("image/") && !mime.startsWith("video/")) return@withContext null
        val uri = mediaUri(ctx, path) ?: return@withContext null
        runCatching { ctx.contentResolver.loadThumbnail(uri, Size(160, 160), null) }.getOrNull()
    }

    fun open(ctx: Context, path: String) {
        val uri = mediaUri(ctx, path)
        if (uri == null) {
            Toast.makeText(ctx, "文件暂不可用（可能已移动或尚未索引）", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeOf(path))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(ctx, "没有可打开此文件的应用", Toast.LENGTH_SHORT).show()
        }
    }

    fun openFolder(ctx: Context, dir: String) {
        val rel = storagePath(dir).removePrefix("/storage/emulated/0/").trim('/')
        val docUri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel")
        val attempts = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR),
            Intent().setClassName("com.android.fileexplorer", "com.android.fileexplorer.activity.FileActivity")
                .putExtra("explorer_path", storagePath(dir)),
            Intent(Intent.ACTION_VIEW, docUri),
        )
        for (i in attempts) {
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                return
            } catch (_: Exception) {
            }
        }
        Toast.makeText(ctx, "文件位于 ${storagePath(dir)}", Toast.LENGTH_LONG).show()
    }
}

@Composable
fun HistoryScreen(downloadDir: String, onBack: () -> Unit) {
    val palette = LocalOrbPalette.current
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { HistoryStore.load(ctx) }
    val entries by HistoryStore.entries.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<HistoryEntry?>(null) }
    BackHandler(onBack = onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBackIos,
                    contentDescription = "返回",
                    tint = palette.blue,
                    modifier = Modifier.size(18.dp),
                )
                Text("隔空投送", color = palette.blue, fontSize = 16.sp)
            }
            Text(
                text = "传输记录",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.fgStrong,
            )
            TextButton(
                onClick = { confirmClear = true },
                enabled = entries.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Text(
                    "清空",
                    color = if (entries.isNotEmpty()) palette.red else palette.fgSubtle,
                    fontSize = 15.sp,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { FileActions.openGalleryAlbum(ctx) },
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.surface,
                    contentColor = palette.blue,
                ),
                elevation = null,
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("AirDrop 相册", fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1)
            }
            Button(
                onClick = { FileActions.openFolder(ctx, downloadDir) },
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.surface,
                    contentColor = palette.blue,
                ),
                elevation = null,
                contentPadding = PaddingValues(horizontal = 10.dp),
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("下载文件夹", fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1)
            }
        }

        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = palette.fgSubtle, modifier = Modifier.size(40.dp))
                    Text("暂无传输记录", color = palette.fgMuted, fontSize = 15.sp)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            ) {
                itemsIndexed(entries, key = { _, e -> e.id }) { idx, e ->
                    val shape = when {
                        entries.size == 1 -> RoundedCornerShape(12.dp)
                        idx == 0 -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                        idx == entries.lastIndex -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                        else -> RoundedCornerShape(0.dp)
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                        color = palette.surface,
                    ) {
                        Column {
                            HistoryRow(e, downloadDir, onInfo = { info = e })
                            if (idx < entries.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 80.dp),
                                    thickness = 0.5.dp,
                                    color = palette.border.copy(alpha = if (palette.isDark) 0.7f else 0.55f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = palette.surface,
            shape = RoundedCornerShape(16.dp),
            title = { Text("清空传输记录？", color = palette.fgStrong, fontWeight = FontWeight.SemiBold) },
            text = { Text("仅清除列表记录，已接收的照片仍保留在「相册 · AirDrop」，其他文件保留在下载目录中。", color = palette.fgMuted) },
            confirmButton = {
                TextButton(onClick = { HistoryStore.clear(ctx); confirmClear = false }) {
                    Text("清空", color = palette.red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消", color = palette.blue) }
            },
        )
    }

    info?.let { e ->
        AlertDialog(
            onDismissRequest = { info = null },
            containerColor = palette.surface,
            shape = RoundedCornerShape(16.dp),
            title = { Text(if (e.incoming) "接收详情" else "发送详情", color = palette.fgStrong, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("${if (e.incoming) "来自" else "发往"}：${e.peer}", color = palette.fgStrong)
                    Text("时间：${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(e.time))}", color = palette.fgMuted, fontSize = 13.sp)
                    val st = when (e.status) {
                        HistoryEntry.Status.ACTIVE -> "传输中"
                        HistoryEntry.Status.DONE -> "已完成"
                        HistoryEntry.Status.FAILED -> "失败"
                        HistoryEntry.Status.CANCELLED -> "已取消"
                    }
                    Text("状态：$st${if (e.detail.isNotBlank()) " · ${e.detail}" else ""}", color = palette.fgMuted, fontSize = 13.sp)
                    if (e.totalSize > 0) Text("大小：${Formatter.formatShortFileSize(ctx, e.totalSize)}", color = palette.fgMuted, fontSize = 13.sp)
                    e.files.forEach { f -> Text("• ${f.path ?: f.name}", style = MaterialTheme.typography.labelSmall, color = palette.fgMuted) }
                }
            },
            confirmButton = { TextButton(onClick = { info = null }) { Text("好", color = palette.blue) } },
        )
    }
}

@Composable
internal fun HistoryRow(e: HistoryEntry, downloadDir: String, onInfo: () -> Unit) {
    val palette = LocalOrbPalette.current
    val ctx = LocalContext.current
    val firstPath = e.files.firstOrNull { it.path != null }?.path
    var menu by remember { mutableStateOf(false) }
    val thumb by produceState<Bitmap?>(initialValue = null, firstPath, e.status) {
        value = if (firstPath != null && e.status == HistoryEntry.Status.DONE) FileActions.thumbnail(ctx, firstPath) else null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = firstPath != null) { firstPath?.let { FileActions.open(ctx, it) } }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.bg),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = thumb
            if (bmp != null) {
                Image(bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(iconFor(e), contentDescription = null, tint = palette.blue, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val more = if (e.files.size > 1) " (+${e.files.size - 1})" else ""
            Text(
                text = e.title + more,
                color = palette.fgStrong,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            val nowCal = Calendar.getInstance()
            val entryCal = Calendar.getInstance().apply { timeInMillis = e.time }
            val sameYear = nowCal.get(Calendar.YEAR) == entryCal.get(Calendar.YEAR)
            val dayDiff = nowCal.get(Calendar.DAY_OF_YEAR) - entryCal.get(Calendar.DAY_OF_YEAR)
            val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(e.time))
            val whenLabel = when {
                sameYear && dayDiff == 0 -> "今天 $timeFmt"
                sameYear && dayDiff == 1 -> "昨天 $timeFmt"
                else -> SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(e.time))
            }
            val peerLabel = AirDropPeer(
                id = e.peer,
                name = e.peer,
                mac = null,
                rssi = null,
                kind = inferDeviceKind(e.peer),
            ).displayTitle
            val size = if (e.totalSize > 0) " · ${Formatter.formatShortFileSize(ctx, e.totalSize)}" else ""
            val arrow = if (e.incoming) "来自" else "发往"
            Spacer(Modifier.height(2.dp))
            Text(
                text = "$arrow $peerLabel",
                color = palette.fgMuted,
                fontSize = 12.5.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "$whenLabel$size",
                color = palette.fgSubtle,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            when (e.status) {
                HistoryEntry.Status.ACTIVE -> {
                    Spacer(Modifier.height(5.dp))
                    if (e.progress in 0..100) {
                        LinearProgressIndicator(
                            progress = { e.progress / 100f },
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                            color = palette.blue,
                            trackColor = palette.bg,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                            color = palette.blue,
                            trackColor = palette.bg,
                        )
                    }
                }
                HistoryEntry.Status.FAILED -> Text("失败${if (e.detail.isNotBlank()) "：${AirDropIsland.friendlyFailure(e.detail)}" else ""}", color = palette.red, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                HistoryEntry.Status.CANCELLED -> Text("已取消", color = palette.amber, style = MaterialTheme.typography.labelSmall)
                HistoryEntry.Status.DONE -> Unit
            }
        }
        if (e.status == HistoryEntry.Status.ACTIVE) {
            IconButton(
                onClick = {
                    if (e.incoming) AirDropBroadcastReceiver.cancelReceiveNow(ctx, e.id)
                    else AirDropTransferService.requestCancel(ctx, e.id)
                },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(Icons.Rounded.Cancel, contentDescription = "取消", tint = palette.red, modifier = Modifier.size(20.dp))
            }
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.MoreHoriz, contentDescription = "更多", tint = palette.fgSubtle, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (e.status == HistoryEntry.Status.ACTIVE) {
                    DropdownMenuItem(
                        text = { Text("取消传输", color = palette.red) },
                        onClick = {
                            menu = false
                            if (e.incoming) AirDropBroadcastReceiver.cancelReceiveNow(ctx, e.id)
                            else AirDropTransferService.requestCancel(ctx, e.id)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("打开文件") },
                    enabled = firstPath != null,
                    onClick = { menu = false; firstPath?.let { FileActions.open(ctx, it) } },
                )
                DropdownMenuItem(
                    text = { Text("在文件夹中显示") },
                    onClick = { menu = false; FileActions.openFolder(ctx, firstPath?.let { File(it).parent } ?: downloadDir) },
                )
                DropdownMenuItem(text = { Text("详情") }, onClick = { menu = false; onInfo() })
                DropdownMenuItem(text = { Text("删除此条记录", color = palette.red) }, onClick = { menu = false; HistoryStore.remove(ctx, e.id) })
            }
        }
    }
}

private fun iconFor(e: HistoryEntry): ImageVector {
    val name = e.files.firstOrNull()?.name ?: e.title
    val mime = FileActions.mimeOf(name)
    return when {
        name.startsWith("http", true) -> Icons.Rounded.Link
        mime.startsWith("image/") -> Icons.Rounded.Image
        mime.startsWith("video/") -> Icons.Rounded.Movie
        mime.startsWith("audio/") -> Icons.Rounded.MusicNote
        e.incoming -> Icons.Rounded.Download
        else -> Icons.Rounded.Upload
    }
}
