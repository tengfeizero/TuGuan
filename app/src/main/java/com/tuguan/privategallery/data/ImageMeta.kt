package com.tuguan.privategallery.data

/**
 * 一张私密图片的元数据。
 * 真正的文件以随机 id 命名并加密存放在 App 私有目录，displayName 只是用户看到的名字。
 */
data class ImageMeta(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val size: Long,
    val addedAt: Long
)
