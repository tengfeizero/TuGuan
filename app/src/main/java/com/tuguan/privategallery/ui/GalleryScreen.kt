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
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tuguan.privategallery.data.FolderTree
import com.tuguan.privategallery.data.MediaFolder
import com.tuguan.privategallery.data.MediaKind
import com.tuguan.privategallery.data.MediaMeta
import com.tuguan.privategallery.data.formatDuration
import com.tuguan.privategallery.ui.theme.WeChatColors
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 列表筛选：图片 / 音频 / 视频三段，进入主界面默认「图片」。 */
private enum class GalleryFilter(val label: String) {
    IMAGE("图片"),
    AUDIO("音频"),
    VIDEO("视频");

    fun accepts(kind: MediaKind): Boolean = when (this) {
        IMAGE -> kind == MediaKind.IMAGE
        AUDIO -> kind == MediaKind.AUDIO
        VIDEO -> kind == MediaKind.VIDEO
    }

    fun toMediaKind(): MediaKind = when (this) {
        IMAGE -> MediaKind.IMAGE
        AUDIO -> MediaKind.AUDIO
        VIDEO -> MediaKind.VIDEO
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
    val folders by vm.folders.collectAsState()
    val message by vm.message.collectAsState()
    val importing by vm.importing.collectAsState()
    val exporting by vm.exporting.collectAsState()

    var filter by remember { mutableStateOf(GalleryFilter.IMAGE) }
    // 当前位置：从分类根到当前文件夹的一串 id，空表示停在根层（未归类）
    var folderPath by remember { mutableStateOf<List<String>>(emptyList()) }
    // 换分类 tab 时退回根层，避免停留在另一类型的文件夹里
    LaunchedEffect(filter) { folderPath = emptyList() }

    // 导入三选：图片、音频、视频。SAF 允许一次给多个 MIME；在文件夹里导入就直接归档
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) vm.import(uris, folderPath.lastOrNull())
    }
    val importMimeTypes = arrayOf("image/*", "audio/*", "video/*")

    // 整目录导入：选一个目录，按原目录结构自动建好子文件夹
    var pendingTreeUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var showTreeImportDialog by remember { mutableStateOf(false) }
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            pendingTreeUri = uri
            showTreeImportDialog = true
        }
    }

    val currentKind = filter.toMediaKind()
    val folderList = remember(folders, currentKind) { folders.filter { it.kind == currentKind } }
    // 文件夹被删（或整棵树被删）之后，路径里会残留已不存在的 id，及时裁到第一个断点
    LaunchedEffect(folderList) {
        val alive = folderList.mapTo(HashSet()) { it.id }
        if (folderPath.any { it !in alive }) {
            folderPath = folderPath.takeWhile { it in alive }
        }
    }
    val currentFolderId = folderPath.lastOrNull()
    val currentFolder = remember(folderList, currentFolderId) {
        currentFolderId?.let { id -> folderList.firstOrNull { it.id == id } }
    }
    val pathNames = remember(folderList, folderPath) {
        folderPath.mapNotNull { id -> folderList.firstOrNull { it.id == id }?.name }
    }
    // 同层只列出直接子文件夹，和系统的文件系统一致
    val subFolders = remember(folderList, currentFolderId) {
        folderList.filter { it.parentId == currentFolderId }.sortedBy { it.name }
    }
    val visible = remember(media, currentKind, currentFolderId) {
        media.filter { meta -> filter.accepts(meta.kind) && meta.folderId == currentFolderId }
    }
    // 查看页/播放页的上一张、下一张只在当前浏览范围里走
    val images = remember(visible) { visible.filter { it.kind == MediaKind.IMAGE } }
    val videos = remember(visible) { visible.filter { it.kind == MediaKind.VIDEO } }
    val audios = remember(visible) { visible.filter { it.kind == MediaKind.AUDIO } }

    var opened by remember { mutableStateOf<MediaMeta?>(null) }
    var pendingExport by remember { mutableStateOf<MediaMeta?>(null) }

    fun finishExport(uri: android.net.Uri?) {
        val meta = pendingExport
        if (uri != null && meta != null) vm.export(meta.id, uri, meta.displayName)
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
    var moveTarget by remember { mutableStateOf<MediaMeta?>(null) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderText by remember { mutableStateOf("") }
    var renameFolderTarget by remember { mutableStateOf<MediaFolder?>(null) }
    var renameFolderText by remember { mutableStateOf("") }
    var deleteFolderTarget by remember { mutableStateOf<MediaFolder?>(null) }
    var importMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }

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
                title = {
                    Column {
                        Text(
                            text = currentFolder?.name ?: "图管",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // 层级路径，像文件管理器一样一眼看出自己在第几层
                        if (pathNames.isNotEmpty()) {
                            Text(
                                text = (listOf("图管") + pathNames).joinToString(" / "),
                                style = MaterialTheme.typography.labelSmall,
                                color = WeChatColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (currentFolder != null) {
                        IconButton(onClick = { folderPath = folderPath.dropLast(1) }) {
                            Icon(
                                Icons.Filled.ArrowBack,
                                contentDescription = "返回上一层",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = WeChatColors.Background,
                    titleContentColor = WeChatColors.TextPrimary,
                    actionIconContentColor = WeChatColors.TextPrimary,
                    navigationIconContentColor = WeChatColors.TextPrimary
                ),
                actions = {
                    // 导入两种入口：挑文件（可多选）或挑整个目录（按原结构建文件夹）
                    Box {
                        IconButton(onClick = { importMenuOpen = true }) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = "导入",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = importMenuOpen,
                            onDismissRequest = { importMenuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("导入文件") },
                                onClick = {
                                    importMenuOpen = false
                                    importLauncher.launch(importMimeTypes)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("导入整个文件夹") },
                                onClick = {
                                    importMenuOpen = false
                                    treeLauncher.launch(null)
                                }
                            )
                        }
                    }
                    IconButton(onClick = {
                        newFolderText = ""
                        showNewFolderDialog = true
                    }) {
                        Icon(
                            Icons.Filled.CreateNewFolder,
                            contentDescription = if (currentFolder == null) "新建文件夹" else "新建子文件夹",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    // 锁定留在外面：需要时一键就走，不藏在菜单里
                    IconButton(onClick = onLock) {
                        Icon(Icons.Filled.Lock, contentDescription = "锁定", modifier = Modifier.size(22.dp))
                    }
                    // 其余收进「更多」：顶栏图标太多会把层级路径挤没
                    Box {
                        IconButton(onClick = { moreMenuOpen = true }) {
                            Icon(
                                Icons.Filled.MoreVert,
                                contentDescription = "更多",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = moreMenuOpen,
                            onDismissRequest = { moreMenuOpen = false }
                        ) {
                            if (filter == GalleryFilter.IMAGE && images.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("幻灯片") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Filled.Slideshow,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        moreMenuOpen = false
                                        slideshowStart = 0
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("安全设置") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Settings,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    moreMenuOpen = false
                                    onOpenSecuritySettings()
                                }
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            // 三分类底部导航，三项等宽平分
            NavigationBar(
                containerColor = WeChatColors.Surface,
                tonalElevation = 0.dp
            ) {
                for (item in GalleryFilter.entries) {
                    val count = media.count { item.accepts(it.kind) }
                    NavigationBarItem(
                        selected = filter == item,
                        onClick = { filter = item },
                        icon = {
                            Icon(
                                imageVector = when (item) {
                                    GalleryFilter.IMAGE -> Icons.Filled.Image
                                    GalleryFilter.AUDIO -> Icons.Filled.MusicNote
                                    GalleryFilter.VIDEO -> Icons.Filled.Slideshow
                                },
                                contentDescription = item.label
                            )
                        },
                        label = {
                            Text(if (count > 0) "${item.label} $count" else item.label)
                        },
                        alwaysShowLabel = true,
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = WeChatColors.Green,
                            selectedTextColor = WeChatColors.Green,
                            unselectedIconColor = WeChatColors.TextSecondary,
                            unselectedTextColor = WeChatColors.TextSecondary,
                            indicatorColor = WeChatColors.Green.copy(alpha = 0.12f)
                        )
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            importing?.let { progress ->
                ImportProgressBanner(progress)
            }
            exporting?.let { progress ->
                ExportProgressBanner(progress)
            }
            Divider(color = WeChatColors.Divider, thickness = 0.5.dp)

            // 文件夹在前、本层条目在后：和系统的文件列表一个节奏。
            // 空库时也要能看见文件夹，不能整页占成 EmptyState。
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(subFolders, key = { "folder:${it.id}" }) { folder ->
                    FolderListItem(
                        folder = folder,
                        fileCount = media.count { it.folderId == folder.id },
                        subFolderCount = folderList.count { it.parentId == folder.id },
                        onOpen = { folderPath = folderPath + folder.id },
                        onRename = {
                            renameFolderTarget = folder
                            renameFolderText = folder.name
                        },
                        onDelete = { deleteFolderTarget = folder }
                    )
                }
                items(visible, key = { it.id }) { meta ->
                    MediaListItem(
                        meta = meta,
                        vm = vm,
                        exporting = exporting?.id == meta.id,
                        onClick = { opened = meta },
                        onRename = {
                            renameTarget = meta
                            renameText = meta.displayName
                        },
                        onMove = { moveTarget = meta },
                        onExport = { startExport(meta) },
                        onDelete = { deleteTarget = meta }
                    )
                }
                if (subFolders.isEmpty() && visible.isEmpty()) {
                    item(key = "empty") {
                        EmptyCategoryHint(isRoot = currentFolder == null)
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
                        exporting = exporting,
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
        // 对话框可能比导出任务开得更早，这里再核一次状态，别让用户点了个「假」删除
        val blockedByExport = exporting?.id == target.id
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = WeChatColors.Surface,
            title = { Text("删除", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    if (blockedByExport) {
                        "这条文件正在导出，导出完成后才能删除，否则会得到一个不完整的文件。"
                    } else {
                        "删除后无法恢复"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !blockedByExport,
                    onClick = {
                        vm.delete(target.id)
                        if (opened?.id == target.id) opened = null
                        deleteTarget = null
                    }
                ) {
                    Text(
                        "删除",
                        color = if (blockedByExport) WeChatColors.TextSecondary else WeChatColors.Red
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("取消", color = WeChatColors.TextSecondary)
                }
            }
        )
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            containerColor = WeChatColors.Surface,
            title = {
                Text(
                    text = if (currentFolder == null) "新建文件夹" else "新建子文件夹",
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Column {
                    if (currentFolder != null) {
                        Text(
                            text = "建在「${pathNames.joinToString(" / ")}」里面",
                            style = MaterialTheme.typography.bodySmall,
                            color = WeChatColors.TextSecondary
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    TextField(
                        value = newFolderText,
                        onValueChange = { newFolderText = it },
                        singleLine = true,
                        placeholder = { Text("文件夹名称") },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = WeChatColors.Surface,
                            unfocusedContainerColor = WeChatColors.Surface,
                            focusedIndicatorColor = WeChatColors.Green,
                            unfocusedIndicatorColor = WeChatColors.Divider
                        )
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = newFolderText.trim()
                        if (name.isNotEmpty()) {
                            vm.createFolder(name, currentKind, currentFolderId)
                            showNewFolderDialog = false
                        }
                    }
                ) { Text("创建", color = WeChatColors.Green) }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) {
                    Text("取消", color = WeChatColors.TextSecondary)
                }
            }
        )
    }

    renameFolderTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameFolderTarget = null },
            containerColor = WeChatColors.Surface,
            title = { Text("重命名文件夹", style = MaterialTheme.typography.titleMedium) },
            text = {
                TextField(
                    value = renameFolderText,
                    onValueChange = { renameFolderText = it },
                    singleLine = true,
                    placeholder = { Text("文件夹名称") },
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
                        vm.renameFolder(target.id, renameFolderText)
                        renameFolderTarget = null
                    }
                ) { Text("保存", color = WeChatColors.Green) }
            },
            dismissButton = {
                TextButton(onClick = { renameFolderTarget = null }) {
                    Text("取消", color = WeChatColors.TextSecondary)
                }
            }
        )
    }

    deleteFolderTarget?.let { target ->
        val subtree = remember(target.id, folders) { vm.folderSubtreeIds(target.id) }
        val affectedFiles = remember(subtree, media) {
            media.count { it.folderId != null && it.folderId in subtree }
        }
        AlertDialog(
            onDismissRequest = { deleteFolderTarget = null },
            containerColor = WeChatColors.Surface,
            title = { Text("删除文件夹", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "「${target.name}」及其下的 ${(subtree.size - 1).coerceAtLeast(0)} 个子文件夹会被删除，" +
                        "里面 $affectedFiles 个文件会退回「未归类」。媒体文件本身不会被删除。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteFolder(target.id)
                        deleteFolderTarget = null
                    }
                ) { Text("删除", color = WeChatColors.Red) }
            },
            dismissButton = {
                TextButton(onClick = { deleteFolderTarget = null }) {
                    Text("取消", color = WeChatColors.TextSecondary)
                }
            }
        )
    }

    // 整目录导入前的确认：说明会按原结构建文件夹，并让用户决定原文件怎么处理
    if (showTreeImportDialog && pendingTreeUri != null) {
        val treeUri = pendingTreeUri!!
        AlertDialog(
            onDismissRequest = { showTreeImportDialog = false; pendingTreeUri = null },
            containerColor = WeChatColors.Surface,
            title = { Text("导入整个文件夹", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "会递归导入所选文件夹里的图片、音频、视频，并按原目录结构自动建好子文件夹，" +
                        "不用事先建文件夹。文档、压缩包等不支持的文件会跳过。\n\n" +
                        "原文件怎么处理？「仅导入」会保留它们；「导入并删除原文件」会在每个文件确认落盘后删掉源文件。",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showTreeImportDialog = false
                        pendingTreeUri = null
                        vm.importFolder(treeUri, currentFolderId, deleteSource = false)
                    }
                ) { Text("仅导入", color = WeChatColors.Green) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showTreeImportDialog = false; pendingTreeUri = null }) {
                        Text("取消", color = WeChatColors.TextSecondary)
                    }
                    TextButton(
                        onClick = {
                            showTreeImportDialog = false
                            pendingTreeUri = null
                            vm.importFolder(treeUri, currentFolderId, deleteSource = true)
                        }
                    ) { Text("导入并删除原文件", color = WeChatColors.Red) }
                }
            }
        )
    }

    moveTarget?.let { target ->
        MoveToFolderDialog(
            folders = folders.filter { it.kind == target.kind },
            currentFolderId = target.folderId,
            onDismiss = { moveTarget = null },
            onMove = { folderId ->
                vm.moveToFolder(target.id, folderId)
                moveTarget = null
            }
        )
    }
}

/** 空分类提示：入口都在顶栏，这里只留轻提示。 */
@Composable
private fun EmptyCategoryHint(isRoot: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (isRoot) "这个分类里还没有内容" else "这个文件夹里还没有内容",
            style = MaterialTheme.typography.bodyMedium,
            color = WeChatColors.TextSecondary
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "用顶栏「+」导入文件或整个文件夹，也可以在里面继续建子文件夹",
            style = MaterialTheme.typography.bodySmall,
            color = WeChatColors.TextSecondary
        )
    }
}

/**
 * 文件夹行：图标 + 名称 + 数量，点进文件夹，「更多」里改名/删除。
 * 与媒体行同一套微信式列表节奏。
 */
@Composable
private fun FolderListItem(
    folder: MediaFolder,
    fileCount: Int,
    subFolderCount: Int,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(WeChatColors.Surface)
                .clickable(onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(WeChatColors.Green.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Folder,
                    contentDescription = null,
                    tint = WeChatColors.Green,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    color = WeChatColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = buildString {
                        append("$fileCount 个文件")
                        if (subFolderCount > 0) append(" · $subFolderCount 个子文件夹")
                    },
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

/** 「移动到文件夹」对话框：同类型文件夹（带完整层级路径）+ 退回未归类。 */
@Composable
private fun MoveToFolderDialog(
    folders: List<MediaFolder>,
    currentFolderId: String?,
    onDismiss: () -> Unit,
    onMove: (String?) -> Unit
) {
    // 多层之后光看文件夹名会分不清「2024/旅行」和「2025/旅行」，这里一律显示完整路径
    val ordered = remember(folders) {
        folders.map { it to folderPathLabel(folders, it) }.sortedBy { it.second }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = WeChatColors.Surface,
        title = { Text("移动到文件夹", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                TextButton(
                    onClick = { onMove(null) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "不归入文件夹",
                        color = if (currentFolderId == null) WeChatColors.Green else WeChatColors.TextPrimary,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                ordered.forEach { (folder, label) ->
                    TextButton(
                        onClick = { onMove(folder.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Folder,
                                contentDescription = null,
                                tint = if (folder.id == currentFolderId) WeChatColors.Green else WeChatColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = label,
                                color = if (folder.id == currentFolderId) WeChatColors.Green else WeChatColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                if (folders.isEmpty()) {
                    Text(
                        text = "这个分类下还没有文件夹，先在列表页新建一个",
                        style = MaterialTheme.typography.bodySmall,
                        color = WeChatColors.TextSecondary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = WeChatColors.TextSecondary)
            }
        }
    )
}

/** 文件夹的完整层级路径，例如 `2024 / 旅行 / 海边`。有环也不会死循环。 */
private fun folderPathLabel(folders: List<MediaFolder>, folder: MediaFolder): String =
    FolderTree.pathTo(folders, folder.id)
        .joinToString(" / ") { it.name }
        .ifEmpty { folder.name }

/**
 * 微信列表行：缩略图 + 名称/元信息，行内操作收进「更多」菜单。
 * 视频缩略图带时长角标和播放三角，音频没有封面时用音符图标。
 */
@Composable
private fun MediaListItem(
    meta: MediaMeta,
    vm: GalleryViewModel,
    exporting: Boolean = false,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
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
                    // 导出中的条目直接把状态顶到这里：用户不必去猜为什么删不掉
                    text = if (exporting) "正在导出…" else metaInfo(meta),
                    color = if (exporting) WeChatColors.Green else WeChatColors.TextSecondary,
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
                        text = { Text("移动到文件夹") },
                        leadingIcon = {
                            Icon(
                                Icons.Filled.DriveFileMove,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        onClick = { menuOpen = false; onMove() }
                    )
                    DropdownMenuItem(
                        text = { Text("导出") },
                        leadingIcon = {
                            Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        onClick = { menuOpen = false; onExport() }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (exporting) "正在导出，无法删除" else "删除",
                                color = if (exporting) WeChatColors.TextSecondary else WeChatColors.Red
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = null,
                                tint = if (exporting) WeChatColors.TextSecondary else WeChatColors.Red,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        // 导出过程中把源文件抽走，用户只会拿到一个半截文件
                        enabled = !exporting,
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

/**
 * 导出进行中的细进度条。
 *
 * 导出大视频时进度条会持续走好几十秒，这期间用户最容易去点「删除」，
 * 所以横幅里直接把「正在导出哪一条、多少、期间不能删」讲清楚。
 */
@Composable
private fun ExportProgressBanner(progress: ExportingState) {
    val ready = progress.total > 0L
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(WeChatColors.Surface)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "正在导出「${progress.name}」",
                style = MaterialTheme.typography.bodySmall,
                color = WeChatColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (ready) "${(progress.fraction * 100).toInt()}%" else "准备中",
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
                    .fillMaxWidth(progress.fraction)
                    .fillMaxHeight()
                    .background(WeChatColors.Green)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "导出完成前这条文件无法删除",
            style = MaterialTheme.typography.labelSmall,
            color = WeChatColors.TextSecondary
        )
    }
}

/**
 * 导入进行中的细进度条。
 *
 * 关键点是**按字节走**：以前只按「第几个文件」推进，导入一个 3GB 的视频时
 * 进度条会从 0% 一直定住好几分钟，看着像卡死。现在一个文件内部也会连续推进
 *（复制 45% + 加密 55%），并显示当前文件名与已处理大小。
 * 来源给不出总大小时退化成不确定进度——至少让用户看到它还在动。
 */
@Composable
private fun ImportProgressBanner(progress: ImportingState) {
    val scanning = progress.total == 0
    val sizeKnown = progress.bytesTotal > 0L
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(WeChatColors.Surface)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (scanning) "正在扫描文件夹…" else "正在导入 ${progress.done}/${progress.total}",
                style = MaterialTheme.typography.bodySmall,
                color = WeChatColors.TextSecondary,
                modifier = Modifier.weight(1f)
            )
            if (!scanning) {
                Text(
                    text = "${(progress.fraction * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = WeChatColors.TextSecondary
                )
            }
        }
        if (progress.name != null) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = progress.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = WeChatColors.TextPrimary.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (sizeKnown) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${compactSize(progress.bytesDone)} / ${compactSize(progress.bytesTotal)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = WeChatColors.TextSecondary
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (scanning) {
            // 不确定进度：一段绿色在灰槽里匀速滑过，明确表示「还在干活」
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = WeChatColors.Green,
                trackColor = WeChatColors.Divider,
                strokeCap = StrokeCap.Round
            )
        } else {
            LinearProgressIndicator(
                progress = { progress.fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = WeChatColors.Green,
                trackColor = WeChatColors.Divider,
                strokeCap = StrokeCap.Round
            )
        }
    }
}

/** 进度条上的短数字：12.4M / 1.2G，不占地方也不丢精度。 */
private fun compactSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1fG".format(bytes / 1024.0 / 1024 / 1024)
    bytes >= 1L shl 20 -> "%.1fM".format(bytes / 1024.0 / 1024)
    bytes >= 1024 -> "%.0fK".format(bytes / 1024.0)
    else -> "${bytes}B"
}

@Composable
private fun ImageViewerScreen(
    images: List<MediaMeta>,
    index: Int,
    vm: GalleryViewModel,
    exporting: ExportingState?,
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

        // 查看页盖住了列表，列表上的导出横幅在这里看不到，所以单独给一条
        exporting?.takeIf { it.id == meta.id }?.let { state ->
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 52.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (state.total > 0L) {
                        "正在导出 ${(state.fraction * 100).toInt()}%"
                    } else {
                        "正在导出…"
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall
                )
            }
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
            IconButton(
                onClick = { onExport(meta) },
                // 这条正在导出时再点没意义，图标淡下去提示「已经在做了」
                enabled = exporting?.id != meta.id
            ) {
                Icon(
                    Icons.Filled.FileDownload,
                    contentDescription = "导出",
                    tint = if (exporting?.id == meta.id) Color.White.copy(alpha = 0.3f) else Color.White,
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
