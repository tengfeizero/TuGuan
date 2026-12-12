package com.tuguan.privategallery.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Random
import javax.crypto.spec.SecretKeySpec

/**
 * `TG02` 容器的行为契约。
 *
 * 这些断言对应播放器赖以生存的四个性质：
 * 1. 写入再整体读出必须一字不差；
 * 2. 能按块号单独解密（seek 的基础）；
 * 3. 任意一个字节被改，只有对应那块解不开；
 * 4. 头部字段与实际文件长度对不上时直接拒绝，不去相信一个可疑的长度。
 */
class ContainerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")

    private fun write(name: String, data: ByteArray): File {
        val file = File(tmp.root, name)
        Container.encryptStream(key, ByteArrayInputStream(data), file)
        return file
    }

    @Test
    fun roundTripAcrossBlocks() {
        val data = ByteArray((2 * Container.BLOCK_SIZE) + 1234).also { Random(7).nextBytes(it) }
        val file = write("a.img", data)

        val header = requireNotNull(Container.readHeader(file))
        assertEquals(data.size.toLong(), header.plainLength)
        assertEquals(3, header.blockCount)
        assertArrayEquals(data, Container.decryptWhole(key, file, header))
    }

    @Test
    fun blockCanBeReadOnItsOwn() {
        val data = ByteArray((3 * Container.BLOCK_SIZE) + 10).also { Random(11).nextBytes(it) }
        val file = write("b.img", data)
        val header = Container.readHeader(file)!!

        Container.Reader(file, key, header).use { reader ->
            for (block in 0 until header.blockCount) {
                val start = block * header.blockSize
                val expected = data.copyOfRange(start, minOf(data.size, start + header.blockSize))
                assertArrayEquals("第 $block 块", expected, reader.readBlock(block))
            }
            // 越界要明确报错，而不是返回一段莫名奇妙的字节
            assertThrows(IndexOutOfBoundsException::class.java) { reader.readBlock(header.blockCount) }
        }
    }

    @Test
    fun tamperedBlockFailsAuthentication() {
        val data = ByteArray(Container.BLOCK_SIZE * 2).also { Random(13).nextBytes(it) }
        val file = write("c.img", data)
        val header = Container.readHeader(file)!!

        // 改第 0 块密文中间的任意一个字节
        val offset = header.bodyOffset(0) + 100
        val bytes = file.readBytes()
        bytes[offset.toInt()] = (bytes[offset.toInt()].toInt() xor 0x01).toByte()
        file.writeBytes(bytes)

        Container.Reader(file, key, header).use { reader ->
            assertThrows(Exception::class.java) { reader.readBlock(0) }
            // 只坏了一块，另一块照常可读——这正是分块的意义
            assertArrayEquals(data.copyOfRange(Container.BLOCK_SIZE, data.size), reader.readBlock(1))
        }
    }

    @Test
    fun emptyFileEncryptsWithoutBlocks() {
        val file = write("d.img", ByteArray(0))
        val header = requireNotNull(Container.readHeader(file))
        assertEquals(0, header.blockCount)
        assertEquals(0L, header.plainLength)
        assertArrayEquals(ByteArray(0), Container.decryptWhole(key, file, header))
    }

    @Test
    fun truncatedFileIsRejected() {
        val data = ByteArray(Container.BLOCK_SIZE + 99).also { Random(17).nextBytes(it) }
        val file = write("e.img", data)
        val bytes = file.readBytes()
        file.writeBytes(bytes.copyOfRange(0, bytes.size - 8))
        // 长度字段说还有 8 字节，实际没有：宁可不认，也不要读到一半才发现缺块
        assertNull(Container.readHeader(file))
    }

    @Test
    fun wrongKeyCannotDecrypt() {
        val data = ByteArray(99).also { Random(19).nextBytes(it) }
        val file = write("f.img", data)
        val header = Container.readHeader(file)!!
        val other = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        assertThrows(Exception::class.java) { Container.decryptWhole(other, file, header) }
    }

    @Test
    fun bytesRoundTripMatchesStreamFormat() {
        val data = ByteArray(5000).also { Random(23).nextBytes(it) }
        val sealed = Container.encryptBytes(key, data)
        assertTrue(Container.readHeader(write("g.img", data))!!.plainLength == data.size.toLong())
        assertArrayEquals(data, Container.decryptBytes(key, sealed))
    }

    /**
     * 超过 2 GB 的容器必须被接受。
     *
     * 之前长度上限写成了 `Int.MAX_VALUE`，手机录的 4K 视频（3~5 GB）会整包被判成非法头部，
     * 表现就是「导入成功但播放页说无法播放」。这里手工拼一个 3 GB 的头部，
     * 长度字段与「应有的文件长度」对得上，解析就必须成功——不真写 3 GB 磁盘。
     */
    @Test
    fun headerAcceptsPlaintextLargerThanTwoGigabytes() {
        val blockSize = Container.BLOCK_SIZE
        val plainLength = 3L * 1024 * 1024 * 1024 + 12345 // 3 GB + 12345
        val blockCount = 3073
        val bodySize = (blockCount - 1).toLong() * (blockSize + Container.TAG_LENGTH) +
            (plainLength - (blockCount - 1).toLong() * blockSize) + Container.TAG_LENGTH
        val fileLength = Container.HEADER_LENGTH + bodySize

        val buf = ByteArray(Container.HEADER_LENGTH)
        "TG02".toByteArray(Charsets.US_ASCII).copyInto(buf, 0)
        putInt(buf, 4, blockSize)
        putLong(buf, 8, plainLength)

        val header = requireNotNull(Container.parseHeader(buf, fileLength))
        assertEquals(plainLength, header.plainLength)
        assertEquals(blockCount, header.blockCount)
        assertEquals(12345, header.plainSizeOf(blockCount - 1))
        assertEquals(blockSize, header.plainSizeOf(0))

        // 超过 1 TiB 仍然拒绝：那是明显的脏数据，不是视频
        val absurd = 1_099_511_627_777L
        putLong(buf, 8, absurd)
        assertNull(Container.parseHeader(buf, fileLength))
    }

    private fun putInt(buf: ByteArray, at: Int, value: Int) {
        for (i in 0 until 4) buf[at + i] = (value ushr (24 - 8 * i)).toByte()
    }

    private fun putLong(buf: ByteArray, at: Int, value: Long) {
        for (i in 0 until 8) buf[at + i] = (value ushr (56 - 8 * i)).toByte()
    }
}
