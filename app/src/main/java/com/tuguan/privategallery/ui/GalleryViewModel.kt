package com.tuguan.privategallery.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tuguan.privategallery.data.DecryptingMediaSource
import com.tuguan.privategallery.data.MediaFolder
import com.tuguan.privategallery.data.MediaKind
import com.tuguan.privategallery.data.MediaMeta
import com.tuguan.privategallery.data.MediaRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 导入进度：done/total 用于进度条。 */
data class ImportingState(
    val done: Int,
    val total: Int
)

class GalleryViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = MediaRepository(app.applicationContext)

    private val _media = MutableStateFlow<List<MediaMeta>>(emptyList())
    val media: StateFlow<List<MediaMeta>> = _media.asStateFlow()

    private val _folders = MutableStateFlow<List<MediaFolder>>(emptyList())
    val folders: StateFlow<List<MediaFolder>> = _folders.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _importing = MutableStateFlow<ImportingState?>(null)
    val importing: StateFlow<ImportingState?> = _importing.asStateFlow()

    /**
     * 切后台时记下的播放头位置，回到前台时用来接着放。
     *
     * 放在 ViewModel 而不是播放器里：播放页是普通 Composable，系统回收或界面重建会连
     * `remember` 的控制器一起丢掉，位置记在控制器上就白记了。
     */
    private var resumeId: String? = null
    private var resumePositionMs: Long = 0L

    init {
        refresh()
        // 旧版本文件在后台统一转成当前容器格式，只发生一次
        viewModelScope.launch {
            repository.migrate()
            _media.value = repository.getAll()
            _folders.value = repository.getFolders()
            repository.keyProblem?.let { _message.value = it }
        }
    }

    fun refresh() = viewModelScope.launch {
        _media.value = repository.getAll()
        _folders.value = repository.getFolders()
    }

    fun import(uris: List<Uri>, folderId: String? = null) = viewModelScope.launch {
        if (uris.isEmpty()) return@launch
        _importing.value = ImportingState(0, uris.size)
        val result = repository.importMedia(uris, folderId) { done, total, meta ->
            _importing.value = ImportingState(done, total)
            // 每导入一条就加到列表里，不用等全部完成
            if (meta != null) {
                _media.value = (_media.value + meta).sortedByDescending { it.addedAt }
            }
        }
        _importing.value = null
        _media.value = repository.getAll()
        _message.value = repository.keyProblem ?: buildString {
            append("导入 ${result.imported} 个，已清理原文件 ${result.sourceDeleted} 个")
            if (result.sourceNotDeleted > 0) {
                append("；${result.sourceNotDeleted} 个原文件未能删除，请手动处理")
            }
            if (result.failed > 0) append("；失败 ${result.failed} 个")
            // 编码不受支持是最常见的失败原因，单独说清楚，别让用户猜
            result.rejected.firstOrNull()?.let { append("（$it）") }
        }
    }

    fun createFolder(name: String, kind: MediaKind) = viewModelScope.launch {
        val folder = repository.createFolder(name, kind)
        if (folder != null) {
            _folders.value = repository.getFolders()
            _message.value = "已新建文件夹「${folder.name}」"
        } else {
            _message.value = "新建文件夹失败"
        }
    }

    fun renameFolder(id: String, name: String) = viewModelScope.launch {
        if (repository.renameFolder(id, name)) {
            _folders.value = repository.getFolders()
            _message.value = "已重命名文件夹"
        } else {
            _message.value = "重命名失败"
        }
    }

    fun deleteFolder(id: String) = viewModelScope.launch {
        if (repository.deleteFolder(id)) {
            _folders.value = repository.getFolders()
            _media.value = repository.getAll()
            _message.value = "已删除文件夹，内容退回未归类"
        } else {
            _message.value = "删除文件夹失败"
        }
    }

    fun moveToFolder(mediaId: String, folderId: String?) = viewModelScope.launch {
        if (repository.moveToFolder(mediaId, folderId)) {
            _media.value = repository.getAll()
            _message.value = if (folderId == null) "已移出文件夹" else "已移入文件夹"
        } else {
            _message.value = "移动失败"
        }
    }

    fun export(id: String, target: Uri) = viewModelScope.launch {
        _message.value = if (repository.export(id, target)) "已导出到选定位置" else "导出失败"
    }

    fun rename(id: String, name: String) = viewModelScope.launch {
        if (repository.rename(id, name)) {
            _media.value = repository.getAll()
            _message.value = "已重命名"
        } else {
            _message.value = "重命名失败"
        }
    }

    fun delete(id: String) = viewModelScope.launch {
        if (repository.delete(id)) {
            _media.value = repository.getAll()
            _message.value = "已删除"
        } else {
            _message.value = "删除失败"
        }
    }

    fun loadBitmap(id: String, thumbnail: Boolean, onLoaded: (Bitmap?) -> Unit) =
        viewModelScope.launch {
            onLoaded(repository.loadBitmap(id, thumbnail))
        }

    fun loadOriginalBitmap(id: String, onLoaded: (Bitmap?) -> Unit) =
        viewModelScope.launch {
            onLoaded(repository.loadOriginalBitmap(id))
        }

    /** 同步取缓存，打开查看页时立刻占位。 */
    fun peekThumbnail(id: String): Bitmap? = repository.peekThumbnail(id)

    fun peekPreview(id: String): Bitmap? = repository.peekPreview(id)

    fun peekOriginal(id: String): Bitmap? = repository.peekOriginal(id)

    fun loadForViewer(
        id: String,
        onPreview: (Bitmap, Int, Int) -> Unit
    ) = viewModelScope.launch {
        repository.loadForViewer(id, onPreview)
        repository.keyProblem?.let { _message.value = it }
    }

    /** 打开播放数据源（按偏移解密），失败返回 null。 */
    fun openPlaybackSource(id: String, onReady: (DecryptingMediaSource?) -> Unit) =
        viewModelScope.launch {
            val source = repository.openPlaybackSource(id)
            if (source == null) _message.value = repository.keyProblem ?: "这个文件无法播放"
            onReady(source)
        }

    /** 锁屏 / 退到后台后清掉已解码的位图与内存密钥。 */
    fun purgeSessionMemory() = repository.purgeSessionMemory()

    /** 切后台时调用：记住这条文件停在哪一毫秒。 */
    fun rememberPlaybackPosition(id: String, positionMs: Long) {
        resumeId = id
        resumePositionMs = positionMs.coerceAtLeast(0L)
    }

    /** 回到前台时调用：是同一个文件就返回要接上的位置，否则返回 null（从头开始）。 */
    fun playbackResumePosition(id: String): Long? =
        if (resumeId == id) resumePositionMs else null

    /** 关掉播放页时调用，免得下次打开同一个文件莫名其妙停在半截。 */
    fun clearPlaybackResume() {
        resumeId = null
        resumePositionMs = 0L
    }

    fun consumeMessage() {
        _message.value = null
    }
}
