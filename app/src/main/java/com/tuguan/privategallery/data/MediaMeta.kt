package com.tuguan.privategallery.data

/** 私密库里的条目类型。列表筛选、播放方式、导出 MIME 都按它分派。 */
enum class MediaKind {
    IMAGE,
    AUDIO,
    VIDEO;

    companion object {
        fun fromName(value: String?): MediaKind =
            entries.firstOrNull { it.name == value } ?: IMAGE

        /** MIME 前缀判断；拿不到 MIME 时由 [MediaProbe] 用扩展名兜底。 */
        fun fromMime(mime: String?): MediaKind? = when {
            mime == null -> null
            mime.startsWith("image/") -> IMAGE
            mime.startsWith("audio/") -> AUDIO
            mime.startsWith("video/") -> VIDEO
            else -> null
        }
    }
}

/**
 * 文件夹：同一类型（图片 / 音频 / 视频）下的虚拟归类，只改元数据里的归属关系，媒体本体文件不动。
 *
 * [parentId] 为空表示这个分类的顶层文件夹，否则挂在另一个同类型文件夹下面，
 * 于是可以像系统文件系统一样一层层套下去（`2024 / 旅行 / 海边`）。
 */
data class MediaFolder(
    val id: String,
    val name: String,
    val kind: MediaKind,
    val createdAt: Long,
    val parentId: String? = null
)

/**
 * 一条私密媒体的元数据。
 * 真正的文件以随机 id 命名并加密存放在 App 私有目录，displayName 只是用户看到的名字。
 *
 * [width] / [height] 记录原始像素尺寸：图片查看页要靠它算「适配屏幕」与「1:1」的缩放上下限，
 * 存下来就不必为了拿尺寸先解密整张图。[durationMs] 供音视频进度条使用，图片为 0。
 * [folderId] 指向所属文件夹，空表示还在「未归类」里等整理。
 */
data class MediaMeta(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val kind: MediaKind,
    val size: Long,
    val addedAt: Long,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val folderId: String? = null
) {
    val isImage: Boolean get() = kind == MediaKind.IMAGE
    val isAudio: Boolean get() = kind == MediaKind.AUDIO
    val isVideo: Boolean get() = kind == MediaKind.VIDEO

    /** 导出时的默认文件名：没有扩展名就按类型补一个。 */
    fun suggestedFileName(): String {
        if (displayName.contains('.')) return displayName
        val ext = when (kind) {
            MediaKind.IMAGE -> "jpg"
            MediaKind.AUDIO -> mimeType.substringAfter('/', "mp3")
            MediaKind.VIDEO -> mimeType.substringAfter('/', "mp4")
        }
        return "$displayName.$ext"
    }
}

/** 列表里显示的时长：`3:07` / `1:02:33`；不足一秒或未知返回空串。 */
fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return ""
    val totalSeconds = durationMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}
