package com.tuguan.privategallery

import android.media.MediaPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tuguan.privategallery.data.Container
import com.tuguan.privategallery.data.DecryptingMediaSource
import com.tuguan.privategallery.data.KeyVault
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec
import kotlin.math.sin

/**
 * 端到端验证「加密数据源能被系统播放器解码」。
 *
 * 这是整条链路里最不确定的一环：`MediaPlayer` 通过 `MediaDataSource.readAt` 随机取字节，
 * 我们按块解密返回。只要偏移、长度、EOF 语义有一处不对，就会表现为「能准备但播不动」，
 * 在纯 JVM 单测里看不出来，所以放到模拟器上跑。
 */
@RunWith(AndroidJUnit4::class)
class PlaybackInstrumentedTest {

    private val key = SecretKeySpec(ByteArray(32) { (it * 7).toByte() }, "AES")

    @Test
    fun encryptedAudioPlaysThroughDecryptingDataSource() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // 播放时 ChunkedReader 会检查 KeyVault 是否还持有 DEK，先按真实流程初始化
        KeyVault.init(context)
        KeyVault.dataKey()

        val plain = sineWaveWav(seconds = 3)
        val sealed = File(context.cacheDir, "probe-audio.bin")
        Container.encryptStream(key, ByteArrayInputStream(plain), sealed)

        val header = requireNotNull(Container.readHeader(sealed)) { "容器头解析失败" }
        assertTrue("明文长度应与源一致", header.plainLength == plain.size.toLong())

        val source = DecryptingMediaSource(sealed, key.encoded, header)
        val player = MediaPlayer()
        try {
            val prepared = CountDownLatch(1)
            player.setOnPreparedListener { prepared.countDown() }
            player.setDataSource(source)
            player.prepareAsync()
            assertTrue("prepare 超时：数据源可能返回了错误的长度或读不到字节", prepared.await(15, TimeUnit.SECONDS))

            val duration = player.duration
            assertTrue("时长异常：$duration", duration > 2000)

            player.start()
            // 真正开始播之后，位置应该推进；读不到数据的话这里会一直停在 0
            var progressed = false
            for (i in 0 until 30) {
                Thread.sleep(100)
                if (player.currentPosition > 400) {
                    progressed = true
                    break
                }
            }
            assertTrue("播放位置没有推进，说明按块解密没喂出数据", progressed)
        } finally {
            runCatching { player.reset() }
            runCatching { player.release() }
            runCatching { source.close() }
            sealed.delete()
        }
    }

    @Test
    fun seekWorksBecauseBlocksAreIndependentlyDecryptable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        KeyVault.init(context)
        KeyVault.dataKey()

        // 5 秒音频，约 430 KB，跨多个块，seek 一定会换块
        val plain = sineWaveWav(seconds = 5)
        val sealed = File(context.cacheDir, "probe-seek.bin")
        Container.encryptStream(key, ByteArrayInputStream(plain), sealed)
        val header = requireNotNull(Container.readHeader(sealed))

        val source = DecryptingMediaSource(sealed, key.encoded, header)
        val player = MediaPlayer()
        try {
            val prepared = CountDownLatch(1)
            player.setOnPreparedListener { prepared.countDown() }
            player.setDataSource(source)
            player.prepareAsync()
            assertTrue(prepared.await(15, TimeUnit.SECONDS))

            player.seekTo(4000)
            player.start()
            var reached = false
            for (i in 0 until 40) {
                Thread.sleep(100)
                if (player.currentPosition >= 3900) {
                    reached = true
                    break
                }
            }
            assertTrue("seek 之后没有从新位置继续，说明随机访问有问题", reached)
        } finally {
            runCatching { player.reset() }
            runCatching { player.release() }
            runCatching { source.close() }
            sealed.delete()
        }
    }

    /** 生成一段 16-bit 单声道 WAV：系统自带解码器一定能解，排除了测试素材本身的干扰。 */
    private fun sineWaveWav(seconds: Int): ByteArray {
        val sampleRate = 44100
        val samples = sampleRate * seconds
        val pcm = ByteArrayOutputStream(samples * 2)
        for (i in 0 until samples) {
            val value = (sin(2.0 * Math.PI * 440 * i / sampleRate) * 8000).toInt()
            pcm.write(value and 0xFF)
            pcm.write((value shr 8) and 0xFF)
        }
        val data = pcm.toByteArray()

        val out = ByteArrayOutputStream(data.size + 44)
        fun writeAscii(text: String) = out.write(text.toByteArray(Charsets.US_ASCII))
        fun writeInt32(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }
        fun writeInt16(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
        }

        writeAscii("RIFF")
        writeInt32(36 + data.size)
        writeAscii("WAVEfmt ")
        writeInt32(16)
        writeInt16(1)          // PCM
        writeInt16(1)          // 单声道
        writeInt32(sampleRate)
        writeInt32(sampleRate * 2)
        writeInt16(2)          // 块对齐
        writeInt16(16)         // 位深
        writeAscii("data")
        writeInt32(data.size)
        out.write(data)
        return out.toByteArray()
    }
}
