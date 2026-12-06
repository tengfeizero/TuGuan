package com.tuguan.privategallery.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tuguan.privategallery.data.MediaKind
import com.tuguan.privategallery.data.MediaMeta
import com.tuguan.privategallery.data.formatDuration
import com.tuguan.privategallery.ui.theme.WeChatColors
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 列表筛选：音频与视频混在图片里看会很乱，所以给一排分段。 */
private enum class GalleryFilter(val label: String) {
    ALL("全部"),
    IMAGE("图片"),
    VIDEO("视频"),
    AUDIO("音频");

    fun accepts(kind: MediaKind): Boolean = when (this) {
        ALL -> true
        IMAGE -> kind == MediaKind.IMAGE
        VIDEO -> kind == MediaKind.VIDEO
        AUDIO -> kind == MediaKind.AUDIO
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    vm: GalleryViewModel = viewModel(),
    onLock: () -> Unit = {},
    onOpenSecuritySettings: () -> Unit = {}
) {
    val media by vm.media.collectAsState()
    val message by vm.message.collectAsState()
    val importing by vm.importing.collectAsState()

    // 导入三选：图片、音频、视频。SAF 允许一次给多个 MIME
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) vm.import(uris)
    }
    val importMimeTypes = arrayOf("image/*", "audio/*", "video/*")

    var filter by remember { mutableStateOf(GalleryFilter.ALL) }
    val visible = remember(media, filter) { media.filter { filter.accepts(it.kind) } }
    // 查看页/播放页的上一张、下一张只在同类里走，避免在图片里翻到音频
    val images = remember(media) { media.filter { it.kind == MediaKind.IMAGE } }
    val videos = remember(media) { media.filter { it.kind == MediaKind.VIDEO } }
    val audios = remember(media) { media.filter { it.kind == MediaKind.AUDIO } }

    var opened by remember { mutableStateOf<MediaMeta?>(null) }
    var pendingExport by remember { mutableStateOf<MediaMeta?>(null) }

    fun finishExport(uri: android.net.Uri?) {
        val meta = pendingExport
        if (uri != null && meta != null) vm.export(meta.id, uri)
        pendingExport = null
    }

    val exportImage = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/*")
    ) { uri -> finishExport(uri) }
    val exportAudio = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/*")
    ) { uri -> finishExport(uri) }
    val exportVideo = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("video/*")
    ) { uri -> finishExport(uri) }

    fun startExport(meta: MediaMeta) {
        pendingExport = meta
        val name = meta.suggestedFileName()
        when (meta.kind) {
            MediaKind.IMAGE -> exportImage.launch(name)
            MediaKind.AUDIO -> exportAudio.launch(name)
            MediaKind.VIDEO -> exportVideo.launch(name)
        }
    }

    var slideshowStart by remember { mutableStateOf<Int?>(null) }
    var renameTarget by remember { mutableStateOf<MediaMeta?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<MediaMeta?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    Scaffold(
        containerColor = WeChatColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("图管") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = WeChatColors.Background,
                    titleContentColor = WeChatColors.TextPrimary,
                    actionIconContentColor = WeChatColors.TextPrimary,
                    navigationIconContentColor = WeChatColors.TextPrimary
                ),
                actions = {
                    if (images.isNotEmpty()) {
                        IconButton(onClick = { slideshowStart = 0 }) {
                            Icon(
                                Icons.Filled.Slideshow,
                                contentDescription = "幻灯片",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    IconButton(onClick = onLock) {
                        Icon(Icons.Filled.Lock, contentDescription = "锁定", modifier = Modifier.size(22.dp))
                    }
                    IconButton(onClick = onOpenSecuritySettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "设置", modifier = Modifier.size(22.dp))
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { importLauncher.launch(importMimeTypes) },
                containerColor = WeChatColors.Green,
                contentColor = Color.White
            ) {
                Icon(Icons.Filled.Add, contentDescription = "导入")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            if (media.isNotEmpty()) {
                FilterBar(
                    current = filter,
                    counts = mapOf(
                        GalleryFilter.ALL to media.size,
                        GalleryFilter.IMAGE to images.size,
                        GalleryFilter.VIDEO to videos.size,
                        GalleryFilter.AUDIO to audios.size
                    ),
                    onSelect = { filter = it }
                )
            }

            importing?.let { progress ->
                ImportProgressBanner(progress)
            }
            Divider(color = WeChatColors.Divider, thickness = 0.5.dp)

            if (media.isEmpty() && importing == null) {
                EmptyState(
                    modifier = Modifier.fillMaxSize(),
                    onImport = { importLauncher.launch(importMimeTypes) }
                )
            } else if (visible.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "这个分类里还没有内容",
                        style = MaterialTheme.typography.bodyMedium,
                        color = WeChatColors.TextSecondary
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(visible, key = { it.id }) { meta ->
                        MediaListItem(
                            meta = meta,
                            vm = vm,
                            onClick = { opened = meta },
                            onRename = {
                                renameTarget = meta
                                renameText = meta.displayName
                            },
                            onExport = { startExport(meta) },
                            onDelete = { deleteTarget = meta }
                        )
                    }
                }
            }
        }
    }

    opened?.let { current ->
        when (current.kind) {
            MediaKind.IMAGE -> {
                val listIndex = images.indexOfFirst { it.id == current.id }
                if (listIndex >= 0) {
                    ImageViewerScreen(
                        images = images,
                        index = listIndex,
                        vm = vm,
                        onClose = { opened = null },
                        onIndexChange = { opened = images[it] },
                        onSlideshow = { slideshowStart = listIndex },
                        onExport = { startExport(it) }
                    )
                }
            }

            MediaKind.VIDEO -> {
                val listIndex = videos.indexOfFirst { it.id == current.id }
                if (listIndex >= 0) {
                    VideoPlayerScreen(
                        items = videos,
                        index = listIndex,
                        vm = vm,
                        onClose = { opened = null; vm.clearPlaybackResume() },
                        onIndexChange = { opened = videos[it] }
                    )
                }
            }

            MediaKind.AUDIO -> {
                val listIndex = audios.indexOfFirst { it.id == current.id }
                if (listIndex >= 0) {
                    AudioPlayerScreen(
                        items = audios,
                        index = listIndex,
                        vm = vm,
                        onClose = { opened = null; vm.clearPlaybackResume() },
                        onIndexChange = { opened = audios[it] }
                    )
                }
            }
        }
    }

    slideshowStart?.let { start ->
        if (images.isNotEmpty()) {
            SlideshowScreen(
                images = images,
                startIndex = start.coerceIn(images.indices),
                vm = vm,
                onExit = { slideshowStart = null }
            )
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = WeChatColors.Surface,
            title = { Text("重命名", style = MaterialTheme.typography.titleMedium) },
            text = {
                TextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    placeholder = { Text("名称") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = WeChatColors.Surface,
                        unfocusedContainerColor = WeChatColors.Surface,
                        focusedIndicatorColor = WeChatColors.Green,
                        unfocusedIndicatorColor = WeChatColors.Divider
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.rename(target.id, renameText)
                        renameTarget = null
                    }
                ) { Text("保存", color = WeChatColors.Green) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("取消", color = WeChatColors.TextSecondary)
                }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = WeChatColors.Surface,
            title = { Text("删除", style = MaterialTheme.typography.titleMedium) },
            text = { Text("删除后无法恢复", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.delete(target.id)
                        if (opened?.id == target.id) opened = null
                        deleteTarget = null
                    }
                ) { Text("删除", color = WeChatColors.Red) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("取消", color = WeChatColors.TextSecondary)
                }
            }
        )
    }
}

/** 微信式的分段筛选：选中项加粗变绿，底下一根短横线。 */
@Composable
private fun FilterBar(
    current: GalleryFilter,
    counts: Map<GalleryFilter, Int>,
    onSelect: (GalleryFilter) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(WeChatColors.Surface)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        GalleryFilter.entries.forEach { item ->
            val selected = item == current
            Column(
                modifier = Modifier
                    .clickable { onSelect(item) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "${item.label} ${counts[item] ?: 0}",
                    color = if (selected) WeChatColors.Green else WeChatColors.TextSecondary,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(3.dp))
                Box(
                    modifier = Modifier
                        .height(2.dp)
                        .width(18.dp)
                        .background(if (selected) WeChatColors.Green else Color.Transparent)
                )
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier, onImport: () -> Unit) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Filled.Image,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = WeChatColors.TextSecondary.copy(alpha = 0.5f)
        )
        Spacer(Modifier.height(16.dp))
        Text("还没有内容", style = MaterialTheme.typography.bodyLarge, color = WeChatColors.TextSecondary)
        Spacer(Modifier.height(6.dp))
        Text(
            "可以导入图片、音频和视频",
            style = MaterialTheme.typography.bodySmall,
            color = WeChatColors.TextSecondary
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onImport,
            colors = ButtonDefaults.buttonColors(containerColor = WeChatColors.Green)
        ) { Text("导入") }
    }
}

/**
 * 微信列表行：缩略图 + 名称/元信息，行内操作收进「更多」菜单。
 * 视频缩略图带时长角标和播放三角，音频没有封面时用音符图标。
 */
@Composable
private fun MediaListItem(
    meta: MediaMeta,
    vm: GalleryViewModel,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(meta.id) {
        bitmap = null
        vm.loadBitmap(meta.id, thumbnail = true) { bitmap = it }
    }

    var menuOpen by remember { mutableStateOf(false) }

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(WeChatColors.Surface)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                bitmap?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = meta.displayName,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } ?: Icon(
                    when (meta.kind) {
                        MediaKind.AUDIO -> Icons.Filled.MusicNote
                        else -> Icons.Filled.Image
                    },
                    contentDescription = null,
                    tint = WeChatColors.TextSecondary.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp)
                )

                if (meta.isVideo) {
                    // 视频角标：中间播放三角 + 右下时长
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier
                            .size(22.dp)
                    )
                    meta.durationMs.takeIf { it > 0 }?.let { ms ->
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(2.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = formatDuration(ms),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = meta.displayName,
                    color = WeChatColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = metaInfo(meta),
                    color = WeChatColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "更多",
                        tint = WeChatColors.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("重命名") },
                        leadingIcon = {
                            Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        onClick = { menuOpen = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("导出") },
                        leadingIcon = {
                            Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        onClick = { menuOpen = false; onExport() }
                    )
                    DropdownMenuItem(
                        text = { Text("删除", color = WeChatColors.Red) },
                        leadingIcon = {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = null,
                                tint = WeChatColors.Red,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        onClick = { menuOpen = false; onDelete() }
                    )
                }
            }
        }
        Divider(
            color = WeChatColors.Divider,
            thickness = 0.5.dp,
            modifier = Modifier.padding(start = 76.dp)
        )
    }
}

private fun metaInfo(meta: MediaMeta): String {
    val date = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(meta.addedAt))
    val kb = meta.size / 1024.0
    val size = if (kb >= 1024) "%.1fM".format(kb / 1024) else "%.0fK".format(kb)
    val duration = formatDuration(meta.durationMs)
    return if (duration.isEmpty()) "$size · $date" else "$size · $duration · $date"
}

/** 导入进行中的细进度条，逐条推进，列表同步长出新条目。 */
@Composable
private fun ImportProgressBanner(progress: ImportingState) {
    val fraction = (progress.done.toFloat() / progress.total.coerceAtLeast(1)).coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(WeChatColors.Surface)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "正在导入 ${progress.done}/${progress.total}",
                style = MaterialTheme.typography.bodySmall,
                color = WeChatColors.TextSecondary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${(fraction * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = WeChatColors.TextSecondary
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(WeChatColors.Divider)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(WeChatColors.Green)
            )
        }
    }
}

@Composable
private fun ImageViewerScreen(
    images: List<MediaMeta>,
    index: Int,
    vm: GalleryViewModel,
    onClose: () -> Unit,
    onIndexChange: (Int) -> Unit,
    onSlideshow: () -> Unit,
    onExport: (MediaMeta) -> Unit
) {
    val meta = images[index]
    val density = LocalDensity.current

    // 图库列表的缩略图已有缓存，秒出；预览一次解密送达；1:1 全图放大后才解码。
    var thumb by remember(meta.id) { mutableStateOf<Bitmap?>(null) }
    var preview by remember(meta.id) { mutableStateOf<Bitmap?>(null) }
    var bitmap by remember(meta.id) { mutableStateOf<Bitmap?>(null) }
    var origW by remember(meta.id) { mutableStateOf(0) }
    var origH by remember(meta.id) { mutableStateOf(0) }

    // zoom 为相对“初始全图”的倍数：1 = 全图恰好放进屏幕；上限 = 原图 1:1。
    var zoom by remember(meta.id) { mutableStateOf(1f) }
    var pan by remember(meta.id) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(meta.id) {
        zoom = 1f
        pan = Offset.Zero
        preview = null
        bitmap = null
        origW = 0
        origH = 0
        // 同步取缓存立刻画，不等解密
        thumb = vm.peekThumbnail(meta.id)

        val cachedFull = vm.peekOriginal(meta.id)
        if (cachedFull != null) {
            bitmap = cachedFull
            origW = cachedFull.width
            origH = cachedFull.height
            return@LaunchedEffect
        }

        vm.loadForViewer(
            meta.id,
            onPreview = { bmp, w, h ->
                preview = bmp
                if (origW == 0) { origW = w; origH = h }
            }
        )
    }

    // 1:1 全图只在用户放大后才解码：适配显示时 2048 预览已经比屏幕清晰。
    LaunchedEffect(meta.id, zoom > 1.02f, origW > 0) {
        if (zoom > 1.02f && bitmap == null && origW > 0) {
            vm.loadOriginalBitmap(meta.id) { bmp ->
                if (bmp != null) {
                    bitmap = bmp
                    if (origW == 0) { origW = bmp.width; origH = bmp.height }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        val viewportW = with(density) { maxWidth.toPx() }
        val viewportH = with(density) { maxHeight.toPx() }

        // 吞掉图片区域的点击，避免穿透到底层列表。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        )

        if (origW <= 0) {
            thumb?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = meta.displayName,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = WeChatColors.Green
            )
        }

        val shown = bitmap ?: preview
        if (shown != null && origW > 0 && origH > 0) {
            val imageW = origW.toFloat()
            val imageH = origH.toFloat()
            val fitScale = minOf(1f, viewportW / imageW, viewportH / imageH)
            val maxZoom = 1f / fitScale
            val curZoom = zoom.coerceIn(1f, maxZoom)
            val scale = fitScale * curZoom

            // 用 Canvas 按「源矩形→目标矩形」绘制可见部分，
            // 避免给超长截图建立与原图同高的离屏图层（会超出 GPU 纹理上限，只画出一个角）。
            val imgBitmap = shown.asImageBitmap()
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dispW = imageW * scale
                val dispH = imageH * scale
                val originX = (viewportW - dispW) / 2f + pan.x
                val originY = (viewportH - dispH) / 2f + pan.y

                val srcLeft = ((0f - originX) / scale).coerceIn(0f, imageW)
                val srcTop = ((0f - originY) / scale).coerceIn(0f, imageH)
                val srcRight = ((viewportW - originX) / scale).coerceIn(0f, imageW)
                val srcBottom = ((viewportH - originY) / scale).coerceIn(0f, imageH)
                val srcW = srcRight - srcLeft
                val srcH = srcBottom - srcTop
                if (srcW <= 0f || srcH <= 0f) return@Canvas

                // 预览图是降采样的，源坐标要映射到位图像素。
                val kx = imgBitmap.width / imageW
                val ky = imgBitmap.height / imageH

                drawImage(
                    image = imgBitmap,
                    srcOffset = IntOffset((srcLeft * kx).toInt(), (srcTop * ky).toInt()),
                    srcSize = IntSize((srcW * kx).toInt().coerceAtLeast(1), (srcH * ky).toInt().coerceAtLeast(1)),
                    dstOffset = IntOffset(
                        (originX + srcLeft * scale).toInt(),
                        (originY + srcTop * scale).toInt()
                    ),
                    dstSize = IntSize(
                        (srcW * scale).toInt().coerceAtLeast(1),
                        (srcH * scale).toInt().coerceAtLeast(1)
                    )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(meta.id) {
                        detectTransformGestures { centroid, panChange, zoomChange, _ ->
                            val fitScale = minOf(1f, viewportW / imageW, viewportH / imageH)
                            val minZoom = 1f
                            val maxZoom = 1f / fitScale
                            val oldZoom = zoom.coerceIn(minZoom, maxZoom)
                            val newZoom = (oldZoom * zoomChange).coerceIn(minZoom, maxZoom)
                            val ratio = newZoom / oldZoom

                            val centerX = viewportW / 2f + pan.x
                            val centerY = viewportH / 2f + pan.y
                            var newPanX = centroid.x - (centroid.x - centerX) * ratio -
                                viewportW / 2f + panChange.x
                            var newPanY = centroid.y - (centroid.y - centerY) * ratio -
                                viewportH / 2f + panChange.y

                            val dispW = imageW * fitScale * newZoom
                            val dispH = imageH * fitScale * newZoom
                            val halfX = maxOf(0f, (dispW - viewportW) / 2f)
                            val halfY = maxOf(0f, (dispH - viewportH) / 2f)
                            newPanX = newPanX.coerceIn(-halfX, halfX)
                            newPanY = newPanY.coerceIn(-halfY, halfY)

                            zoom = newZoom
                            pan = Offset(newPanX, newPanY)
                        }
                    }
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.4f))
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    Icons.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Text(
                text = "${index + 1}/${images.size}  ${meta.displayName}",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.4f))
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { if (index > 0) onIndexChange(index - 1) },
                enabled = index > 0
            ) {
                Icon(
                    Icons.Filled.ArrowBack, contentDescription = "上一张",
                    tint = if (index > 0) Color.White else Color.White.copy(alpha = 0.3f),
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(onClick = onSlideshow) {
                Icon(
                    Icons.Filled.Slideshow,
                    contentDescription = "幻灯片",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(onClick = { onExport(meta) }) {
                Icon(
                    Icons.Filled.FileDownload,
                    contentDescription = "导出",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(
                onClick = { if (index < images.lastIndex) onIndexChange(index + 1) },
                enabled = index < images.lastIndex
            ) {
                Icon(
                    Icons.Filled.ArrowForward, contentDescription = "下一张",
                    tint = if (index < images.lastIndex) Color.White else Color.White.copy(alpha = 0.3f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun SlideshowScreen(
    images: List<MediaMeta>,
    startIndex: Int,
    vm: GalleryViewModel,
    onExit: () -> Unit
) {
    var index by remember { mutableStateOf(startIndex) }
    var playing by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(true) }

    val safeIndex = index.coerceIn(images.indices)
    val meta = images[safeIndex]
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(meta.id) {
        bitmap = null
        vm.loadBitmap(meta.id, thumbnail = false) { bitmap = it }
    }

    LaunchedEffect(index, playing) {
        if (playing) {
            delay(3000)
            if (index < images.lastIndex) {
                index = index + 1
            } else {
                playing = false
                showControls = true
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { showControls = !showControls }
                )
        )

        bitmap?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = meta.displayName,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
        }

        if (showControls) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onExit) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "退出",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text(
                    text = "${safeIndex + 1}/${images.size}  ${meta.displayName}",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.4f))
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { index = (index - 1 + images.size) % images.size }) {
                    Icon(
                        Icons.Filled.ArrowBack,
                        contentDescription = "上一张",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(onClick = { playing = !playing }) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playing) "暂停" else "播放",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
                IconButton(onClick = { index = (index + 1) % images.size }) {
                    Icon(
                        Icons.Filled.ArrowForward,
                        contentDescription = "下一张",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}
