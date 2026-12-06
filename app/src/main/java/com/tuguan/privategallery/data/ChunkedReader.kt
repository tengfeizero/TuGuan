package com.tuguan.privategallery.data

import java.io.Closeable
import java.io.File
import javax.crypto.SecretKey

/**
 * 把 `TG02` 密文包装成「可按任意偏移读取明文」的流。
 *
 * 播放器（MediaPlayer 通过 [DecryptingMediaSource]）随时可能跳到文件中段读容器索引、
 * 关键帧或音频帧，所以这里做的就是：按请求偏移算出块号，取出该块明文，
 * 再从块内偏移处拷贝所需字节。块解密结果放在固定大小的 LRU 里，
 * 顺序播放时几乎每块只解一次。
 *
 * 内存占用 = 块大小 × 缓存块数（默认 1 MiB × 4），与文件多大无关：
 * 1 GB 的视频也只用 4 MB 缓存。
 */
class ChunkedReader(
    file: File,
    private val key: SecretKey,
    private val onKeyAfterClose: (() -> Unit)? = null,
    val header: Container.Header,
    cacheBlocks: Int = 4,
    /**
     * 密钥是否还活着。默认恒为 true（单测用），播放时传 [KeyVault.hasMemoryKey]：
     * 锁屏清内存之后这里立刻返回 false，解码线程读到 -1 自行停下，
     * 不用等界面收到生命周期回调——少一段「已经清密钥但仍在播」的窗口。
     */
    private val isKeyAlive: () -> Boolean = { true }
) : Closeable {

    private val reader = Container.Reader(file, key, header)

    /** 块号 -> 明文。用访问顺序的 LinkedHashMap 做 LRU，避免再引一个依赖。 */
    private val cache = object : LinkedHashMap<Int, ByteArray>(cacheBlocks, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>): Boolean =
            size > cacheBlocks
    }

    private var closed = false

    val size: Long get() = header.plainLength

    /**
     * 读 [position] 起的至多 [size] 字节到 [buffer] 的 [offset] 处。
     *
     * 语义与 `android.media.MediaDataSource.readAt` 一致：返回实际字节数，
     * 位置已经在末尾（或文件为空）时返回 -1，绝不返回 0 把调用方拖进死循环。
     * 一次调用可能跨块，此时只返回当前块能给的部分，由调用方继续请求。
     */
    @Synchronized
    fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed) return -1
        if (!isKeyAlive()) return -1
        if (position < 0L || position >= header.plainLength) return -1
        if (size <= 0) return 0

        val blockSize = header.blockSize
        val block = (position / blockSize).toInt()
        val inBlock = (position % blockSize).toInt()
        val plain = blockAt(block) ?: return -1
        val available = plain.size - inBlock
        if (available <= 0) return -1

        val count = minOf(size, available)
        System.arraycopy(plain, inBlock, buffer, offset, count)
        return count
    }

    private fun blockAt(block: Int): ByteArray? = synchronized(this) {
        cache[block]?.let { return it }
        val plain = try {
            reader.readBlock(block)
        } catch (_: Exception) {
            // tag 校验失败或密钥已随锁屏清零：当作读不到，让播放器报错停止，而不是放出可疑数据
            return null
        }
        cache[block] = plain
        plain
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        cache.clear()
        reader.close()
        onKeyAfterClose?.invoke()
    }
}
