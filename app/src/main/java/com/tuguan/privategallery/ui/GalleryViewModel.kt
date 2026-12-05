package com.tuguan.privategallery.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tuguan.privategallery.data.ImageMeta
import com.tuguan.privategallery.data.ImageRepository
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

    private val repository = ImageRepository(app.applicationContext)

    private val _images = MutableStateFlow<List<ImageMeta>>(emptyList())
    val images: StateFlow<List<ImageMeta>> = _images.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _importing = MutableStateFlow<ImportingState?>(null)
    val importing: StateFlow<ImportingState?> = _importing.asStateFlow()

    init {
        refresh()
        // 旧版本文件在后台统一转成信封加密，只发生一次
        viewModelScope.launch {
            repository.migrate()
            _images.value = repository.getAll()
            repository.keyProblem?.let { _message.value = it }
        }
    }

    fun refresh() = viewModelScope.launch {
        _images.value = repository.getAll()
    }

    fun import(uris: List<Uri>) = viewModelScope.launch {
        if (uris.isEmpty()) return@launch
        _importing.value = ImportingState(0, uris.size)
        val result = repository.importPhotos(uris) { done, total, meta ->
            _importing.value = ImportingState(done, total)
            // 每导入一张就加到列表里，不用等全部完成
            if (meta != null) {
                _images.value = (_images.value + meta).sortedByDescending { it.addedAt }
            }
        }
        _importing.value = null
        _images.value = repository.getAll()
        _message.value = repository.keyProblem ?: buildString {
            append("导入 ${result.imported} 张，已清理原文件 ${result.sourceDeleted} 张")
            if (result.sourceNotDeleted > 0) {
                append("；${result.sourceNotDeleted} 张原文件未能删除，请手动处理")
            }
            if (result.failed > 0) append("；失败 ${result.failed} 张")
        }
    }

    fun export(id: String, target: Uri) = viewModelScope.launch {
        _message.value = if (repository.export(id, target)) "已导出到选定位置" else "导出失败"
    }

    fun rename(id: String, name: String) = viewModelScope.launch {
        if (repository.rename(id, name)) {
            _images.value = repository.getAll()
            _message.value = "已重命名"
        } else {
            _message.value = "重命名失败"
        }
    }

    fun delete(id: String) = viewModelScope.launch {
        if (repository.delete(id)) {
            _images.value = repository.getAll()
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

    /** 锁屏 / 退到后台后清掉已解码的位图与内存密钥。 */
    fun purgeSessionMemory() = repository.purgeSessionMemory()

    fun consumeMessage() {
        _message.value = null
    }
}
