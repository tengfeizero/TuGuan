package com.tuguan.privategallery.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tuguan.privategallery.data.MediaMeta
import com.tuguan.privategallery.data.formatDuration
import com.tuguan.privategallery.ui.theme.WeChatColors
import kotlinx.coroutines.delay

/**
 * 视频播放页。
 *
 * 用 `SurfaceView` 而不是 Bitmap 路线：系统解码器直接把帧送到 Surface 上合成，
 * 不经过 JVM 堆，4K 也不会掉帧或 OOM。数据源仍是加密的（[PlaybackController] 那边按偏移解密）。
 *
 * 切到后台 / 锁屏就停：这个 App 不做后台播放，避免通知栏和锁屏暴露「正在放什么」。
 */
@Composable
fun VideoPlayerScreen(
    items: List<MediaMeta>,
    index: Int,
    vm: GalleryViewModel,
    onClose: () -> Unit,
    onIndexChange: (Int) -> Unit
) {
    val meta = items.getOrNull(index) ?: return
    val liveMeta by rememberUpdatedState(meta)
    val context = LocalContext.current
    val controller = remember { PlaybackController(context) }
    var surface by remember { mutableStateOf<Surface?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    // 切后台时的播放头位置：控制器被释放后就靠它把进度条和时间显示接上
    var resumeHint by remember(meta.id) { mutableLongStateOf(0L) }

    controller.onCompleted = {
        if (index < items.lastIndex) onIndexChange(index + 1) else controlsVisible = true
    }

    bindPlaybackLifecycle(
        controller = controller,
        // 用 liveMeta：自动连播换片后，这里不能再拿着最初那个 meta
        onBackground = {
            vm.rememberPlaybackPosition(liveMeta.id, controller.positionMs)
            resumeHint = controller.positionMs
        }
    )

    // 视频页独占整块屏幕：隐藏状态栏与手势条，Surface 才能一直铺到屏幕顶部和底部
    ImmersiveWindowEffect()

    // 换片或 Surface 就绪时准备。回到前台 Surface 会重建，这条也会重跑，
    // 此时 ViewModel 里有续播位置，attach 会准备好但停下等用户按播放。
    LaunchedEffect(meta.id, surface) {
        val target = surface ?: return@LaunchedEffect
        vm.openPlaybackSource(meta.id) { source ->
            if (source != null && !controller.attach(meta, source, target, vm.playbackResumePosition(meta.id))) {
                source.close()
            }
        }
    }

    LaunchedEffect(controller.playing) {
        while (true) {
            controller.syncPosition()
            delay(250)
        }
    }

    // 播放中 3 秒无操作就收起控件，画面干净
    LaunchedEffect(controlsVisible, controller.playing) {
        if (controlsVisible && controller.playing) {
            delay(3000)
            controlsVisible = false
        }
    }

    // 上手点播放：还在播就切暂停；刚从后台回来（播放器已释放）就重新准备，从原来的位置继续
    val onPlayPause: () -> Unit = {
        controlsVisible = true
        if (controller.prepared) {
            controller.toggle()
        } else if (!controller.attached) {
            // attached 为 true 说明还在 prepare，别在准备中途再开一路
            val target = surface
            vm.openPlaybackSource(meta.id) { source ->
                if (source != null) {
                    controller.play(
                        meta = meta,
                        dataSource = source,
                        surface = target,
                        startAtMs = vm.playbackResumePosition(meta.id) ?: 0L
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { controlsVisible = !controlsVisible }
    ) {
        // 画面要按「整块屏幕」的比例铺，而不是按被系统栏啃掉一块之后剩下的区域
        val displayAspect = maxWidth.value / maxHeight.value
        LaunchedEffect(displayAspect) { controller.setDisplayAspect(displayAspect) }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            surface = holder.surface
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) {
                            surface = holder.surface
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            surface = null
                        }
                    })
                }
            }
        )

        val error = controller.error
        if (error != null) {
            Text(
                text = error,
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp)
            )
        } else if (!controller.prepared) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = WeChatColors.Green
            )
        }

        if (controlsVisible) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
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
                    text = "${index + 1}/${items.size}  ${meta.displayName}",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            // 暂停时中间给一个大按钮，比只靠底部小图标好点
            if (!controller.playing && controller.prepared) {
                IconButton(
                    onClick = onPlayPause,
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = "播放",
                        tint = Color.White,
                        modifier = Modifier.size(64.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                MediaProgressBar(
                    positionMs = if (controller.prepared) controller.positionMs else resumeHint,
                    durationMs = controller.durationMs,
                    onSeek = { controller.seekTo(it); controlsVisible = true }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { if (index > 0) onIndexChange(index - 1) },
                        enabled = index > 0
                    ) {
                        Icon(
                            Icons.Filled.SkipPrevious,
                            contentDescription = "上一个",
                            tint = if (index > 0) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    IconButton(onClick = onPlayPause) {
                        Icon(
                            if (controller.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (controller.playing) "暂停" else "播放",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    IconButton(
                        onClick = { if (index < items.lastIndex) onIndexChange(index + 1) },
                        enabled = index < items.lastIndex
                    ) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = "下一个",
                            tint = if (index < items.lastIndex) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    // 自动判断的比例不中意时，一键换「铺满 / 适应」，不用猜我们的规则
                    TextButton(onClick = { controller.setFillMode(!controller.isCropping) }) {
                        Text(
                            text = if (controller.isCropping) "适应" else "铺满",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        text = "${formatDuration(if (controller.prepared) controller.positionMs else resumeHint)}" +
                            " / ${formatDuration(controller.durationMs)}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

/**
 * 音频播放页：封面 + 名称 + 进度 + 上一首/下一首。
 * 没有视频解码，功耗低；同样不提供后台播放。
 */
@Composable
fun AudioPlayerScreen(
    items: List<MediaMeta>,
    index: Int,
    vm: GalleryViewModel,
    onClose: () -> Unit,
    onIndexChange: (Int) -> Unit
) {
    val meta = items.getOrNull(index) ?: return
    val liveMeta by rememberUpdatedState(meta)
    val context = LocalContext.current
    val controller = remember { PlaybackController(context) }
    var cover by remember(meta.id) { mutableStateOf(vm.peekThumbnail(meta.id)) }
    var resumeHint by remember(meta.id) { mutableLongStateOf(0L) }

    controller.onCompleted = {
        if (index < items.lastIndex) onIndexChange(index + 1)
    }

    bindPlaybackLifecycle(
        controller = controller,
        onBackground = {
            vm.rememberPlaybackPosition(liveMeta.id, controller.positionMs)
            resumeHint = controller.positionMs
        }
    )

    // 首次打开 / 换片时准备。切后台播放器已释放，回到前台不再自动准备，
    // 等用户按播放时按 resumeHint 接上（见 onPlayPause）。
    LaunchedEffect(meta.id) {
        vm.openPlaybackSource(meta.id) { source ->
            if (source != null && !controller.attach(meta, source, null, vm.playbackResumePosition(meta.id))) {
                source.close()
            }
        }
        if (cover == null) {
            vm.loadBitmap(meta.id, thumbnail = true) { cover = it }
        }
    }

    LaunchedEffect(controller.playing) {
        while (true) {
            controller.syncPosition()
            delay(250)
        }
    }

    // 刚从后台回来时播放器是空的，按一下要重新准备并从原来的位置继续
    val onPlayPause: () -> Unit = {
        if (controller.prepared) {
            controller.toggle()
        } else if (!controller.attached) {
            vm.openPlaybackSource(meta.id) { source ->
                if (source != null) {
                    controller.play(
                        meta = meta,
                        dataSource = source,
                        surface = null,
                        startAtMs = vm.playbackResumePosition(meta.id) ?: 0L
                    )
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF141414))
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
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
                text = "${index + 1}/${items.size}",
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodyMedium
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF232323)),
                contentAlignment = Alignment.Center
            ) {
                val bitmap = cover
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = meta.displayName,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.4f),
                        modifier = Modifier.size(64.dp)
                    )
                }
            }

            Spacer(Modifier.height(28.dp))
            Text(
                text = meta.displayName,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = controller.error
                    ?: "${formatDuration(if (controller.prepared) controller.positionMs else resumeHint)}" +
                    " / ${formatDuration(controller.durationMs)}",
                color = Color.White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.bodySmall
            )

            Spacer(Modifier.height(24.dp))
            MediaProgressBar(
                positionMs = if (controller.prepared) controller.positionMs else resumeHint,
                durationMs = controller.durationMs,
                onSeek = { controller.seekTo(it) }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { if (index > 0) onIndexChange(index - 1) },
                    enabled = index > 0
                ) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = "上一首",
                        tint = if (index > 0) Color.White else Color.White.copy(alpha = 0.3f),
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(Modifier.width(24.dp))
                IconButton(
                    onClick = onPlayPause,
                    modifier = Modifier.size(64.dp)
                ) {
                    Icon(
                        if (controller.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (controller.playing) "暂停" else "播放",
                        tint = Color.White,
                        modifier = Modifier.size(44.dp)
                    )
                }
                Spacer(Modifier.width(24.dp))
                IconButton(
                    onClick = { if (index < items.lastIndex) onIndexChange(index + 1) },
                    enabled = index < items.lastIndex
                ) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = "下一首",
                        tint = if (index < items.lastIndex) Color.White else Color.White.copy(alpha = 0.3f),
                        modifier = Modifier.size(32.dp)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "切到后台或锁屏会自动停止",
                color = Color.White.copy(alpha = 0.35f),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/** 进度条：拖动时用本地值，松手才 seek，避免每帧都去动解码器。 */
@Composable
private fun MediaProgressBar(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit
) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val total = durationMs.coerceAtLeast(1L)
    val progress = if (dragging) dragValue else (positionMs.toFloat() / total).coerceIn(0f, 1f)

    Slider(
        value = progress,
        onValueChange = {
            dragging = true
            dragValue = it
        },
        onValueChangeFinished = {
            onSeek((dragValue * total).toLong())
            dragging = false
        },
        colors = SliderDefaults.colors(
            thumbColor = WeChatColors.Green,
            activeTrackColor = WeChatColors.Green,
            inactiveTrackColor = Color.White.copy(alpha = 0.25f)
        )
    )
}

/** 切后台 / 锁屏 / 离开页面都停止播放并释放明文缓存。 */
@Composable
private fun bindPlaybackLifecycle(
    controller: PlaybackController,
    onBackground: () -> Unit = {}
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // 回调每次组合都是新的 lambda，用 rememberUpdatedState 让观察者始终拿到最新那份
    val currentOnBackground by rememberUpdatedState(onBackground)
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // 先释放再上报位置：release 里会把真实播放头捞一次，位置不会停在几百毫秒前
                controller.release()
                currentOnBackground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.release()
        }
    }
}

/**
 * 播放视频时把状态栏、导航栏一起收起来（沉浸式）。
 *
 * 不做这一步，窗口内容区就只到系统栏为止：Surface 再怎么等比缩放，
 * 屏幕顶部和底部那两条也永远是黑的——看起来就像「画面被压缩在中间」。
 * 交给 `WindowInsetsController` 统一处理：它在新系统上走 decorFitsSystemWindows，
 * 在老系统上退化成 SYSTEM_UI_FLAG 那一套，minSdk 26 也照样生效。
 *
 * 离开页面时把系统栏和布局方式还原，列表页的 Scaffold 才能继续按安全区排版。
 */
@Composable
private fun ImmersiveWindowEffect() {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity) {
        val window = activity?.window
        if (window == null) return@DisposableEffect onDispose { }
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        WindowCompat.setDecorFitsSystemWindows(window, false)
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            WindowCompat.setDecorFitsSystemWindows(window, true)
        }
    }
}

/** 从 Compose 的 Context 往上找到宿主 Activity。 */
private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (true) {
        if (current is Activity) return current
        val wrapper = current as? ContextWrapper ?: return null
        current = wrapper.baseContext
    }
}
