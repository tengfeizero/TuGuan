package com.tuguan.privategallery.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Random
import javax.crypto.spec.SecretKeySpec

/**
 * [ChunkedReader] 就是播放器看到的世界：它按任意偏移要字节，我们必须给对，
 * 包括跨块、贴边、越界这三种最容易写错的情形。
 */
class ChunkedReaderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val key = SecretKeySpec(ByteArray(32) { (it * 3).toByte() }, "AES")

    private fun prepare(data: ByteArray): Pair<File, Container.Header> {
        val file = File(tmp.root, "media.bin")
        Container.encryptStream(key, ByteArrayInputStream(data), file, blockSize = 4096)
        return file to Container.readHeader(file)!!
    }

    @Test
    fun randomAccessReturnsExactlyTheSameBytes() {
        val data = ByteArray(4096 * 5 + 777).also { Random(5).nextBytes(it) }
        val (file, header) = prepare(data)

        ChunkedReader(file, key, header = header).use { reader ->
            assertEquals(data.size.toLong(), reader.size)
            val random = Random(9)
            repeat(300) {
                val position = random.nextInt(data.size).toLong()
                val want = random.nextInt(5000) + 1
                // 一次 readAt 最多给到当前块末尾，所以按真实消费者的方式循环读满
                val buffer = ByteArray(want + 64)
                var filled = 0
                while (filled < want) {
                    val read = reader.readAt(position + filled, buffer, 32 + filled, want - filled)
                    if (read < 0) break
                    filled += read
                }
                val expected = data.copyOfRange(
                    position.toInt(),
                    minOf(data.size, position.toInt() + want)
                )
                assertEquals(expected.size, filled)
                assertArrayEquals(expected, buffer.copyOfRange(32, 32 + filled))
            }
        }
    }

    @Test
    fun readStopsAtBlockBoundaryInsteadOfCrossingIt() {
        val data = ByteArray(4096 * 2).also { Random(11).nextBytes(it) }
        val (file, header) = prepare(data)

        ChunkedReader(file, key, header = header).use { reader ->
            // 从第 0 块最后 10 字节开始要 100 字节：只能给到块尾
            val buffer = ByteArray(100)
            val read = reader.readAt(4096L - 10, buffer, 0, 100)
            assertEquals(10, read)
            assertArrayEquals(data.copyOfRange(4086, 4096), buffer.copyOfRange(0, read))
            // 下一次调用接着从块边界开始
            val next = reader.readAt(4096L, buffer, 0, 100)
            assertEquals(100, next)
            assertArrayEquals(data.copyOfRange(4096, 4196), buffer.copyOfRange(0, next))
        }
    }

    @Test
    fun eofAndOutOfRangeReturnMinusOne() {
        val data = ByteArray(1000).also { Random(13).nextBytes(it) }
        val (file, header) = prepare(data)

        ChunkedReader(file, key, header = header).use { reader ->
            assertEquals(-1, reader.readAt(1000L, ByteArray(16), 0, 16))
            assertEquals(-1, reader.readAt(5000L, ByteArray(16), 0, 16))
            assertEquals(-1, reader.readAt(-1L, ByteArray(16), 0, 16))
            assertEquals(1, reader.readAt(999L, ByteArray(16), 0, 16))
        }
    }

    @Test
    fun emptyFileHasNothingToRead() {
        val (file, header) = prepare(ByteArray(0))
        ChunkedReader(file, key, header = header).use { reader ->
            assertEquals(0L, reader.size)
            assertEquals(-1, reader.readAt(0L, ByteArray(8), 0, 8))
        }
    }

    @Test
    fun closedReaderRefusesFurtherReads() {
        val data = ByteArray(4096).also { Random(17).nextBytes(it) }
        val (file, header) = prepare(data)
        var cleaned = false
        val reader = ChunkedReader(file, key, header = header, onKeyAfterClose = { cleaned = true })
        reader.close()
        assert(cleaned)
        assertEquals(-1, reader.readAt(0L, ByteArray(16), 0, 16))
    }
}
