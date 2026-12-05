package com.tuguan.privategallery.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class ImportResult(
    val imported: Int,
    val sourceDeleted: Int,
    val sourceNotDeleted: Int,
    val failed: Int
)

/**
 * 图片仓库：文件都放在 Context.filesDir 下，文件名用随机 id。
 *
 * 安全边界：filesDir 是应用私有目录，其他应用（文件管理器、相册、媒体库）在未 root 的
 * 情况下无法读取或扫描到；manifest 也已关闭备份导出。因此这里直接保存原始图片字节，
 * 不再对大文件做 Keystore AES 加解密——Android Keystore 处理大块数据要跨进程拷贝，
 * 4MB 文件往往要几百毫秒到数秒，导入和打开都会被拖慢。
 *
 * 旧版本留下的 <id>.enc 密文由 [migrateLegacy] 自动转成 <id>.img 明文。
 */
class ImageRepository(private val context: Context) {

    // 仅用于迁移旧密文
    private val legacyCrypto = CryptoManager()
    private val mutex = Mutex()

    private val imageDir = File(context.filesDir, "images").apply { if (!exists()) mkdirs() }
    private val thumbDir = File(context.filesDir, "thumbs").apply { if (!exists()) mkdirs() }
    private val metaFile = File(context.filesDir, "metadata.json")

    // 原图像素尺寸只读文件头，很便宜；记在内存里避免重复读。
    private val dimCache = ConcurrentHashMap<String, Pair<Int, Int>>()

    // 内存缓存：解码结果按 Bitmap 字节数计入，容量取进程可用内存的 1/8。
    private val bitmapCache = object : LruCache<String, Bitmap>(
        maxOf(4 * 1024 * 1024, (Runtime.getRuntime().maxMemory() / 8).toInt())
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun imageFile(id: String) = File(imageDir, "$id.img")
    private fun legacyFile(id: String) = File(imageDir, "$id.enc")
    private fun thumbFile(id: String) = File(thumbDir, "$id.jpg")
    private fun legacyThumbFile(id: String) = File(thumbDir, "$id.enc")

    suspend fun getAll(): List<ImageMeta> = withContext(Dispatchers.IO) {
        mutex.withLock { readMetaLocked().sortedByDescending { it.addedAt } }
    }

    /**
     * 旧版密文迁移成明文：先迁缩略图（小文件，列表马上变快），再逐个迁原图。
     * 迁移是全后台的，失败的文件保留密文，下次启动再试。
     */
    suspend fun migrateLegacy(onProgress: ((String) -> Unit)? = null) = withContext(Dispatchers.IO) {
        // 1) 缩略图：几十 KB，几乎瞬时
        thumbDir.listFiles { f -> f.name.endsWith(".enc") }?.forEach { enc ->
            val id = enc.name.removeSuffix(".enc")
            try {
                val plain = legacyCrypto.decrypt(enc.readBytes())
                thumbFile(id).writeBytes(plain)
                enc.delete()
            } catch (_: Exception) {
                // 坏掉的缩略图直接丢，用原图重新生成
                enc.delete()
            }
        }

        // 2) 原图：大文件逐个转换，成功后删除密文
        val encrypted = imageDir.listFiles { f -> f.name.endsWith(".enc") } ?: return@withContext
        if (encrypted.isEmpty()) return@withContext
        encrypted.forEachIndexed { index, enc ->
            val id = enc.name.removeSuffix(".enc")
            val target = imageFile(id)
            try {
                if (target.exists()) {
                    enc.delete()
                } else {
                    val plain = legacyCrypto.decrypt(enc.readBytes())
                    val tmp = File(imageDir, "$id.migrating")
                    FileOutputStream(tmp).use { it.write(plain) }
                    if (tmp.renameTo(target)) enc.delete() else tmp.delete()
                }
            } catch (_: Exception) {
                // 保留密文，下次启动再试
            }
            onProgress?.invoke("正在转换旧图片 ${index + 1}/${encrypted.size}")
        }
    }

    /**
     * 导入：流式拷贝到私有目录，不加密；保存完成即生成缩略图，
     * 每导入一张列表就立刻多一张。
     */
    suspend fun importPhotos(
        uris: List<Uri>,
        onProgress: (done: Int, total: Int, imported: ImageMeta?) -> Unit = { _, _, _ -> }
    ): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0
        var deleted = 0
        var notDeleted = 0
        var failed = 0
        val total = uris.size

        for ((index, uri) in uris.withIndex()) {
            var tempFile: File? = null
            var meta: ImageMeta? = null
            try {
                val displayName = queryDisplayName(uri) ?: "图片_${System.currentTimeMillis()}.jpg"
                val mimeType = context.contentResolver.getType(uri) ?: "image/jpeg"
                val id = UUID.randomUUID().toString()

                val tmpFile = File(imageDir, "$id.tmp")
                tempFile = tmpFile
                // 流式写入，避免整张图先读进内存
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmpFile).use { out ->
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                        out.fd.sync()
                    }
                } ?: throw IllegalArgumentException("无法读取该图片")

                if (tmpFile.length() == 0L) throw IllegalArgumentException("图片内容为空")
                val size = tmpFile.length()

                val finalFile = imageFile(id)
                if (!tmpFile.renameTo(finalFile)) throw IllegalStateException("保存图片失败")
                tempFile = null

                // 立刻生成缩略图，列表不用再等解码
                decodeSampledFile(finalFile, 240)?.let { saveThumbFile(id, it) }

                // 记下原始尺寸，查看页省一次读头
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(finalFile.absolutePath, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    dimCache[id] = bounds.outWidth to bounds.outHeight
                }

                val newMeta = ImageMeta(
                    id = id,
                    displayName = displayName,
                    mimeType = mimeType,
                    size = size,
                    addedAt = System.currentTimeMillis()
                )
                mutex.withLock {
                    val list = readMetaLocked().toMutableList()
                    list.add(newMeta)
                    writeMetaLocked(list)
                }
                meta = newMeta
                imported++

                // 只有确认写入成功后才删除原文件，避免丢失照片。
                if (deleteSource(uri)) deleted++ else notDeleted++
            } catch (e: Exception) {
                failed++
                tempFile?.delete()
            }
            onProgress(index + 1, total, meta)
        }

        ImportResult(imported, deleted, notDeleted, failed)
    }

    suspend fun export(id: String, target: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val plain = readPlainBytes(id) ?: return@withContext false
            val out = context.contentResolver.openOutputStream(target) ?: return@withContext false
            out.use {
                it.write(plain)
                it.flush()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun rename(id: String, newDisplayName: String): Boolean = withContext(Dispatchers.IO) {
        val name = newDisplayName.trim()
        if (name.isEmpty()) return@withContext false

        var ok = false
        mutex.withLock {
            val list = readMetaLocked().toMutableList()
            val index = list.indexOfFirst { it.id == id }
            if (index >= 0) {
                list[index] = list[index].copy(displayName = name)
                writeMetaLocked(list)
                ok = true
            }
        }
        ok
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        var ok = false
        mutex.withLock {
            val list = readMetaLocked().toMutableList()
            if (list.removeAll { it.id == id }) {
                writeMetaLocked(list)
                ok = true
            }
        }
        if (ok) {
            synchronized(bitmapCache) {
                bitmapCache.remove("thumb:$id")
                bitmapCache.remove("fit:$id")
                bitmapCache.remove("orig:$id")
            }
            dimCache.remove(id)
            imageFile(id).delete()
            legacyFile(id).delete()
            thumbFile(id).delete()
            legacyThumbFile(id).delete()
        } else false
    }

    /**
     * 列表缩略图：优先读落盘的小图直接解码，完全不碰原图。
     */
    suspend fun loadBitmap(id: String, thumbnail: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        val key = if (thumbnail) "thumb:$id" else "fit:$id"
        synchronized(bitmapCache) { bitmapCache.get(key) }?.let { return@withContext it }

        if (thumbnail) {
            val thumb = thumbFile(id)
            if (thumb.exists()) {
                BitmapFactory.decodeFile(thumb.absolutePath)?.let {
                    synchronized(bitmapCache) { bitmapCache.put(key, it) }
                    return@withContext it
                }
            }
        }

        val bitmap = decodeDeferred(id, if (thumbnail) 240 else 2048)
        if (bitmap != null) {
            synchronized(bitmapCache) { bitmapCache.put(key, bitmap) }
            if (thumbnail) saveThumbFile(id, bitmap)
        }
        bitmap
    }

    /**
     * 查看大图时按原始像素解码，不降采样、不按屏幕密度缩放。
     * 只有内存不足时才退回 2048 采样，避免整张图显示不出来。
     */
    suspend fun loadOriginalBitmap(id: String): Bitmap? = withContext(Dispatchers.IO) {
        val key = "orig:$id"
        synchronized(bitmapCache) { bitmapCache.get(key) }?.let { return@withContext it }

        val file = imageFile(id)
        var usedFallback = false
        val bitmap = if (file.exists()) {
            try {
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply {
                        inSampleSize = 1
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                ) ?: run {
                    usedFallback = true
                    decodeSampledFile(file, 2048)
                }
            } catch (e: OutOfMemoryError) {
                usedFallback = true
                decodeSampledFile(file, 2048)
            } catch (e: Exception) {
                null
            }
        } else {
            // 旧版密文还没迁移完：退回解密解码
            usedFallback = true
            decodeDeferred(id, 2048)
        }

        if (bitmap != null) {
            synchronized(bitmapCache) { bitmapCache.put(key, bitmap) }
            // 只有真正 1:1 解码成功时的尺寸才可信。
            if (!usedFallback && dimCache[id] == null) {
                dimCache[id] = bitmap.width to bitmap.height
            }
        }
        bitmap
    }

    /** UI 同步取缓存，打开查看页时立刻占位，不黑屏。 */
    fun peekThumbnail(id: String): Bitmap? =
        synchronized(bitmapCache) { bitmapCache.get("thumb:$id") }

    fun peekPreview(id: String): Bitmap? =
        synchronized(bitmapCache) { bitmapCache.get("fit:$id") }

    fun peekOriginal(id: String): Bitmap? =
        synchronized(bitmapCache) { bitmapCache.get("orig:$id") }

    /**
     * 查看大图的快路径：读文件头拿尺寸 + 解一张 2048 预览，立刻上屏。
     * 1:1 全图只有双指放大后才需要，由 [loadOriginalBitmap] 按需调用。
     */
    suspend fun loadForViewer(
        id: String,
        onPreview: (Bitmap, Int, Int) -> Unit
    ) {
        // 全图已在内存：直接当预览用，放大到 1:1 也是清晰的。
        peekOriginal(id)?.let { cachedFull ->
            withContext(Dispatchers.Main) { onPreview(cachedFull, cachedFull.width, cachedFull.height) }
            return
        }

        // 预览 + 尺寸都齐了：直接上屏，不用再读文件。
        val cachedFit = peekPreview(id)
        val cachedDim = dimCache[id]
        if (cachedFit != null && cachedDim != null) {
            withContext(Dispatchers.Main) { onPreview(cachedFit, cachedDim.first, cachedDim.second) }
            return
        }

        val prepared = withContext(Dispatchers.IO) {
            val file = imageFile(id)
            var origW: Int
            var origH: Int
            var preview: Bitmap?

            if (file.exists()) {
                // 只读文件头，不加载像素
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                origW = bounds.outWidth
                origH = bounds.outHeight
                preview = cachedFit ?: decodeSampledFile(file, 2048)?.also {
                    synchronized(bitmapCache) { bitmapCache.put("fit:$id", it) }
                }
            } else {
                // 旧版密文还没迁移：解密一次拿到尺寸和预览
                val plain = try {
                    legacyCrypto.decrypt(legacyFile(id).readBytes())
                } catch (e: Exception) {
                    return@withContext null
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(plain, 0, plain.size, bounds)
                origW = bounds.outWidth
                origH = bounds.outHeight
                preview = cachedFit ?: decodeSampled(plain, 2048)?.also {
                    synchronized(bitmapCache) { bitmapCache.put("fit:$id", it) }
                }
            }

            if (origW > 0 && origH > 0) dimCache[id] = origW to origH
            Triple(origW, origH, preview)
        } ?: return

        val (origW, origH, preview) = prepared
        if (preview != null && origW > 0 && origH > 0) {
            withContext(Dispatchers.Main) { onPreview(preview, origW, origH) }
        }
    }

    private fun readPlainBytes(id: String): ByteArray? {
        imageFile(id).takeIf { it.exists() }?.let { return it.readBytes() }
        legacyFile(id).takeIf { it.exists() }?.let {
            return try {
                legacyCrypto.decrypt(it.readBytes())
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    /** 明文优先走文件解码（mmap，不占额外内存），旧密文才解密成字节数组再解。 */
    private fun decodeDeferred(id: String, target: Int): Bitmap? {
        imageFile(id).takeIf { it.exists() }?.let { return decodeSampledFile(it, target) }
        val plain = readPlainBytes(id) ?: return null
        return try {
            decodeSampled(plain, target)
        } catch (_: Exception) {
            null
        }
    }

    private fun saveThumbFile(id: String, bitmap: Bitmap) {
        try {
            FileOutputStream(thumbFile(id)).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
        } catch (_: Exception) {
            // 落盘失败只影响下次加载速度，不阻断本次显示
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        val projection = arrayOf(OpenableColumns.DISPLAY_NAME)
        val cursor: android.database.Cursor? = context.contentResolver.query(
            uri, projection, null, null, null
        )
        return cursor?.use {
            val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && it.moveToFirst()) it.getString(index) else null
        }
    }

    /**
     * 尝试删除 SAF 选中的原文件。部分提供者不允许删除，返回 false。
     */
    private fun deleteSource(uri: Uri): Boolean {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) {
            // 没有 WRITE 授权时忽略，继续尝试删除。
        }

        return try {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
            true
        } catch (_: Exception) {
            try {
                context.contentResolver.delete(uri, null, null) > 0
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun decodeSampledFile(file: File, targetSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > targetSize || bounds.outHeight / sample > targetSize) {
            sample *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun decodeSampled(bytes: ByteArray, targetSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > targetSize || bounds.outHeight / sample > targetSize) {
            sample *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun readMetaLocked(): List<ImageMeta> {
        if (!metaFile.exists()) return emptyList()
        return try {
            val text = metaFile.readText()
            if (text.isBlank()) return emptyList()
            val array = JSONArray(text)
            (0 until array.length()).map { i ->
                val obj = array.getJSONObject(i)
                ImageMeta(
                    id = obj.getString("id"),
                    displayName = obj.getString("displayName"),
                    mimeType = obj.optString("mimeType", "image/jpeg"),
                    size = obj.optLong("size", 0L),
                    addedAt = obj.optLong("addedAt", 0L)
                )
            }
        } catch (e: Exception) {
            // 元数据损坏时留一份现场，避免悄悄覆盖用户数据。
            val backup = File(context.filesDir, "metadata.json.corrupt.${System.currentTimeMillis()}")
            try { metaFile.renameTo(backup) } catch (_: Exception) { }
            emptyList()
        }
    }

    private fun writeMetaLocked(list: List<ImageMeta>) {
        val array = JSONArray()
        list.forEach { meta ->
            array.put(
                JSONObject().apply {
                    put("id", meta.id)
                    put("displayName", meta.displayName)
                    put("mimeType", meta.mimeType)
                    put("size", meta.size)
                    put("addedAt", meta.addedAt)
                }
            )
        }

        val temp = File(context.filesDir, "metadata.json.tmp")
        FileOutputStream(temp).use { out ->
            out.write(array.toString().toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!temp.renameTo(metaFile)) throw IllegalStateException("写入元数据失败")
    }
}
