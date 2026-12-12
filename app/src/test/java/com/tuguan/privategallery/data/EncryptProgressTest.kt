package com.tuguan.privategallery.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Random
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 导入进度条靠加密阶段的逐块回调推进，所以这里专门盯住它：
 * 一个几 GB 的视频如果只在文件之间报进度，进度条会几分钟不动。
 */
class EncryptProgressTest {

    private val key: SecretKey = KeyGenerator.getInstance("AES")
        .apply { init(256) }
        .generateKey()

    private fun tempDir(): File = Files.createTempDirectory("tg-progress").toFile()

    @Test
    fun encryptReportsProgressForEveryBlock() {
        val dir = tempDir()
        try {
            // 6 MiB = 6 个默认块，足够看出「逐块」而不是「只在结束时报一次」
            val source = File(dir, "src.bin")
            val data = ByteArray(6 * 1024 * 1024).also { Random(7).nextBytes(it) }
            source.writeBytes(data)

            val seen = mutableListOf<Long>()
            EnvelopeCrypto.encryptFileToFile(key, source, File(dir, "dst.bin")) { seen.add(it) }

            assertTrue("应当有多次进度回调，实际 ${seen.size} 次", seen.size >= 2)
            // 单调递增：进度条不能往回跳
            assertTrue(
                "进度必须单调递增：$seen",
                seen.zipWithNext().all { (a, b) -> b > a }
            )
            assertEquals("最后一次回调应当等于明文总长度", data.size.toLong(), seen.last())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun encryptProgressStopsAtPlainLengthNotCipherLength() {
        val dir = tempDir()
        try {
            val size = 1024 * 1024 + 123     // 非整块，最后一个块是短的
            val source = File(dir, "src.bin")
            source.writeBytes(ByteArray(size).also { Random(11).nextBytes(it) })

            var last = 0L
            EnvelopeCrypto.encryptFileToFile(key, source, File(dir, "dst.bin")) { last = it }

            // 分母必须是明文长度，否则最后一个文件的进度永远到不了 100%
            assertEquals(size.toLong(), last)
        } finally {
            dir.deleteRecursively()
        }
    }
}
