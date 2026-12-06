package com.tuguan.privategallery.data

import android.media.MediaDataSource
import java.io.File
import javax.crypto.spec.SecretKeySpec

/**
 * 给 `MediaPlayer` 用的解密数据源。
 *
 * `MediaPlayer.setDataSource(MediaDataSource)` 只需要两件事：总长度、按偏移读字节。
 * 我们把它接到 [ChunkedReader] 上，于是播放器从解密流里读数据，
 * **磁盘上自始至终只有密文**，没有「先解密到临时文件再播」这类明文窗口。
 *
 * 系统会在解码线程上调用 [readAt]，方法内部已加锁。
 * [close] 会清掉缓存的明文块；调用方（播放界面）还应在切后台、锁屏、退出时主动关闭，
 * 让明文最多只存在于正在播放的那几块里。
 */
class DecryptingMediaSource(
    file: File,
    /** DEK 的独立副本；[close] 时清零，避免播放器对象长期持有可用密钥。 */
    private val dek: ByteArray,
    header: Container.Header,
    cacheBlocks: Int = 4
) : MediaDataSource() {

    private val chunked = ChunkedReader(
        file = file,
        key = SecretKeySpec(dek.copyOf(), "AES"),
        header = header,
        cacheBlocks = cacheBlocks,
        // 锁屏/退后台时 KeyVault 会清掉内存里的 DEK，这里随之让解码线程读不到数据
        isKeyAlive = { KeyVault.hasMemoryKey() }
    )

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
        chunked.readAt(position, buffer, offset, size)

    override fun getSize(): Long = chunked.size

    override fun close() {
        chunked.close()
        dek.fill(0)
    }
}
