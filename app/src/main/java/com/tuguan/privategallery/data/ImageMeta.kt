package com.tuguan.privategallery.data

/**
 * 一张私密图片的元数据。
 * 真正的文件以随机 id 命名并加密存放在 App 私有目录，displayName 只是用户看到的名字。
 *
 * [width] / [height] 记录原始像素尺寸：查看页要靠它算「适配屏幕」与「1:1」的缩放上下限，
 * 存下来就不必为了拿尺寸先解密整张图。
 */
data class ImageMeta(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val size: Long,
    val addedAt: Long,
    val width: Int = 0,
    val height: Int = 0
)
