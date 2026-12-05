package com.tuguan.privategallery.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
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
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tuguan.privategallery.data.ImageMeta
import com.tuguan.privategallery.ui.theme.WeChatColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    vm: GalleryViewModel = viewModel(),
    onLock: () -> Unit = {},
    onOpenSecuritySettings: () -> Unit = {}
) {
    val images by vm.images.collectAsState()
    val message by vm.message.collectAsState()

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) vm.import(uris)
    }

    var pendingExport by remember { mutableStateOf<ImageMeta?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/*")
    ) { uri ->
        if (uri != null) pendingExport?.let { vm.export(it.id, uri) }
        pendingExport = null
    }

    var selectedIndex by remember { mutableStateOf(-1) }
    var slideshowStart by remember { mutableStateOf<Int?>(null) }
    var renameTarget by remember { mutableStateOf<ImageMeta?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ImageMeta?>(null) }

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
                    IconButton(onClick = onOpenSecuritySettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "安全设置")
                    }
                    IconButton(onClick = onLock) {
                        Icon(Icons.Filled.Lock, contentDescription = "立即锁定")
                    }
                    if (images.isNotEmpty()) {
                        IconButton(onClick = { slideshowStart = 0 }) {
                            Icon(Icons.Filled.Slideshow, contentDescription = "幻灯片播放")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { importLauncher.launch(arrayOf("image/*")) },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("导入图片") },
                containerColor = WeChatColors.Green,
                contentColor = Color.White
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (images.isEmpty()) {
            EmptyState(modifier = Modifier.padding(padding))
        } else {
            LazyColumn(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .background(WeChatColors.Background)
            ) {
                items(images, key = { it.id }) { meta ->
                    ImageListItem(
                        meta = meta,
                        vm = vm,
                        onClick = { selectedIndex = images.indexOf(meta) },
                        onRename = {
                            renameTarget = meta
                            renameText = meta.displayName
                        },
                        onDelete = { deleteTarget = meta }
                    )
                }
            }
        }
    }

    if (selectedIndex in images.indices) {
        ImageViewerScreen(
            images = images,
            index = selectedIndex,
            vm = vm,
            onClose = { selectedIndex = -1 },
            onIndexChange = { selectedIndex = it },
            onSlideshow = { slideshowStart = selectedIndex },
            onExport = { meta ->
                pendingExport = meta
                exportLauncher.launch(suggestedName(meta))
            }
        )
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
            title = { Text("重命名") },
            text = {
                TextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("显示名称") }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.rename(target.id, renameText)
                        renameTarget = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = WeChatColors.Green)
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameTarget = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = WeChatColors.TextSecondary)
                ) { Text("取消") }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除图片") },
            text = { Text("确定要从「图管」中删除「${target.displayName}」吗？此操作不可恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.delete(target.id)
                        if (selectedIndex >= 0 && images.getOrNull(selectedIndex)?.id == target.id) {
                            selectedIndex = -1
                        }
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = WeChatColors.Red)
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteTarget = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = WeChatColors.TextSecondary)
                ) { Text("取消") }
            }
        )
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Filled.Image,
            contentDescription = null,
            modifier = Modifier.height(64.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(16.dp))
        Text("还没有私密图片", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "点击右下角「导入图片」，导入后原文件会被清理，其他应用和相册就读不到了。",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 32.dp)
        )
    }
}

/**
 * 微信聊天列表风格的单行条目：左侧缩略图、中间名称、右侧轻量操作。
 */
@Composable
private fun ImageListItem(
    meta: ImageMeta,
    vm: GalleryViewModel,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(meta.id) {
        bitmap = null
        vm.loadBitmap(meta.id, thumbnail = true) { bitmap = it }
    }

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(WeChatColors.Surface)
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                bitmap?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = meta.displayName,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                } ?: Icon(
                    Icons.Filled.Image,
                    contentDescription = null,
                    tint = WeChatColors.TextSecondary
                )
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
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "点击查看详情",
                    color = WeChatColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            IconButton(onClick = onRename) {
                Icon(
                    Icons.Filled.Edit,
                    contentDescription = "重命名",
                    tint = WeChatColors.TextSecondary
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "删除",
                    tint = WeChatColors.TextSecondary
                )
            }
        }
        Divider(
            color = WeChatColors.Divider,
            thickness = 0.5.dp,
            modifier = Modifier.padding(start = 82.dp)
        )
    }
}

@Composable
private fun ImageViewerScreen(
    images: List<ImageMeta>,
    index: Int,
    vm: GalleryViewModel,
    onClose: () -> Unit,
    onIndexChange: (Int) -> Unit,
    onSlideshow: () -> Unit,
    onExport: (ImageMeta) -> Unit
) {
    val meta = images[index]
    val density = LocalDensity.current

    // 图库网格的缩略图已有缓存，秒出；预览与原图由一次解密分两段送达。
    var thumb by remember(meta.id) { mutableStateOf<Bitmap?>(null) }
    var preview by remember(meta.id) { mutableStateOf<Bitmap?>(null) }
    var bitmap by remember(meta.id) { mutableStateOf<Bitmap?>(null) }
    // 原图像素尺寸（来自文件头），缩放模型始终以它为准。
    var origW by remember(meta.id) { mutableStateOf(0) }
    var origH by remember(meta.id) { mutableStateOf(0) }

    // zoom 为相对“初始全图”的倍数：1 = 全图恰好放进屏幕；上限 = 原图 1:1。
    var zoom by remember(meta.id) { mutableStateOf(1f) }
    // pan 相对屏幕中心的偏移（像素）。
    var pan by remember(meta.id) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(meta.id) {
        thumb = null
        preview = null
        bitmap = null
        origW = 0
        origH = 0
        zoom = 1f
        pan = Offset.Zero
        vm.loadBitmap(meta.id, thumbnail = true) { thumb = it }
        vm.loadForViewer(
            meta.id,
            onPreview = { bmp, w, h ->
                preview = bmp
                if (origW == 0) { origW = w; origH = h }
            },
            onFull = { bmp ->
                bitmap = bmp
                if (origW == 0) { origW = bmp.width; origH = bmp.height }
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        val viewportW = with(density) { maxWidth.toPx() }
        val viewportH = with(density) { maxHeight.toPx() }

        // 吞掉图片区域的点击，避免穿透到底层图库卡片，误触重命名/删除按钮。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        )

        // 原图尺寸还没解析好时，先等比显示缩略图占位 + 转圈，秒开不黑屏。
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
            // 初始：整图等比放进屏幕且不放大超过原图；最大缩放到原图 1:1；缩回初始为止。
            val fitScale = minOf(1f, viewportW / imageW, viewportH / imageH)
            val minZoom = 1f
            val maxZoom = 1f / fitScale
            val curZoom = zoom.coerceIn(minZoom, maxZoom)
            val scale = fitScale * curZoom

            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = meta.displayName,
                modifier = Modifier
                    // 布局尺寸 = 原图像素，缩放交给 graphicsLayer，拖动手感更跟手。
                    .requiredWidth(with(density) { imageW.toDp() })
                    .requiredHeight(with(density) { imageH.toDp() })
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = (viewportW - imageW) / 2f + pan.x
                        translationY = (viewportH - imageH) / 2f + pan.y
                    },
                // 预览图是降采样的，要铺满“原图像素”布局框；框与图同宽高比，等比无拉伸。
                contentScale = ContentScale.FillBounds
            )
        }

        // 手势层：双指缩放（原图 1:1 ↔ 初始全图）、单指/双指拖动查看，坐标就是屏幕坐标。
        if (origW > 0 && origH > 0) {
            val imageW = origW.toFloat()
            val imageH = origH.toFloat()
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

                            // 以双指中心为锚点缩放，再叠加位移。
                            val centerX = viewportW / 2f + pan.x
                            val centerY = viewportH / 2f + pan.y
                            var newPanX = centroid.x - (centroid.x - centerX) * ratio -
                                viewportW / 2f + panChange.x
                            var newPanY = centroid.y - (centroid.y - centerY) * ratio -
                                viewportH / 2f + panChange.y

                            // 图片大出屏幕多少，就允许拖动多少；小图不许拖出空白。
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
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                text = "${index + 1}/${images.size}  ${meta.displayName}",
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { if (index > 0) onIndexChange(index - 1) },
                enabled = index > 0
            ) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "上一张", tint = Color.White)
            }
            Button(onClick = onSlideshow) { Text("幻灯片") }
            Button(onClick = { onExport(meta) }) { Text("导出") }
            IconButton(
                onClick = { if (index < images.lastIndex) onIndexChange(index + 1) },
                enabled = index < images.lastIndex
            ) {
                Icon(Icons.Filled.ArrowForward, contentDescription = "下一张", tint = Color.White)
            }
        }
    }
}

@Composable
private fun SlideshowScreen(
    images: List<ImageMeta>,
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
                // 播到最后一张就停，不再循环。
                playing = false
                showControls = true
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // 只在图片区域响应“显示/隐藏控制栏”，按钮区域不会被父布局抢走点击。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { showControls = !showControls }
                )
        )

        // Fit：等比缩放直到宽或高触到屏幕边界，尽可能大又不越界。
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
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onExit) {
                    Icon(Icons.Filled.Close, contentDescription = "退出幻灯片", tint = Color.White)
                }
                Text(
                    text = "${safeIndex + 1}/${images.size}  ${meta.displayName}",
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { index = (index - 1 + images.size) % images.size }) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "上一张", tint = Color.White)
                }
                Button(onClick = { playing = !playing }) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (playing) "暂停" else "播放")
                }
                IconButton(onClick = { index = (index + 1) % images.size }) {
                    Icon(Icons.Filled.ArrowForward, contentDescription = "下一张", tint = Color.White)
                }
            }
        }
    }
}

private fun suggestedName(meta: ImageMeta): String {
    return if (meta.displayName.contains('.')) {
        meta.displayName
    } else {
        "${meta.displayName}.jpg"
    }
}
