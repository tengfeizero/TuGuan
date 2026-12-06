package com.tuguan.privategallery.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tuguan.privategallery.data.DecryptingMediaSource
import com.tuguan.privategallery.data.MediaMeta

/**
 * 音频 / 视频共用的播放控制器。
 *
 * 数据来源是 [DecryptingMediaSource]：`MediaPlayer` 需要什么偏移的字节，就当场解一块给它，
 * 磁盘上不会出现明文临时文件（这是上一版方案 A 与现在的根本区别）。
 *
 * 三条退出路径都会走到 [release]，保证明文块缓存与 DEK 副本一起消失：
 * 用户返回、切后台 / 锁屏（`ON_STOP`）、锁屏清内存（KeyVault 清键后读不到数据）。
 */
class PlaybackController(private val context: Context) {

    private var player: MediaPlayer? = null
    private var source: DecryptingMediaSource? = null
    private var focusRequest: AudioFocusRequest? = null
    private var attributes: AudioAttributes? = null

    /** 当前挂在播放器上的是哪一条，用来区分「同一文件被释放后重开」和「换片」。 */
    private var currentId: String? = null

    var prepared by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** 播完当前这一条时回调，用来顺序播下一条。 */
    var onCompleted: (() -> Unit)? = null

    /** 是否已经挂了播放器（可能还在 prepare 中）。用来避免准备过程中被重复点击又开一路。 */
    val attached: Boolean get() = player != null

    fun play(
        meta: MediaMeta,
        dataSource: DecryptingMediaSource,
        surface: Surface?,
        /** 首次打开自动开播；从后台回来重新准备时不自动响，避免在公共场合突然出声。 */
        autoStart: Boolean = true,
        /** 重新准备时把播放头放回原处，用户看到的是「停在刚才那一秒」，而不是被打回开头。 */
        startAtMs: Long = 0L
    ) {
        release()
        prepared = false
        playing = false
        positionMs = startAtMs.coerceAtLeast(0L)
        durationMs = meta.durationMs
        error = null
        source = dataSource
        currentId = meta.id

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(
                if (meta.isVideo) AudioAttributes.CONTENT_TYPE_MOVIE
                else AudioAttributes.CONTENT_TYPE_MUSIC
            )
            .build()
        this.attributes = attributes

        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(attributes)
            surface?.let { mp.setSurface(it) }
            mp.setDataSource(dataSource)
            mp.setOnPreparedListener {
                prepared = true
                if (it.duration > 0) durationMs = it.duration.toLong()
                if (meta.isVideo) {
                    // 视频保持比例居中，不要被 SurfaceView 拉变形
                    it.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                }
                if (startAtMs > 0L) {
                    val target = startAtMs.coerceAtMost(durationMs.coerceAtLeast(0L))
                    runCatching { it.seekTo(target.toInt()) }
                    positionMs = target
                }
                if (autoStart) {
                    it.start()
                    playing = true
                    requestFocus(attributes)
                }
            }
            mp.setOnCompletionListener {
                playing = false
                prepared = true
                positionMs = it.duration.toLong().coerceAtLeast(0L)
                abandonFocus()
                onCompleted?.invoke()
            }
            mp.setOnErrorListener { _, what, extra ->
                error = "播放失败（$what / $extra）"
                playing = false
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            error = e.message ?: "无法播放这个文件"
            release()
        }
    }

    /**
     * 界面统一走这个入口，把「已准备 / 换片 / 从后台回来」三种情况分开处理。
     *
     * 之所以要在这里判断：`ON_STOP` 已经 [release] 过了，回到前台时播放器是空的。
     * 如果不管三七二十一重新 [play]，用户会被打回 `0:00`；如果直接忽略，界面会留一个按不动的播放键。
     *
     * @param resumeAtMs 从后台回来时要接回的位置；首次打开或换片传 `null`。
     * @return 数据源是否被接管。返回 `false` 表示同一个文件已经在放，调用方要自己 `close()` 掉这个多余的数据源。
     */
    fun attach(
        meta: MediaMeta,
        dataSource: DecryptingMediaSource,
        surface: Surface?,
        resumeAtMs: Long?
    ): Boolean {
        if (player != null && currentId == meta.id) {
            return false
        }
        if (resumeAtMs != null) {
            // 从后台 / 锁屏回来：接回原位置但不出声。用户按一下播放才继续，
            // 免得在会议室、地铁里突然响起来。
            val total = durationMs
            val atEnd = total > 0 && resumeAtMs >= total - 500
            play(meta, dataSource, surface, autoStart = false, startAtMs = if (atEnd) 0L else resumeAtMs)
            return true
        }
        play(meta, dataSource, surface, autoStart = true)
        return true
    }

    fun toggle() {
        val mp = player ?: return
        if (!prepared) return
        if (mp.isPlaying) pause() else {
            // 从后台回来是「已准备但没开播」的状态，手动按播放时要重新拿一次音频焦点
            attributes?.let { requestFocus(it) }
            mp.start()
            playing = true
        }
    }

    fun pause() {
        val mp = player ?: return
        if (mp.isPlaying) {
            // 先记下当前位置再暂停：暂停之后 currentPosition 仍可读，但这样更稳
            runCatching { positionMs = mp.currentPosition.toLong() }
            mp.pause()
            playing = false
        }
    }

    fun seekTo(ms: Long) {
        val mp = player ?: return
        if (!prepared) return
        val target = ms.coerceIn(0L, durationMs.coerceAtLeast(0L))
        mp.seekTo(target.toInt())
        positionMs = target
    }

    /**
     * 进度条轮询用。
     *
     * 只在真的在播时才读：播完之后 `currentPosition` 会回到 0，如果照读，
     * 进度条会在结束时突然弹回开头（看起来像「没播过」）。结束位置由完成回调负责定格。
     */
    fun syncPosition() {
        val mp = player ?: return
        if (!prepared || !mp.isPlaying) return
        runCatching { positionMs = mp.currentPosition.toLong() }
    }

    fun release() {
        // 释放前把真实位置捞一次：轮询是 250ms 一次，刚播的那几百毫秒可能还没同步过来
        player?.let { mp ->
            if (prepared && runCatching { mp.isPlaying }.getOrDefault(false)) {
                runCatching { positionMs = mp.currentPosition.toLong() }
            }
        }
        val mp = player
        player = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        source?.let { runCatching { it.close() } } // close 会清掉块缓存并清零 DEK 副本
        source = null
        abandonFocus()
        prepared = false
        playing = false
    }

    // ---------------------------------------------------------------- 音频焦点

    private fun requestFocus(attributes: AudioAttributes) {
        val manager = context.getSystemService(AudioManager::class.java) ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                // 来电、别的 App 抢焦点时立刻暂停：私密内容不该在别人通话里继续放
                if (change <= AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause()
            }
            .build()
        focusRequest = request
        runCatching { manager.requestAudioFocus(request) }
    }

    private fun abandonFocus() {
        val request = focusRequest ?: return
        focusRequest = null
        val manager = context.getSystemService(AudioManager::class.java) ?: return
        runCatching { manager.abandonAudioFocusRequest(request) }
    }
}
