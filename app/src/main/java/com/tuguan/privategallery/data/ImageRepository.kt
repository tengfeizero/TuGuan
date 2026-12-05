package com.tuguan.privategallery.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.util.LruCache
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class ImportResult(
    val imported: Int,
    val sourceDeleted: Int,
    val sourceNotDeleted: Int,
    val failed: Int
)

/**
 * 图片仓库：所有文件放在 Context.filesDir 下，外部应用和系统相册无法扫描到。
 * 文件名使用随机 UUID，元数据单独保存在 metadata.json。
 */
class ImageRepository(private val context: Context) {

    private val crypto = CryptoManager()
    private val mutex = Mutex()

    private val imageDir = File(context.filesDir, "images").apply { if (!exists()) mkdirs() }
    private val metaFile = File(context.filesDir, "metadata.json")

    // 内存缓存：解密解码很贵，缩略图反复滑动和大图来回查看都走缓存。
    // 容量取进程可用内存的 1/8，按 Bitmap 字节数计入。
    private val bitmapCache = object : LruCache<String, Bitmap>(
        maxOf(4 * 1024 * 1024, (Runtime.getRuntime().maxMemory() / 8).toInt())
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    suspend fun getAll(): List<ImageMeta> = withContext(Dispatchers.IO) {
        mutex.withLock { readMetaLocked().sortedByDescending { it.addedAt } }
    }

    suspend fun importPhotos(uris: List<Uri>): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0
        var deleted = 0
        var notDeleted = 0
        var failed = 0

        for (uri in uris) {
            var tempFile: File? = null
            try {
                val displayName = queryDisplayName(uri) ?: "图片_${System.currentTimeMillis()}.jpg"
                val mimeType = context.contentResolver.getType(uri) ?: "image/jpeg"

                val plain = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalArgumentException("无法读取该图片")
                if (plain.isEmpty()) throw IllegalArgumentException("图片内容为空")

                val encrypted = crypto.encrypt(plain)
                val id = UUID.randomUUID().toString()

                tempFile = File(imageDir, "$id.tmp")
                FileOutputStream(tempFile).use { out ->
                    out.write(encrypted)
                    out.flush()
                    out.fd.sync()
                }

                val finalFile = File(imageDir, "$id.enc")
                if (!tempFile.renameTo(finalFile)) throw IllegalStateException("保存加密文件失败")
                tempFile = null

                val meta = ImageMeta(
                    id = id,
                    displayName = displayName,
                    mimeType = mimeType,
                    size = plain.size.toLong(),
                    addedAt = System.currentTimeMillis()
                )

                mutex.withLock {
                    val list = readMetaLocked().toMutableList()
                    list.add(meta)
                    writeMetaLocked(list)
                }

                imported++

                // 只有确认写入成功后才删除原文件，避免丢失照片。
                if (deleteSource(uri)) deleted++ else notDeleted++
            } catch (e: Exception) {
                failed++
                tempFile?.delete()
            }
        }

        ImportResult(imported, deleted, notDeleted, failed)
    }

    suspend fun export(id: String, target: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val file = File(imageDir, "$id.enc")
            if (!file.exists()) return@withContext false
            val plain = crypto.decrypt(file.readBytes())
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
            File(imageDir, "$id.enc").delete()
        } else false
    }

    suspend fun loadBitmap(id: String, thumbnail: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        val key = if (thumbnail) "thumb:$id" else "fit:$id"
        synchronized(bitmapCache) { bitmapCache.get(key) }?.let { return@withContext it }
        try {
            val file = File(imageDir, "$id.enc")
            if (!file.exists()) return@withContext null
            val plain = crypto.decrypt(file.readBytes())
            val bitmap = decodeSampled(plain, if (thumbnail) 240 else 2048)
            if (bitmap != null) synchronized(bitmapCache) { bitmapCache.put(key, bitmap) }
            bitmap
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 查看大图时按原始像素解码，不降采样、不按屏幕密度缩放。
     * 只有内存不足时才退回 2048 采样，避免整张图显示不出来。
     */
    suspend fun loadOriginalBitmap(id: String): Bitmap? = withContext(Dispatchers.IO) {
        val key = "orig:$id"
        synchronized(bitmapCache) { bitmapCache.get(key) }?.let { return@withContext it }
        val file = File(imageDir, "$id.enc")
        if (!file.exists()) return@withContext null
        val plain = try {
            crypto.decrypt(file.readBytes())
        } catch (e: Exception) {
            return@withContext null
        }
        val bitmap = try {
            BitmapFactory.decodeByteArray(
                plain, 0, plain.size,
                BitmapFactory.Options().apply {
                    inSampleSize = 1
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            )
        } catch (e: OutOfMemoryError) {
            decodeSampled(plain, 2048)
        } catch (e: Exception) {
            null
        }
        if (bitmap != null) synchronized(bitmapCache) { bitmapCache.put(key, bitmap) }
        bitmap
    }

    /**
     * 查看大图：一次解密分两段回调——先回预览图（并带上原图像素尺寸），再回原图。
     * 避免预览与原图各自把大文件解密一遍。回调切回主线程执行。
     */
    suspend fun loadForViewer(
        id: String,
        onPreview: (Bitmap, Int, Int) -> Unit,
        onFull: (Bitmap) -> Unit
    ) {
        val cachedFull = withContext(Dispatchers.IO) {
            synchronized(bitmapCache) { bitmapCache.get("orig:$id") }
        }
        if (cachedFull != null) {
            onFull(cachedFull)
            return
        }

        val prepared = withContext(Dispatchers.IO) {
            val file = File(imageDir, "$id.enc")
            if (!file.exists()) return@withContext null
            val plain = try {
                crypto.decrypt(file.readBytes())
            } catch (e: Exception) {
                return@withContext null
            }

            // 只解码文件头部拿原始像素尺寸，代价可忽略；缩放模型以原图尺寸为准。
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(plain, 0, plain.size, bounds)

            val preview = synchronized(bitmapCache) { bitmapCache.get("fit:$id") }
                ?: decodeSampled(plain, 2048)?.also {
                    synchronized(bitmapCache) { bitmapCache.put("fit:$id", it) }
                }
            Triple(bounds.outWidth, bounds.outHeight, preview) to plain
        } ?: return

        val (origW, origH, preview) = prepared.first
        val plain = prepared.second
        if (preview != null && origW > 0 && origH > 0) {
            withContext(Dispatchers.Main) { onPreview(preview, origW, origH) }
        }

        val full = withContext(Dispatchers.IO) {
            try {
                BitmapFactory.decodeByteArray(
                    plain, 0, plain.size,
                    BitmapFactory.Options().apply {
                        inSampleSize = 1
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                )
            } catch (e: OutOfMemoryError) {
                decodeSampled(plain, 2048)
            } catch (e: Exception) {
                null
            }
        }
        if (full != null) {
            withContext(Dispatchers.IO) {
                synchronized(bitmapCache) { bitmapCache.put("orig:$id", full) }
            }
            onFull(full)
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
