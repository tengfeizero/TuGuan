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
import javax.crypto.SecretKey

data class ImportResult(
    val imported: Int,
    val sourceDeleted: Int,
    val sourceNotDeleted: Int,
    val failed: Int,
    /** 被拒绝的原因（编码不受支持等），给用户一句人话。 */
    val rejected: List<String> = emptyList()
)

/**
 * 导入进度。
 *
 * 同时给出「第几个文件」和「写了多少字节」：前者用来告诉用户还剩几个，
 * 后者才是进度条该走的东西——只按文件数算的话，一个 3GB 的视频会让进度条
 * 从 0% 一直定在那里几分钟，看起来就像卡死了。
 *
 * [bytesTotal] 为 0 表示这份来源查不到总大小（某些 SAF 提供方不给 SIZE），
 * 此时界面应显示「不确定进度」而不是一条不动的条。
 */
data class ImportProgress(
    val doneFiles: Int,
    val totalFiles: Int,
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
    val currentName: String? = null,
    /** 刚导入完成的那一条，用于让列表立刻长出新条目；导入中为 null。 */
    val meta: MediaMeta? = null
)

/** 目录树里一条待导入的媒体：[dirSegments] 是相对所选根目录的层级名（含根目录本身）。 */
private data class TreeMediaEntry(
    val uri: Uri,
    val dirSegments: List<String>,
    val displayName: String,
    val mimeType: String,
    /** 目录列表里读到的字节数；未知（提供方不给）时为 0。 */
    val size: Long = 0L
)

/**
 * 私密媒体仓库：图片、音频、视频统一走一套信封加密存储。
 *
 * 存储方案：媒体本体用 32 字节的 DEK 做 AES-256-GCM，DEK 本身由 Android Keystore 里的
 * KEK 包裹（见 [KeyVault]）。data 目录被整包拷走只是密文，没有 TEE 里的 KEK 就解不开。
 *
 * 文件格式是 [Container] 的 `TG02` 分块容器：播放器能按偏移只解一块，
 * 所以音视频不必先解密到临时文件，磁盘上自始至终只有密文。
 *
 * 目录结构：
 * - `files/images/<id>.img`  媒体本体（`TG02` 密文，历史图片可能是 `TG01`）
 * - `files/thumbs/<id>.jpg`  列表缩略图 240px（密文，内容为 JPEG）：
 *   图片是降采样图，视频是首帧，音频是内嵌封面（没有则为空、显示音符）
 * - `files/previews/<id>.jpg` 图片查看用预览 2048px（密文，首次查看时生成）
 * - `files/keys/dek.wrapped` KEK 包裹后的 DEK
 * - `files/metadata.json`    索引：文件夹列表 + 条目（显示名、类型、时长、所属文件夹）
 *
 * 旧版本遗留的 `<id>.enc`（Keystore 直加密）与 `<id>.img`（明文）由 [migrate] 自动转换。
 * 旧版 `metadata.json` 是纯数组，读入时按「无文件夹」兼容。
 */
class MediaRepository(private val context: Context) {

    // 仅用于迁移旧版「Keystore 直加密」文件
    private val legacyCrypto = CryptoManager()
    private val mutex = Mutex()

    private val imageDir = File(context.filesDir, "images").apply { if (!exists()) mkdirs() }
    private val thumbDir = File(context.filesDir, "thumbs").apply { if (!exists()) mkdirs() }
    private val previewDir = File(context.filesDir, "previews").apply { if (!exists()) mkdirs() }
    private val metaFile = File(context.filesDir, "metadata.json")

    // 原图像素尺寸：优先来自元数据，避免为了算缩放上限去解密整张图。
    private val dimCache = ConcurrentHashMap<String, Pair<Int, Int>>()

    // 解码结果缓存，按 Bitmap 字节数计入，容量取进程可用内存的 1/8。
    private val bitmapCache = object : LruCache<String, Bitmap>(
        maxOf(4 * 1024 * 1024, (Runtime.getRuntime().maxMemory() / 8).toInt())
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** 密钥不可用时的提示；为空表示正常。 */
    @Volatile
    var keyProblem: String? = null
        private set

    init {
        KeyVault.init(context)
        SessionGuard.register { purgeSessionMemory() }
    }

    private fun imageFile(id: String) = File(imageDir, "$id.img")
    private fun legacyImageFile(id: String) = File(imageDir, "$id.enc")
    private fun thumbFile(id: String) = File(thumbDir, "$id.jpg")
    private fun legacyThumbFile(id: String) = File(thumbDir, "$id.enc")
    private fun previewFile(id: String) = File(previewDir, "$id.jpg")

    suspend fun getAll(): List<MediaMeta> = withContext(Dispatchers.IO) {
        val list = mutex.withLock { readIndexLocked().items }
        list.forEach { meta ->
            if (meta.width > 0 && meta.height > 0) dimCache[meta.id] = meta.width to meta.height
        }
        list.sortedByDescending { it.addedAt }
    }

    suspend fun getFolders(): List<MediaFolder> = withContext(Dispatchers.IO) {
        mutex.withLock { readIndexLocked().folders }
            .sortedWith(compareBy({ it.kind.name }, { it.createdAt }, { it.name }))
    }

    // ---------------------------------------------------------------- 迁移

    /**
     * 把历史版本的文件统一成当前容器格式。全部在后台跑，失败的文件保留原样下次再试。
     *
     * 三种来源：
     * 1. `<id>.enc`  Keystore 直加密（最早的版本）-> 解密后重新用 DEK 加密
     * 2. `<id>.img`  明文（上一个版本）-> 原地重新加密
     * 3. 明文缩略图 -> 原地重新加密
     */
    suspend fun migrate(onProgress: ((String) -> Unit)? = null) = withContext(Dispatchers.IO) {
        val key = try {
            KeyVault.dataKey()
        } catch (e: Exception) {
            keyProblem = e.message ?: "加密密钥暂不可用"
            return@withContext
        }

        // 清掉上次中断留下的临时文件；若剩有 .old 备份而主文件缺失，说明上个版本交换到一半，
        // 先把备份恢复回去，绝不留下「两个文件都没有」的状态。
        listOf(imageDir, thumbDir, previewDir).forEach { dir ->
            dir.listFiles()?.forEach { f ->
                val name = f.name
                when {
                    name.endsWith(".part") || name.endsWith(".tmp") || name.endsWith(".reenc") -> f.delete()
                    name.endsWith(".old") -> {
                        val base = File(dir, name.removeSuffix(".old"))
                        if (base.exists()) f.delete() else f.renameTo(base)
                    }
                }
            }
        }

        val dimUpdates = HashMap<String, Pair<Int, Int>>()

        // 1) 旧版 Keystore 密文：缩略图（小）先来，原图（大）随后
        thumbDir.listFiles { f -> f.name.endsWith(".enc") }?.forEach { enc ->
            val id = enc.name.removeSuffix(".enc")
            try {
                val plain = legacyCrypto.decrypt(enc.readBytes())
                EnvelopeCrypto.encryptBytesToFile(key, plain, thumbFile(id))
                enc.delete()
            } catch (_: Exception) {
                // 坏掉的缩略图直接丢，稍后从原图重建
                enc.delete()
            }
        }

        val legacyImages = imageDir.listFiles { f -> f.name.endsWith(".enc") } ?: emptyArray()
        legacyImages.forEachIndexed { index, enc ->
            val id = enc.name.removeSuffix(".enc")
            onProgress?.invoke("正在转换旧文件 ${index + 1}/${legacyImages.size}")
            try {
                val plain = legacyCrypto.decrypt(enc.readBytes())
                val dims = boundsOf(plain)
                EnvelopeCrypto.encryptBytesToFile(key, plain, imageFile(id))
                enc.delete()
                if (dims != null) dimUpdates[id] = dims
            } catch (_: Exception) {
                // 保留密文，下次启动再试
            }
        }

        // 2) 上一个版本的明文原图：流式重加密，避免整张读进内存
        val plainImages = imageDir.listFiles { f ->
            f.name.endsWith(".img") && !EnvelopeCrypto.isEnvelope(f)
        } ?: emptyArray()
        plainImages.forEachIndexed { index, plain ->
            val id = plain.name.removeSuffix(".img")
            onProgress?.invoke("正在加密旧文件 ${index + 1}/${plainImages.size}")
            try {
                boundsOf(plain)?.let { dimUpdates[id] = it }
                val staged = File(imageDir, "$id.reenc")
                EnvelopeCrypto.encryptFileToFile(key, plain, staged)
                if (!swapIn(plain, staged)) staged.delete()
            } catch (_: Exception) {
                File(imageDir, "$id.reenc").delete()
            }
        }

        // 3) 明文缩略图
        thumbDir.listFiles { f ->
            f.name.endsWith(".jpg") && !EnvelopeCrypto.isEnvelope(f)
        }?.forEach { plain ->
            try {
                val staged = File(thumbDir, "${plain.name}.reenc")
                EnvelopeCrypto.encryptFileToFile(key, plain, staged)
                if (!swapIn(plain, staged)) staged.delete()
            } catch (_: Exception) {
            }
        }

        if (dimUpdates.isNotEmpty()) applyDims(dimUpdates)
    }

    /** 把迁移过程中读到的尺寸补进元数据，下次打开查看页就不必再解密。 */
    private suspend fun applyDims(updates: Map<String, Pair<Int, Int>>) {
        mutex.withLock {
            val index = readIndexLocked()
            var changed = false
            val next = index.items.map { meta ->
                val dims = updates[meta.id]
                if (dims != null && (meta.width != dims.first || meta.height != dims.second)) {
                    changed = true
                    meta.copy(width = dims.first, height = dims.second)
                } else {
                    meta
                }
            }
            if (changed) writeIndexLocked(index.copy(items = next))
        }
        updates.forEach { (id, dims) -> dimCache[id] = dims }
    }

    /**
     * 用已加密完成的 [staged] 替换原文件 [original]：
     * 先把旧文件改名成 `.old`，新文件就位后才删备份。任一步失败都回滚，
     * 不会出现「旧的已经删了、新的又没到位」这种丢文件状态。
     */
    private fun swapIn(original: File, staged: File): Boolean {
        val backup = File(original.parentFile, original.name + ".old")
        backup.delete()
        if (!original.renameTo(backup)) return false
        if (staged.renameTo(original)) {
            backup.delete()
            return true
        }
        backup.renameTo(original)
        return false
    }

    // ---------------------------------------------------------------- 导入

    /**
     * 导入：先把源文件流式落到临时文件（探测与抽帧都要可随机读的明文），
     * 确认这台设备能解之后再流式加密成 `TG02`，最后删掉临时明文。
     *
     * 顺序有意为之：**先判断能不能播，再决定收不收**。
     * 否则会出现「导入成功但黑屏」，用户还得自己进图管删掉。
     * 只有全部成功后才删除用户的原文件。
     */
    suspend fun importMedia(
        uris: List<Uri>,
        folderId: String? = null,
        onProgress: (ImportProgress) -> Unit = {}
    ): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0
        var deleted = 0
        var notDeleted = 0
        var failed = 0
        val rejected = mutableListOf<String>()
        val total = uris.size

        val key = try {
            KeyVault.dataKey()
        } catch (e: KeyUnavailableException) {
            keyProblem = e.message
            return@withContext ImportResult(0, 0, 0, total)
        } catch (e: Exception) {
            keyProblem = "加密密钥暂不可用"
            return@withContext ImportResult(0, 0, 0, total)
        }

        // 先把每个文件的大小问清楚，进度条才有分母。查不到的按 0 计，
        // 全查不到时 bytesTotal 为 0，界面会自动退回「不确定进度」。
        val sizes = uris.map { querySize(it) ?: 0L }
        val totalBytes = sizes.sum()

        var baseBytes = 0L
        for ((index, uri) in uris.withIndex()) {
            var meta: MediaMeta? = null
            val name = queryDisplayName(uri) ?: "第 ${index + 1} 个文件"
            val size = sizes[index]
            val base = baseBytes
            var lastPush = 0L

            fun report(fraction: Float, done: Int = index, finished: MediaMeta? = null) {
                val now = android.os.SystemClock.uptimeMillis()
                // 一秒几百次回调会把主线程刷爆，掐到约 15fps；每个文件结束那一次必须报，否则进度条走不到头
                if (finished == null && now - lastPush < 66) return
                lastPush = now
                onProgress(
                    ImportProgress(
                        doneFiles = done,
                        totalFiles = total,
                        bytesDone = base + (size * fraction.coerceIn(0f, 1f)).toLong(),
                        bytesTotal = totalBytes,
                        currentName = name,
                        meta = finished
                    )
                )
            }

            report(0f)
            try {
                meta = importOne(uri, folderId, key) { fraction -> report(fraction) }
                imported++
                // 确认落盘成功后才删除原文件，避免丢数据
                if (deleteSource(uri)) deleted++ else notDeleted++
            } catch (e: UnsupportedMediaException) {
                failed++
                rejected.add(e.message ?: "不支持的文件")
            } catch (e: Exception) {
                failed++
            }
            report(1f, done = index + 1, finished = meta)
            baseBytes += size
        }

        ImportResult(imported, deleted, notDeleted, failed, rejected)
    }

    /**
     * 导入整个文件夹（SAF 目录树）：递归遍历所选目录，把里面能认出来的图片 / 音频 / 视频
     * 全部导入，并**按原目录结构在库里建好对应的子文件夹**。
     *
     * 也就是说用户不必「先建文件夹再导入」：选中 `相册/2024/旅行`，库里就会长出同名层级。
     * 目录里的非媒体文件（文档、压缩包、`.thumbnails` 之类）直接跳过，不计数、不下载。
     *
     * 文件夹是分类型的，所以同一层目录会按内容在各自分类下各建一个同名文件夹：
     * 一个混放照片和视频的「旅行」会同时出现在「图片」和「视频」两个分类里。
     *
     * @param removeSource 导入成功后是否删除原文件；整目录导入时默认交给用户选，
     *   因为这个动作会清空一整个目录，误操作代价太大。
     */
    suspend fun importTree(
        treeUri: Uri,
        baseFolderId: String? = null,
        removeSource: Boolean = false,
        onProgress: (ImportProgress) -> Unit = {}
    ): ImportResult = withContext(Dispatchers.IO) {
        var imported = 0
        var deleted = 0
        var notDeleted = 0
        var failed = 0
        val rejected = mutableListOf<String>()

        val key = try {
            KeyVault.dataKey()
        } catch (e: KeyUnavailableException) {
            keyProblem = e.message
            return@withContext ImportResult(0, 0, 0, 0)
        } catch (e: Exception) {
            keyProblem = "加密密钥暂不可用"
            return@withContext ImportResult(0, 0, 0, 0)
        }

        // 扫描阶段没有任何进展可报，先推一个「在扫目录」的空进度，界面据此显示不确定进度条
        onProgress(ImportProgress(0, 0))
        val entries = collectTreeMedia(treeUri)
        val total = entries.size
        if (total == 0) {
            return@withContext ImportResult(0, 0, 0, 0, listOf("这个文件夹里没有可导入的图片 / 音频 / 视频"))
        }
        val totalBytes = entries.sumOf { it.size }

        // 只在用户正停留在某个文件夹里时，才把它当作镜像结构的落点（且要求类型一致）
        val baseKind = baseFolderId?.let { fid ->
            mutex.withLock { readIndexLocked().folders.firstOrNull { it.id == fid }?.kind }
        }
        val folderCache = HashMap<String, String?>()

        suspend fun ensureFolder(kind: MediaKind, segments: List<String>): String? {
            val cacheKey = kind.name + "/" + segments.joinToString("/")
            if (folderCache.containsKey(cacheKey)) return folderCache[cacheKey]
            val id = if (segments.isEmpty()) {
                baseFolderId.takeIf { baseKind == kind }
            } else {
                val parent = ensureFolder(kind, segments.dropLast(1))
                createFolderLocked(segments.last(), kind, parent)?.id
            }
            folderCache[cacheKey] = id
            return id
        }

        var baseBytes = 0L
        entries.forEachIndexed { index, entry ->
            val base = baseBytes
            val size = entry.size
            var lastPush = 0L

            fun report(fraction: Float, done: Int = index) {
                val now = android.os.SystemClock.uptimeMillis()
                if (done <= index && now - lastPush < 66) return
                lastPush = now
                onProgress(
                    ImportProgress(
                        doneFiles = done,
                        totalFiles = total,
                        bytesDone = base + (size * fraction.coerceIn(0f, 1f)).toLong(),
                        bytesTotal = totalBytes,
                        currentName = entry.displayName
                    )
                )
            }

            report(0f)
            try {
                val kind = MediaProbe.kindOf(entry.mimeType, entry.displayName)
                    ?: throw UnsupportedMediaException("不认识的文件类型：${entry.displayName}")
                val targetFolder = ensureFolder(kind, entry.dirSegments)
                importOne(entry.uri, targetFolder, key, entry.displayName, entry.mimeType) { fraction ->
                    report(fraction)
                }
                imported++
                if (removeSource) {
                    if (deleteSource(entry.uri)) deleted++ else notDeleted++
                }
            } catch (e: UnsupportedMediaException) {
                failed++
                if (rejected.size < 8) rejected.add(e.message ?: "不支持的文件")
            } catch (e: Exception) {
                failed++
            }
            report(1f, done = index + 1)
            baseBytes += size
        }

        ImportResult(imported, deleted, notDeleted, failed, rejected)
    }

    /**
     * 导入单个文件：落临时文件 -> 探测 -> 加密 -> 写索引。
     * 失败时自己清掉临时文件与半成品密文，再把异常抛给调用方决定怎么计数。
     *
     * [onFileProgress] 报的是**这个文件自己的**进度（0~1），不是全批进度：
     * 复制占前 45%，加密占后 55%（两者的耗时大致是这个比例），
     * 由调用方折算成整批的字节数，进度条才能真正走起来。
     */
    private suspend fun importOne(
        uri: Uri,
        folderId: String?,
        key: SecretKey,
        displayNameHint: String? = null,
        mimeHint: String? = null,
        onFileProgress: ((fraction: Float) -> Unit)? = null
    ): MediaMeta {
        val displayName = displayNameHint
            ?: queryDisplayName(uri)
            ?: "媒体_${System.currentTimeMillis()}"
        val mimeType = mimeHint?.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
            ?: context.contentResolver.getType(uri)?.takeIf { it != "application/octet-stream" }
            ?: MediaProbe.mimeGuess(displayName)
            ?: "application/octet-stream"
        val kind = MediaProbe.kindOf(mimeType, displayName)
            ?: throw UnsupportedMediaException("不认识的文件类型：$displayName")
        val id = UUID.randomUUID().toString()
        var tempFile: File? = null
        try {
            val tmp = File(imageDir, "$id.tmp")
            tempFile = tmp
            // 复制阶段自己数着字节走，不用 copyTo：否则中途一点进展都报不出来
            val expected = querySize(uri) ?: 0L
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        copied += read
                        if (expected > 0L) {
                            onFileProgress?.invoke(COPY_SHARE * (copied.toFloat() / expected).coerceIn(0f, 1f))
                        }
                    }
                    out.flush()
                    out.fd.sync()
                }
            } ?: throw IllegalArgumentException("无法读取该文件")

            if (tmp.length() == 0L) throw IllegalArgumentException("文件内容为空")
            val plainSize = tmp.length()

            // 先探测：解不了的编码在这里就被拦下，不会写进加密库
            MediaProbe.ensureDecodable(tmp, kind)
            val probe = MediaProbe.probe(tmp, kind, THUMB_SIZE)

            // 流式加密（内存占用恒定），成功后明文只剩这几十毫秒的生命
            EnvelopeCrypto.encryptFileToFile(key, tmp, imageFile(id)) { done ->
                if (plainSize > 0L) {
                    val ratio = (done.toFloat() / plainSize).coerceIn(0f, 1f)
                    onFileProgress?.invoke(COPY_SHARE + (1f - COPY_SHARE) * ratio)
                }
            }
            probe.thumbnail?.let { saveThumb(id, it) }
            tmp.delete()
            tempFile = null

            val newMeta = MediaMeta(
                id = id,
                displayName = displayName,
                mimeType = mimeType,
                kind = kind,
                size = plainSize,
                addedAt = System.currentTimeMillis(),
                width = maxOf(probe.width, 0),
                height = maxOf(probe.height, 0),
                durationMs = probe.durationMs,
                folderId = folderId
            )
            var stored = newMeta
            mutex.withLock {
                val index = readIndexLocked()
                // 目标文件夹必须存在且同类型，否则退回未归类，避免挂到幽灵文件夹上
                val validFolder = folderId?.takeIf { fid ->
                    index.folders.any { it.id == fid && it.kind == kind }
                }
                stored = newMeta.copy(folderId = validFolder)
                writeIndexLocked(index.copy(items = index.items + stored))
            }
            if (stored.width > 0 && stored.height > 0) {
                dimCache[id] = stored.width to stored.height
            }
            return stored
        } catch (e: Throwable) {
            tempFile?.delete()
            // 清掉可能写了一半的密文与缩略图，避免留下没有元数据的孤儿文件
            imageFile(id).delete()
            thumbFile(id).delete()
            throw e
        }
    }

    // ---------------------------------------------------------------- 导出 / 改名 / 删除

    /**
     * 正在进行导出的文件 id。
     *
     * 导出是「先解一块、再写一块」的流式过程，中途把密文删掉会让后面的块直接读不到，
     * 用户拿到一个半截文件还以为导出成功了。所以导出期间 id 落在这张表里，
     * [delete] 会拒绝，界面据此把删除入口置灰。
     */
    private val exportingIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun isExporting(id: String): Boolean = id in exportingIds

    /**
     * 导出：按块流式解密写出，并按已写字节数回报进度。
     *
     * 以前是「整包解密成 ByteArray 再写」，对图片没问题，但视频动辄几百 MB 会直接 OOM，
     * 所以这里改成逐块写，内存占用与文件大小无关。
     *
     * @param onProgress 第一个参数是已写字节数，第二个是总字节数（未知时为 0）。
     */
    suspend fun export(
        id: String,
        target: Uri,
        onProgress: (written: Long, total: Long) -> Unit = { _, _ -> }
    ): Boolean = withContext(Dispatchers.IO) {
        // 同一个文件同时导两份既没意义，也会互相踩目标流
        if (!exportingIds.add(id)) return@withContext false
        try {
            val key = KeyVault.dataKey()
            val out = context.contentResolver.openOutputStream(target) ?: return@withContext false
            out.use { sink ->
                val file = imageFile(id)
                val header = Container.readHeader(file)
                if (header != null) {
                    val total = header.plainLength
                    onProgress(0L, total)
                    // 3 GB 的片子有 3000 多块：每块都回调一次会把主线程的进度条刷穿，
                    // 所以按 1% 节流，界面上看不出区别，开销却小两个数量级。
                    val step = (total / 100).coerceAtLeast(1L)
                    var written = 0L
                    var reported = 0L
                    Container.Reader(file, key, header).use { reader ->
                        for (block in 0 until header.blockCount) {
                            val plain = reader.readBlock(block)
                            sink.write(plain)
                            written += plain.size
                            if (written - reported >= step || written >= total) {
                                reported = written
                                onProgress(written, total)
                            }
                        }
                    }
                } else if (file.exists()) {
                    val total = file.length()
                    onProgress(0L, total)
                    sink.write(file.readBytes())
                    onProgress(total, total)
                } else {
                    val legacy = legacyImageFile(id)
                    if (!legacy.exists()) return@withContext false
                    val plain = legacyCrypto.decrypt(legacy.readBytes())
                    onProgress(0L, plain.size.toLong())
                    sink.write(plain)
                    onProgress(plain.size.toLong(), plain.size.toLong())
                }
                sink.flush()
            }
            true
        } catch (e: Exception) {
            false
        } finally {
            // 无论成功失败都要放行，否则这个文件以后永远删不掉
            exportingIds.remove(id)
        }
    }

    suspend fun rename(id: String, newDisplayName: String): Boolean = withContext(Dispatchers.IO) {
        val name = newDisplayName.trim()
        if (name.isEmpty()) return@withContext false

        var ok = false
        mutex.withLock {
            val index = readIndexLocked()
            val list = index.items.toMutableList()
            val i = list.indexOfFirst { it.id == id }
            if (i >= 0) {
                list[i] = list[i].copy(displayName = name)
                writeIndexLocked(index.copy(items = list))
                ok = true
            }
        }
        ok
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        // 导出中不允许删：密文一删，正在写的导出会断在半截
        if (id in exportingIds) return@withContext false
        var ok = false
        mutex.withLock {
            val index = readIndexLocked()
            val list = index.items.toMutableList()
            if (list.removeAll { it.id == id }) {
                writeIndexLocked(index.copy(items = list))
                ok = true
            }
        }
        if (ok) {
            evict(id)
            imageFile(id).delete()
            legacyImageFile(id).delete()
            thumbFile(id).delete()
            legacyThumbFile(id).delete()
            previewFile(id).delete()
        }
        ok
    }

    // ---------------------------------------------------------------- 文件夹

    /**
     * 新建文件夹。[parentId] 为空表示建在该分类的根层，否则建在指定文件夹下面，
     * 于是文件夹可以像系统文件系统一样一层层套下去。
     *
     * 父文件夹必须存在且同类型，层级深度也有上限（[MAX_FOLDER_DEPTH]）：
     * 无限套娃只会在手机小屏上把自己绕晕。
     */
    suspend fun createFolder(
        name: String,
        kind: MediaKind,
        parentId: String? = null
    ): MediaFolder? = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@withContext null
        createFolderLocked(trimmed, kind, parentId)
    }

    private suspend fun createFolderLocked(
        name: String,
        kind: MediaKind,
        parentId: String?
    ): MediaFolder? {
        val folder = MediaFolder(
            id = UUID.randomUUID().toString(),
            name = name,
            kind = kind,
            createdAt = System.currentTimeMillis(),
            parentId = parentId
        )
        return mutex.withLock {
            val index = readIndexLocked()
            val parent = parentId?.let { pid -> index.folders.firstOrNull { it.id == pid } }
            // 父文件夹被删掉 / 类型不符时不落盘，避免挂在一个看不见的节点上
            if (parentId != null && (parent == null || parent.kind != kind)) return@withLock null
            if (depthOf(index.folders, parentId) >= MAX_FOLDER_DEPTH) return@withLock null
            // 同一位置下重名不拦，用户可能想分两个「截图」；只保证 id 唯一
            writeIndexLocked(index.copy(folders = index.folders + folder))
            folder
        }
    }

    /** 从 [id] 往上数到顶层：顶层返回 0，每多一层 +1。用于限制嵌套深度。 */
    private fun depthOf(folders: List<MediaFolder>, id: String?): Int =
        FolderTree.depthOf(folders, id)

    suspend fun renameFolder(id: String, newName: String): Boolean = withContext(Dispatchers.IO) {
        val name = newName.trim()
        if (name.isEmpty()) return@withContext false
        var ok = false
        mutex.withLock {
            val index = readIndexLocked()
            val list = index.folders.toMutableList()
            val i = list.indexOfFirst { it.id == id }
            if (i >= 0) {
                list[i] = list[i].copy(name = name)
                writeIndexLocked(index.copy(folders = list))
                ok = true
            }
        }
        ok
    }

    /**
     * 删除文件夹：连同它下面的子文件夹一起删除，
     * 所有受影响的条目退回「未归类」，媒体本体一个都不动。
     */
    suspend fun deleteFolder(id: String): Boolean = withContext(Dispatchers.IO) {
        var removed = 0
        mutex.withLock {
            val index = readIndexLocked()
            if (index.folders.none { it.id == id }) return@withLock
            val doomed = subtreeIds(index.folders, id)
            writeIndexLocked(
                index.copy(
                    folders = index.folders.filterNot { it.id in doomed },
                    items = index.items.map {
                        if (it.folderId != null && it.folderId in doomed) it.copy(folderId = null) else it
                    }
                )
            )
            removed = doomed.size
        }
        removed > 0
    }

    /** [rootId] 及其所有后代的 id（含自身），删除整棵子树时用。 */
    fun subtreeIds(folders: List<MediaFolder>, rootId: String): Set<String> =
        FolderTree.subtreeIds(folders, rootId)

    /** 把条目移进 / 移出文件夹。目标文件夹不存在或类型不符时视为移出。 */
    suspend fun moveToFolder(mediaId: String, folderId: String?): Boolean = withContext(Dispatchers.IO) {
        var ok = false
        mutex.withLock {
            val index = readIndexLocked()
            val item = index.items.firstOrNull { it.id == mediaId } ?: return@withLock
            val target = folderId?.let { fid -> index.folders.firstOrNull { it.id == fid } }
            val nextFolder = target?.takeIf { it.kind == item.kind }?.id
            writeIndexLocked(
                index.copy(items = index.items.map {
                    if (it.id == mediaId) it.copy(folderId = nextFolder) else it
                })
            )
            ok = true
        }
        ok
    }

    private fun evict(id: String) {
        synchronized(bitmapCache) {
            bitmapCache.remove("thumb:$id")
            bitmapCache.remove("fit:$id")
            bitmapCache.remove("orig:$id")
        }
        dimCache.remove(id)
    }

    // ---------------------------------------------------------------- 读取

    /** 列表缩略图：解的是几百 KB 的加密缩略图，不碰原文件。 */
    suspend fun loadBitmap(id: String, thumbnail: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        val key = if (thumbnail) "thumb:$id" else "fit:$id"
        synchronized(bitmapCache) { bitmapCache.get(key) }?.let { return@withContext it }

        val bitmap: Bitmap? = if (thumbnail) {
            loadThumb(id) ?: buildThumb(id)
        } else {
            buildPreviewBitmap(id)
        }

        if (bitmap != null) synchronized(bitmapCache) { bitmapCache.put(key, bitmap) }
        bitmap
    }

    private fun loadThumb(id: String): Bitmap? {
        val file = thumbFile(id)
        if (file.exists() && EnvelopeCrypto.isEnvelope(file)) {
            decodeEnvelope(file, 0)?.let { return it }
        }
        // 旧版明文缩略图 / 旧版 Keystore 密文缩略图（迁移完成前仍要能显示）
        readPlainFile(thumbFile(id))?.let { bytes ->
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        readPlainFile(legacyThumbFile(id))?.let { bytes ->
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        return null
    }

    /** 缩略图缺失时从原文件现解一张并落盘，只发生一次（只对图片有意义）。 */
    private fun buildThumb(id: String): Bitmap? {
        val plain = readOriginalBytes(id) ?: return null
        val bitmap = decodeSampled(plain, THUMB_SIZE) ?: return null
        saveThumb(id, bitmap)
        return bitmap
    }

    /**
     * 查看大图时按原始像素解码，不降采样、不按屏幕密度缩放。
     * 只有内存不足时才退回 2048 采样，避免整张图显示不出来。
     */
    suspend fun loadOriginalBitmap(id: String): Bitmap? = withContext(Dispatchers.IO) {
        val key = "orig:$id"
        synchronized(bitmapCache) { bitmapCache.get(key) }?.let { return@withContext it }

        val plain = readOriginalBytes(id) ?: return@withContext null
        val bitmap = decodeFull(plain)
        if (bitmap != null) {
            synchronized(bitmapCache) { bitmapCache.put(key, bitmap) }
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
     * 查看页快路径：尺寸取自元数据，预览图是独立的 2048 加密小文件，
     * 解它只要几十毫秒；1:1 原图由 [loadOriginalBitmap] 在放大时才解码。
     */
    suspend fun loadForViewer(id: String, onPreview: (Bitmap, Int, Int) -> Unit) {
        peekOriginal(id)?.let { full ->
            withContext(Dispatchers.Main) { onPreview(full, full.width, full.height) }
            return
        }

        // 预览已解码 + 尺寸已知：直接上屏
        peekPreview(id)?.let { fit ->
            dimsOf(id)?.let { dims ->
                withContext(Dispatchers.Main) { onPreview(fit, dims.first, dims.second) }
                return
            }
        }

        val prepared = withContext(Dispatchers.IO) { buildPreview(id) } ?: return
        withContext(Dispatchers.Main) { onPreview(prepared.first, prepared.second, prepared.third) }
    }

    /**
     * 打开播放数据源：返回一个「按偏移解密」的 [DecryptingMediaSource]，
     * 交给 `MediaPlayer.setDataSource`。磁盘上不会出现明文临时文件。
     *
     * 只支持 `TG02`：旧版 `TG01` 是整文件一个 tag，没法随机读，播放不了。
     */
    suspend fun openPlaybackSource(id: String): DecryptingMediaSource? = withContext(Dispatchers.IO) {
        try {
            val file = imageFile(id)
            val header = Container.readHeader(file) ?: return@withContext null
            KeyVault.init(context)
            DecryptingMediaSource(file, KeyVault.dekCopy(), header)
        } catch (e: KeyUnavailableException) {
            keyProblem = e.message
            null
        } catch (_: Exception) {
            null
        }
    }

    /** 组装查看页预览：优先解预览小文件，尺寸未知时才解密原图。 */
    private suspend fun buildPreview(id: String): Triple<Bitmap, Int, Int>? {
        val dims = dimsOf(id)
        val cached = peekPreview(id)

        if (cached != null && dims != null) {
            return Triple(cached, dims.first, dims.second)
        }

        // 尺寸已知 -> 只解预览小文件，几百 KB
        if (dims != null) {
            val file = previewFile(id)
            if (file.exists() && EnvelopeCrypto.isEnvelope(file)) {
                decodeEnvelope(file, 0)?.let {
                    synchronized(bitmapCache) { bitmapCache.put("fit:$id", it) }
                    return Triple(it, dims.first, dims.second)
                }
            }
        }

        // 尺寸未知或预览文件缺失：解密原图一次，同时补齐尺寸与预览文件
        val plain = readOriginalBytes(id) ?: return null
        val bounds = boundsOf(plain)
        val w = bounds?.first ?: 0
        val h = bounds?.second ?: 0
        val bitmap = decodeSampled(plain, PREVIEW_SIZE) ?: return null

        if (w > 0 && h > 0) {
            dimCache[id] = w to h
            applyDims(mapOf(id to (w to h)))
            savePreview(id, bitmap)
        }
        synchronized(bitmapCache) { bitmapCache.put("fit:$id", bitmap) }
        // 尺寸拿不到时退回位图自身的尺寸：至少能正常显示，只是放大到 1:1 的精度受限
        val shownW = if (w > 0) w else bitmap.width
        val shownH = if (h > 0) h else bitmap.height
        return Triple(bitmap, shownW, shownH)
    }

    private fun buildPreviewBitmap(id: String): Bitmap? {
        val dims = dimsOf(id)
        if (dims != null) {
            val file = previewFile(id)
            if (file.exists() && EnvelopeCrypto.isEnvelope(file)) {
                decodeEnvelope(file, 0)?.let { return it }
            }
        }
        val plain = readOriginalBytes(id) ?: return null
        val bitmap = decodeSampled(plain, PREVIEW_SIZE)
        if (bitmap != null) {
            boundsOf(plain)?.let { dimsCacheSet(id, it) }
            savePreview(id, bitmap)
        }
        return bitmap
    }

    private fun dimsCacheSet(id: String, dims: Pair<Int, Int>) {
        dimCache[id] = dims
    }

    private fun dimsOf(id: String): Pair<Int, Int>? = dimCache[id]

    // ---------------------------------------------------------------- 字节读取

    /** 读出原文件明文：兼容 `TG02`、`TG01`、旧版明文、旧版 Keystore 密文四种形态。 */
    private fun readOriginalBytes(id: String): ByteArray? {
        val key = try {
            KeyVault.dataKey()
        } catch (e: Exception) {
            keyProblem = e.message ?: "加密密钥暂不可用"
            return null
        }

        val file = imageFile(id)
        if (file.exists()) {
            try {
                return if (EnvelopeCrypto.isEnvelope(file)) {
                    EnvelopeCrypto.decryptFile(key, file)
                } else {
                    file.readBytes()
                }
            } catch (_: Exception) {
                return null
            }
        }

        val legacy = legacyImageFile(id)
        if (legacy.exists()) {
            return try {
                legacyCrypto.decrypt(legacy.readBytes())
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    /** 读未加密的小文件（旧版缩略图过渡期用）。 */
    private fun readPlainFile(file: File): ByteArray? {
        if (!file.exists() || EnvelopeCrypto.isEnvelope(file)) return null
        return try {
            file.readBytes()
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- 写入辅助

    private fun saveThumb(id: String, bitmap: Bitmap) {
        try {
            val key = KeyVault.dataKey()
            EnvelopeCrypto.writeEncrypted(key, thumbFile(id)) { buffer ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 85, buffer)
            }
        } catch (_: Exception) {
            // 落盘失败只影响下次加载速度，不阻断本次显示
        }
    }

    private fun savePreview(id: String, bitmap: Bitmap) {
        try {
            val key = KeyVault.dataKey()
            EnvelopeCrypto.writeEncrypted(key, previewFile(id)) { buffer ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, buffer)
            }
        } catch (_: Exception) {
            // 同上：预览文件是可选的加速缓存
        }
    }

    // ---------------------------------------------------------------- 解码辅助

    private fun decodeEnvelope(file: File, targetSize: Int): Bitmap? {
        val plain = try {
            EnvelopeCrypto.decryptFile(KeyVault.dataKey(), file)
        } catch (e: KeyUnavailableException) {
            keyProblem = e.message
            return null
        } catch (_: Exception) {
            return null
        }
        return if (targetSize <= 0) {
            BitmapFactory.decodeByteArray(plain, 0, plain.size)
        } else {
            decodeSampled(plain, targetSize)
        }
    }

    private fun decodeFull(bytes: ByteArray): Bitmap? = try {
        BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = 1
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        )
    } catch (e: OutOfMemoryError) {
        decodeSampled(bytes, PREVIEW_SIZE)
    } catch (_: Exception) {
        null
    }

    private fun boundsOf(bytes: ByteArray): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            bounds.outWidth to bounds.outHeight
        } else {
            null
        }
    }

    private fun boundsOf(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            bounds.outWidth to bounds.outHeight
        } else {
            null
        }
    }

    private fun decodeSampled(bytes: ByteArray, targetSize: Int): Bitmap? {
        val dims = boundsOf(bytes) ?: return null
        var sample = 1
        if (targetSize > 0) {
            while (dims.first / sample > targetSize || dims.second / sample > targetSize) {
                sample *= 2
            }
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /** 锁屏 / 退到后台时调用：丢掉所有已解码的位图。 */
    fun purgeSessionMemory() {
        synchronized(bitmapCache) { bitmapCache.evictAll() }
    }

    // ---------------------------------------------------------------- 系统交互

    /**
     * 递归列出所选目录树里的媒体文件，只做「列目录」，不读文件内容，所以很快。
     *
     * 用 `DocumentsContract` 而不是 `DocumentFile`：少一个依赖，而且能一次查询拿全
     * id / 名称 / MIME / 大小，不必每个文件再问一遍 provider。
     *
     * 跳过隐藏目录与隐藏文件（`.thumbnails`、`.trashed` 这类系统垃圾），
     * 深度与总条数都有上限，防止误选根目录时把手机翻个底朝天。
     */
    private fun collectTreeMedia(treeUri: Uri): List<TreeMediaEntry> {
        val rootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Exception) {
            return emptyList()
        }
        val rootName = queryDocumentName(treeUri, rootId) ?: "导入的文件夹"
        val result = ArrayList<TreeMediaEntry>()
        val visited = HashSet<String>()

        fun walk(docId: String, segments: List<String>, depth: Int) {
            if (depth > MAX_TREE_DEPTH || result.size >= MAX_TREE_FILES) return
            if (!visited.add(docId)) return

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            val cursor = try {
                context.contentResolver.query(childrenUri, projection, null, null, null)
            } catch (_: Exception) {
                null
            } ?: return

            cursor.use { c ->
                while (c.moveToNext() && result.size < MAX_TREE_FILES) {
                    val childId = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (name.startsWith(".")) continue

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        walk(childId, segments + name, depth + 1)
                        continue
                    }
                    // 空文件（0 字节）导进来也只会是一个打不开的条目，直接跳过
                    if (!c.isNull(3) && c.getLong(3) <= 0L) continue
                    if (MediaProbe.kindOf(mime, name) == null) continue
                    result.add(
                        TreeMediaEntry(
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId),
                            dirSegments = segments,
                            displayName = name,
                            mimeType = mime,
                            // 顺手把大小记下来：进度条的分母靠它，不用再逐个文件查一遍
                            size = if (c.isNull(3)) 0L else c.getLong(3)
                        )
                    )
                }
            }
        }

        // 根目录本身也作为一个层级：导入「相册/2024」后，库里就有一个 2024 文件夹
        walk(rootId, listOf(rootName), 0)
        return result
    }

    private fun queryDocumentName(treeUri: Uri, docId: String): String? {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return try {
            context.contentResolver.query(
                uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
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

    /** 文件的字节数；提供方不给这一列（或查询失败）时返回 null。 */
    private fun querySize(uri: Uri): Long? {
        val cursor: android.database.Cursor? = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
        } catch (_: Exception) {
            null
        }
        return cursor?.use {
            val index = it.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && it.moveToFirst() && !it.isNull(index)) it.getLong(index) else null
        }
    }

    /** 尝试删除 SAF 选中的原文件。部分提供者不允许删除，返回 false。 */
    private fun deleteSource(uri: Uri): Boolean {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) {
            // 没有 WRITE 授权时忽略，继续尝试删除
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

    // ---------------------------------------------------------------- 元数据

    /** 磁盘上的索引快照：文件夹 + 条目，一次读写保持一致。 */
    private data class MediaIndex(
        val folders: List<MediaFolder>,
        val items: List<MediaMeta>
    )

    private fun readIndexLocked(): MediaIndex {
        if (!metaFile.exists()) return MediaIndex(emptyList(), emptyList())
        return try {
            val text = metaFile.readText()
            if (text.isBlank()) return MediaIndex(emptyList(), emptyList())
            val trimmed = text.trimStart()
            if (trimmed.startsWith("[")) {
                // 旧版：根节点就是条目数组，没有文件夹
                MediaIndex(emptyList(), parseItems(JSONArray(text)))
            } else {
                val root = JSONObject(text)
                val foldersJson = root.optJSONArray("folders")
                val folders = buildList {
                    if (foldersJson != null) {
                        for (i in 0 until foldersJson.length()) {
                            val obj = foldersJson.getJSONObject(i)
                            add(
                                MediaFolder(
                                    id = obj.getString("id"),
                                    name = obj.getString("name"),
                                    kind = MediaKind.fromName(obj.optString("kind", "")),
                                    createdAt = obj.optLong("createdAt", 0L),
                                    // 老索引里没有这个字段，读成「顶层文件夹」
                                    parentId = obj.optString("parentId", "").takeIf { it.isNotEmpty() }
                                )
                            )
                        }
                    }
                }
                MediaIndex(folders, parseItems(root.optJSONArray("items") ?: JSONArray()))
            }
        } catch (e: Exception) {
            // 元数据损坏时留一份现场，避免悄悄覆盖用户数据
            val backup = File(context.filesDir, "metadata.json.corrupt.${System.currentTimeMillis()}")
            try { metaFile.renameTo(backup) } catch (_: Exception) { }
            MediaIndex(emptyList(), emptyList())
        }
    }

    private fun parseItems(array: JSONArray): List<MediaMeta> {
        return (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            val mime = obj.optString("mimeType", "image/jpeg")
            val kind = obj.optString("kind", "").takeIf { it.isNotEmpty() }
                ?.let { MediaKind.fromName(it) }
                ?: MediaKind.fromMime(mime)
                ?: MediaKind.IMAGE
            MediaMeta(
                id = obj.getString("id"),
                displayName = obj.getString("displayName"),
                mimeType = mime,
                kind = kind,
                size = obj.optLong("size", 0L),
                addedAt = obj.optLong("addedAt", 0L),
                width = obj.optInt("width", 0),
                height = obj.optInt("height", 0),
                durationMs = obj.optLong("durationMs", 0L),
                folderId = obj.optString("folderId", "").takeIf { it.isNotEmpty() }
            )
        }
    }

    private fun writeIndexLocked(index: MediaIndex) {
        val root = JSONObject()
        val foldersJson = JSONArray()
        index.folders.forEach { folder ->
            foldersJson.put(
                JSONObject().apply {
                    put("id", folder.id)
                    put("name", folder.name)
                    put("kind", folder.kind.name)
                    put("createdAt", folder.createdAt)
                    // 空字符串表示顶层，和 folderId 的写法保持一致
                    put("parentId", folder.parentId ?: "")
                }
            )
        }
        root.put("folders", foldersJson)

        val array = JSONArray()
        index.items.forEach { meta ->
            array.put(
                JSONObject().apply {
                    put("id", meta.id)
                    put("displayName", meta.displayName)
                    put("mimeType", meta.mimeType)
                    put("kind", meta.kind.name)
                    put("size", meta.size)
                    put("addedAt", meta.addedAt)
                    put("width", meta.width)
                    put("height", meta.height)
                    put("durationMs", meta.durationMs)
                    // 空字符串比缺字段更容易被旧代码读成「未归类」
                    put("folderId", meta.folderId ?: "")
                }
            )
        }
        root.put("items", array)

        val temp = File(context.filesDir, "metadata.json.tmp")
        FileOutputStream(temp).use { out ->
            out.write(root.toString().toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!temp.renameTo(metaFile)) throw IllegalStateException("写入元数据失败")
    }

    private companion object {
        const val THUMB_SIZE = 240
        const val PREVIEW_SIZE = 2048

        /** 复制源文件时的块大小：太小会频繁回调，太大又让进度条一格一格跳。 */
        const val COPY_BUFFER_SIZE = 256 * 1024

        /**
         * 单个文件的进度里，「复制」占的比例。
         * 复制是纯粹的磁盘 / SAF 搬运，加密是 AES-GCM 逐块算；两者耗时大致 4.5 : 5.5。
         */
        const val COPY_SHARE = 0.45f

        /** 文件夹最多套多少层：手机屏幕上再深也没有可读性了。 */
        const val MAX_FOLDER_DEPTH = 16

        /** 整目录导入的遍历上限，避免误选存储根目录时卡死。 */
        const val MAX_TREE_DEPTH = 12
        const val MAX_TREE_FILES = 20_000
    }
}
