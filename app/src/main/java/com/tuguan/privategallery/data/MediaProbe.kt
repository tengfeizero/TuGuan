package com.tuguan.privategallery.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File

/** 这台设备解不了这个编码 / 不认识这个容器。消息直接给用户看。 */
class UnsupportedMediaException(message: String) : Exception(message)

/**
 * 导入时的探测：判断文件类型、读出时长与尺寸、抽一帧（或内嵌封面）当缩略图，
 * 并且**在导入前**就确认这台设备有没有对应解码器。
 *
 * 最后这点很重要：AC3、DTS、WMA、RMVB 这类编码系统里没有解码器，
 * 如果先收进加密库再发现播不了，用户看到的是「导入成功但黑屏」，
 * 想删还得进图管里删。所以在门口就拦住，并明确告诉他原因。
 */
object MediaProbe {

    data class Result(
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Long = 0L,
        val thumbnail: Bitmap? = null
    )

    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "amr", "mid", "mka")
    private val VIDEO_EXT = setOf("mp4", "m4v", "mkv", "webm", "3gp", "ts", "mov", "avi", "flv", "mpg", "mpeg")

    /** 依 MIME 判类型，拿不到 MIME 时退回扩展名；都不认识返回 null。 */
    fun kindOf(mime: String?, fileName: String): MediaKind? {
        MediaKind.fromMime(mime)?.let { return it }
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            in IMAGE_EXT -> MediaKind.IMAGE
            in AUDIO_EXT -> MediaKind.AUDIO
            in VIDEO_EXT -> MediaKind.VIDEO
            else -> null
        }
    }

    /**
     * 拿不到 MIME 时按扩展名补一个标准 MIME。
     *
     * 这个值会写进元数据，导出时用来决定文件名后缀：留着 `application/octet-stream`
     * 会导出成 `xxx.octet-stream`，别人打不开。
     */
    fun mimeGuess(fileName: String): String? =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "avif" -> "image/avif"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            "opus" -> "audio/opus"
            "wav" -> "audio/wav"
            "amr" -> "audio/amr"
            "mid" -> "audio/midi"
            "mka" -> "audio/x-matroska"
            "mp4" -> "video/mp4"
            "m4v" -> "video/x-m4v"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "ts" -> "video/mp2t"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "flv" -> "video/x-flv"
            "mpg", "mpeg" -> "video/mpeg"
            else -> null
        }

    /**
     * 确认系统有能解这个文件的轨道。没有就抛 [UnsupportedMediaException]。
     *
     * 只要求「至少有一条可解的音轨或视频轨」：某些 MKV 里会带一条
     * 冷门音轨（比如 DTS），但视频轨是 H.264，这种应该照常能看。
     */
    fun ensureDecodable(file: File, kind: MediaKind) {
        if (kind == MediaKind.IMAGE) return

        val extractor = MediaExtractor()
        try {
            try {
                extractor.setDataSource(file.absolutePath)
            } catch (e: Exception) {
                throw UnsupportedMediaException("无法识别这个文件的封装格式")
            }
            if (extractor.trackCount == 0) {
                throw UnsupportedMediaException("文件里没有找到可播放的轨道")
            }

            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (index in 0 until extractor.trackCount) {
                val format = try {
                    extractor.getTrackFormat(index)
                } catch (_: Exception) {
                    continue
                }
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val relevant = if (kind == MediaKind.AUDIO) mime.startsWith("audio/") else mime.startsWith("video/")
                if (!relevant) continue
                if (codecs.findDecoderForFormat(format) != null) return
            }
            throw UnsupportedMediaException(
                if (kind == MediaKind.AUDIO) "这台设备没有能解这个音频编码的解码器" else "这台设备没有能解这个视频编码的解码器"
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    /** 读尺寸、时长与缩略图。图片走 BitmapFactory，音视频走 [MediaMetadataRetriever]。 */
    fun probe(file: File, kind: MediaKind, thumbSize: Int): Result = when (kind) {
        MediaKind.IMAGE -> probeImage(file, thumbSize)
        MediaKind.AUDIO -> probeWithRetriever(file, kind, thumbSize)
        MediaKind.VIDEO -> probeWithRetriever(file, kind, thumbSize)
    }

    private fun probeImage(file: File, thumbSize: Int): Result {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw UnsupportedMediaException("这张图片无法解码")
        }
        return Result(
            width = bounds.outWidth,
            height = bounds.outHeight,
            thumbnail = decodeSampled(file, thumbSize)
        )
    }

    private fun probeWithRetriever(file: File, kind: MediaKind, thumbSize: Int): Result {
        val retriever = MediaMetadataRetriever()
        try {
            try {
                retriever.setDataSource(file.absolutePath)
            } catch (e: Exception) {
                throw UnsupportedMediaException("无法读取这个文件的媒体信息")
            }

            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L

            var width = 0
            var height = 0
            if (kind == MediaKind.VIDEO) {
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                // 竖屏视频常以「横向码流 + 旋转标记」存储，按旋转交换宽高，进度条与封面才对得上
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
                if (rotation == 90 || rotation == 270) {
                    val swap = width
                    width = height
                    height = swap
                }
            }

            val thumbnail = when (kind) {
                MediaKind.VIDEO -> videoFrame(retriever, thumbSize)
                MediaKind.AUDIO -> audioCover(retriever, thumbSize)
                MediaKind.IMAGE -> null
            }
            return Result(width, height, duration, thumbnail)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 视频取首帧：优先用同步帧（解码最快），拿不到再退到「任意一帧」。 */
    private fun videoFrame(retriever: MediaMetadataRetriever, thumbSize: Int): Bitmap? {
        val frame = runCatching {
            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull() ?: runCatching {
            retriever.getFrameAtTime(1_000_000L)
        }.getOrNull() ?: return null
        return scale(frame, thumbSize)
    }

    /** 音频取内嵌封面；没有封面返回 null，列表里就用音符图标兜底。 */
    private fun audioCover(retriever: MediaMetadataRetriever, thumbSize: Int): Bitmap? {
        val bytes = runCatching { retriever.embeddedPicture }.getOrNull() ?: return null
        val cover = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            ?: return null
        return scale(cover, thumbSize)
    }

    private fun scale(source: Bitmap, target: Int): Bitmap {
        if (target <= 0) return source
        val longest = maxOf(source.width, source.height)
        if (longest <= target) return source
        val ratio = target.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(
            source,
            maxOf(1, (source.width * ratio).toInt()),
            maxOf(1, (source.height * ratio).toInt()),
            true
        )
        if (scaled !== source) source.recycle()
        return scaled
    }

    private fun decodeSampled(file: File, targetSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        if (targetSize > 0) {
            while (bounds.outWidth / sample > targetSize || bounds.outHeight / sample > targetSize) {
                sample *= 2
            }
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            BitmapFactory.decodeFile(file.absolutePath, options)
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
