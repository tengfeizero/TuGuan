package com.tuguan.privategallery.data

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * `TG02` 分块加密容器。
 *
 * 旧格式（[EnvelopeCrypto] 里的 `TG01`）是「单个 IV + 整段 GCM + 末尾单个 tag」，
 * 想校验就得从头解到尾，因此播放器没法随机访问：要么整包解密进内存，要么把明文写到磁盘。
 * 这里把它切成定长块，每块自己带 IV 与 tag，于是：
 *
 * - **可按位置解密**：`块号 = 明文偏移 / blockSize`，第 N 块密文偏移是固定算式，不需要索引表；
 * - **可只解一块**：播放器要 64 KB，就只解那一块（1 MiB），内存占用恒定；
 * - **篡改可定位**：改动任何一块只会让那一块的 tag 校验失败，而不是整文件报废。
 *
 * 文件布局（多字节整数一律大端）：
 *
 * ```
 * 偏移 0   4B   魔数 "TG02"
 * 偏移 4   4B   块大小（字节）
 * 偏移 8   8B   明文总长度
 * 偏移 16  8B   nonce 前缀（随机）
 * 偏移 24     第 0 块密文（块明文长度 + 16B tag）
 * ...         第 1 块、第 2 块……
 * ```
 *
 * 每块 IV = `nonce 前缀(8B) || 块序号(4B)`。前缀整个文件只随机一次，
 * 块序号保证同一前缀下 IV 不重复；反过来，块被调换位置也会因 IV 不匹配而校验失败。
 * 头部是明文（只含长度和一个随机前缀，不含任何密钥材料），所以读文件头不必先解密。
 */
object Container {

    /** 默认块大小。1 MiB 在「seek 粒度」与「单次解密耗时」之间取平衡：AES 走硬件指令时约 1~3 ms。 */
    const val BLOCK_SIZE = 1 shl 20

    /**
     * 明文长度上限：1 TiB。
     *
     * 这里**不能**用 `Int.MAX_VALUE`：手机录的 4K 视频动辄 3~5 GB，一旦按 Int 卡上限，
     * 整文件会被当成非法容器，播放页只会显示「无法播放」。块号与偏移全部按 Long 计算，
     * 1 TiB / 1 MiB = 2^20 块也远没到 blockCount 的 Int 边界。
     */
    private const val MAX_PLAIN_LENGTH = 1_099_511_627_776L // 1 TiB

    const val TAG_LENGTH = 16
    private const val NONCE_PREFIX_LENGTH = 8
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    /** 头部长度：魔数 + 块大小 + 明文总长 + nonce 前缀。 */
    const val HEADER_LENGTH = 4 + 4 + 8 + NONCE_PREFIX_LENGTH

    private val MAGIC = byteArrayOf(0x54, 0x47, 0x30, 0x32)

    /** 解析后的头部。 */
    class Header(
        val blockSize: Int,
        val plainLength: Long,
        val noncePrefix: ByteArray
    ) {
        val blockCount: Int =
            if (plainLength <= 0L) 0 else (((plainLength - 1) / blockSize) + 1).toInt()

        /** 第 [block] 块在密文文件中的起始偏移。 */
        fun bodyOffset(block: Int): Long =
            HEADER_LENGTH.toLong() + block.toLong() * (blockSize + TAG_LENGTH)

        /** 第 [block] 块的明文长度（末尾块可能不足一整块）。 */
        fun plainSizeOf(block: Int): Int {
            val start = block.toLong() * blockSize
            val rest = plainLength - start
            return if (rest <= 0L) 0 else minOf(rest, blockSize.toLong()).toInt()
        }

        /** 第 [block] 块的 GCM IV。 */
        fun ivOf(block: Int): ByteArray = ByteArray(NONCE_PREFIX_LENGTH + 4).also { iv ->
            System.arraycopy(noncePrefix, 0, iv, 0, NONCE_PREFIX_LENGTH)
            iv[NONCE_PREFIX_LENGTH] = (block ushr 24).toByte()
            iv[NONCE_PREFIX_LENGTH + 1] = (block ushr 16).toByte()
            iv[NONCE_PREFIX_LENGTH + 2] = (block ushr 8).toByte()
            iv[NONCE_PREFIX_LENGTH + 3] = block.toByte()
        }
    }

    /** 文件是否为 `TG02` 格式。 */
    fun isV2(file: File): Boolean {
        if (!file.isFile || file.length() < HEADER_LENGTH) return false
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(MAGIC.size)
                raf.readFully(head)
                head.contentEquals(MAGIC)
            }
        } catch (_: Exception) {
            false
        }
    }

    /** 读头部；不是 `TG02` 或头部不合法时返回 null。 */
    fun readHeader(file: File): Header? {
        if (!isV2(file)) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val buf = ByteArray(HEADER_LENGTH)
                raf.readFully(buf)
                parseHeader(buf, file.length())
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 校验并解析头部字段。
     *
     * 头部是明文、攻击者可改，所以每个字段都要落在合理范围再使用；
     * 并且「按头部算出来的文件长度」必须与实际长度一致，否则读到一半才发现缺块。
     *
     * 长度上限是 1 TiB 而不是 `Int.MAX_VALUE`：手机录的 4K 视频很容易超过 2 GB，
     * 按 Int 卡会让整文件被当成非法容器（表现为「无法播放」）。字段本身是 8 字节，
     * 块号与偏移也全程按 Long 算，只有「整段解到内存」那条路才需要 Int 限制（见 [wholeLengthOf]）。
     */
    internal fun parseHeader(buf: ByteArray, fileLength: Long): Header? {
        if (buf.size < HEADER_LENGTH) return null
        if (!buf.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null

        val blockSize = readInt(buf, 4)
        val plainLength = readLong(buf, 8)
        if (blockSize < 4096 || blockSize > 8 * 1024 * 1024) return null
        if (plainLength < 0L || plainLength > MAX_PLAIN_LENGTH) return null

        val prefix = ByteArray(NONCE_PREFIX_LENGTH)
        System.arraycopy(buf, 16, prefix, 0, NONCE_PREFIX_LENGTH)
        val header = Header(blockSize, plainLength, prefix)
        // 最后一块往往不足一整块，按实际明文长度算，不能拿 blockCount × 整块长度
        val bodyBytes = if (header.blockCount == 0) {
            0L
        } else {
            val last = header.blockCount - 1
            last.toLong() * (blockSize + TAG_LENGTH) + header.plainSizeOf(last) + TAG_LENGTH
        }
        if (fileLength != HEADER_LENGTH + bodyBytes) return null
        return header
    }

    /**
     * 把一段内存明文加密成 `TG02` 字节（缩略图这类小对象用）。
     * 大文件请用 [encryptStream]，否则会把整个明文和密文同时压在堆上。
     */
    fun encryptBytes(key: SecretKey, plain: ByteArray, blockSize: Int = BLOCK_SIZE): ByteArray {
        val noncePrefix = ByteArray(NONCE_PREFIX_LENGTH).also { SecureRandom().nextBytes(it) }
        val blockCount = if (plain.isEmpty()) 0 else (((plain.size - 1) / blockSize) + 1)
        // GCM 不补位：每块密文 = 该块明文长度 + tag，末尾块通常不足一整块
        val bodySize = blockCount.toLong() * TAG_LENGTH +
            if (blockCount == 0) 0L else {
                (blockCount - 1).toLong() * blockSize + (plain.size - (blockCount - 1) * blockSize)
            }
        val out = ByteArray((HEADER_LENGTH + bodySize).toInt())
        System.arraycopy(headerBytes(blockSize, plain.size.toLong(), noncePrefix), 0, out, 0, HEADER_LENGTH)
        var cursor = HEADER_LENGTH
        for (block in 0 until blockCount) {
            val offset = block * blockSize
            val size = minOf(blockSize, plain.size - offset)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE, key,
                GCMParameterSpec(GCM_TAG_BITS, ivFor(noncePrefix, block))
            )
            val sealed = cipher.doFinal(plain, offset, size)
            System.arraycopy(sealed, 0, out, cursor, sealed.size)
            cursor += sealed.size
        }
        return out
    }

    /** 内存里整个 `TG02` 密文解成明文（图片预览用；媒体请走 [Reader]）。 */
    fun decryptBytes(key: SecretKey, data: ByteArray): ByteArray {
        val header = parseHeader(data, data.size.toLong())
            ?: throw IllegalArgumentException("不是有效的 TG02 容器")
        val out = ByteArray(wholeLengthOf(header))
        var cursor = HEADER_LENGTH
        for (block in 0 until header.blockCount) {
            val plainSize = header.plainSizeOf(block)
            val sealedSize = plainSize + TAG_LENGTH
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, key,
                GCMParameterSpec(GCM_TAG_BITS, header.ivOf(block))
            )
            val plain = cipher.doFinal(data, cursor, sealedSize)
            System.arraycopy(plain, 0, out, block * header.blockSize, plainSize)
            cursor += sealedSize
        }
        return out
    }

    // ---------------------------------------------------------------- 写入

    /**
     * 把 [input] 流式加密成 `TG02` 文件。
     *
     * 先写 24 字节占位头，逐块写完后再回头把真实长度填进去（[RandomAccessFile] 支持原地改写），
     * 这样不必为了「先知道总长」多写一遍磁盘。最后 fsync + 原子改名。
     */
    fun encryptStream(
        key: SecretKey,
        input: InputStream,
        target: File,
        blockSize: Int = BLOCK_SIZE,
        onProgress: ((bytesDone: Long) -> Unit)? = null
    ) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, target.name + ".part")
        val noncePrefix = ByteArray(NONCE_PREFIX_LENGTH).also { SecureRandom().nextBytes(it) }
        val buffer = ByteArray(blockSize)
        var total = 0L

        try {
            RandomAccessFile(tmp, "rw").use { raf ->
                raf.setLength(0)
                raf.write(ByteArray(HEADER_LENGTH))
                var block = 0
                while (true) {
                    val read = readFully(input, buffer)
                    if (read <= 0) break
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(
                        Cipher.ENCRYPT_MODE, key,
                        GCMParameterSpec(GCM_TAG_BITS, ivFor(noncePrefix, block))
                    )
                    raf.write(cipher.doFinal(buffer, 0, read))
                    total += read
                    block++
                    onProgress?.invoke(total)
                    if (read < blockSize) break
                }
                raf.seek(0)
                raf.write(headerBytes(blockSize, total, noncePrefix))
                raf.fd.sync()
            }
            if (!tmp.renameTo(target)) throw IOException("写入 ${target.name} 失败")
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    // ---------------------------------------------------------------- 读取

    /** 整文件解密。只用于图片这类「必须整张进内存」的场景，媒体请用 [Reader.readBlock]。 */
    fun decryptWhole(key: SecretKey, file: File, header: Header): ByteArray {
        val out = ByteArray(wholeLengthOf(header))
        Reader(file, key, header).use { reader ->
            for (block in 0 until header.blockCount) {
                val plain = reader.readBlock(block)
                System.arraycopy(plain, 0, out, block * header.blockSize, plain.size)
            }
        }
        return out
    }

    /**
     * 随机访问读取器：持有文件句柄，按块解密。
     *
     * 一次 [readBlock] 只解一块，所以内存占用是「块大小 × 调用方缓存数」，
     * 与文件多大无关——1 GB 的视频也只占几 MB。
     */
    class Reader(
        file: File,
        private val key: SecretKey,
        val header: Header
    ) : Closeable {

        private val raf = RandomAccessFile(file, "r")

        // IV = nonce 前缀（每块相同）+ 块序号（每块改写后 4 字节），复用同一个数组避免反复分配
        private val ivPool = header.ivOf(0)

        /** 解出第 [index] 块的明文；越界或校验失败都会抛异常。 */
        fun readBlock(index: Int): ByteArray {
            if (index < 0 || index >= header.blockCount) {
                throw IndexOutOfBoundsException("块序号 $index 超出 0..${header.blockCount - 1}")
            }
            val plainSize = header.plainSizeOf(index)
            val sealed = ByteArray(plainSize + TAG_LENGTH)
            raf.seek(header.bodyOffset(index))
            raf.readFully(sealed)

            val block = index
            ivPool[8] = (block ushr 24).toByte()
            ivPool[9] = (block ushr 16).toByte()
            ivPool[10] = (block ushr 8).toByte()
            ivPool[11] = block.toByte()

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, ivPool))
            return cipher.doFinal(sealed)
        }

        override fun close() {
            runCatching { raf.close() }
        }
    }

    // ---------------------------------------------------------------- 内部

    /**
     * 「整段解到内存」只发生在图片、缩略图这类小对象上。
     * 超过 2 GB 的媒体必须走 [Reader] 逐块读，这里直接给出能看懂的错误，
     * 而不是让 `toInt()` 悄悄溢出成一个负数长度。
     */
    private fun wholeLengthOf(header: Header): Int {
        if (header.plainLength > Int.MAX_VALUE.toLong()) {
            throw IllegalArgumentException("文件过大（${header.plainLength} 字节），不能整段读到内存")
        }
        return header.plainLength.toInt()
    }

    private fun ivFor(prefix: ByteArray, block: Int): ByteArray =
        ByteArray(12).also { iv ->
            System.arraycopy(prefix, 0, iv, 0, NONCE_PREFIX_LENGTH)
            iv[8] = (block ushr 24).toByte()
            iv[9] = (block ushr 16).toByte()
            iv[10] = (block ushr 8).toByte()
            iv[11] = block.toByte()
        }

    private fun headerBytes(blockSize: Int, plainLength: Long, prefix: ByteArray): ByteArray =
        ByteArray(HEADER_LENGTH).also { buf ->
            System.arraycopy(MAGIC, 0, buf, 0, MAGIC.size)
            putInt(buf, 4, blockSize)
            putLong(buf, 8, plainLength)
            System.arraycopy(prefix, 0, buf, 16, NONCE_PREFIX_LENGTH)
        }

    /** 读满一个缓冲或读到文件尾；返回值可能小于 [buffer].size。 */
    private fun readFully(input: InputStream, buffer: ByteArray): Int {
        var filled = 0
        while (filled < buffer.size) {
            val read = input.read(buffer, filled, buffer.size - filled)
            if (read < 0) break
            if (read == 0) continue
            filled += read
        }
        return filled
    }

    private fun putInt(buf: ByteArray, at: Int, value: Int) {
        buf[at] = (value ushr 24).toByte()
        buf[at + 1] = (value ushr 16).toByte()
        buf[at + 2] = (value ushr 8).toByte()
        buf[at + 3] = value.toByte()
    }

    private fun putLong(buf: ByteArray, at: Int, value: Long) {
        for (i in 0 until 8) {
            buf[at + i] = (value ushr (56 - 8 * i)).toByte()
        }
    }

    private fun readInt(buf: ByteArray, at: Int): Int =
        ((buf[at].toInt() and 0xFF) shl 24) or
            ((buf[at + 1].toInt() and 0xFF) shl 16) or
            ((buf[at + 2].toInt() and 0xFF) shl 8) or
            (buf[at + 3].toInt() and 0xFF)

    private fun readLong(buf: ByteArray, at: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = (value shl 8) or (buf[at + i].toLong() and 0xFF)
        }
        return value
    }
}
