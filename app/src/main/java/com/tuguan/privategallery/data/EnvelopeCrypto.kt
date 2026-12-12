package com.tuguan.privategallery.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 文件级 AES-256-GCM，用 [KeyVault] 的 DEK 做实际加解密。
 *
 * **写入一律用 [Container] 的 `TG02` 分块格式**：播放器要随机访问，只有分块才能只解一段。
 *
 * 读取兼容两种格式：
 * - `TG02`（当前）：分块、可随机读，交给 [Container]；
 * - `TG01`（旧版）：`"TG01"` + 12 字节 IV + 整段密文（末尾 16 字节 tag）。开发阶段不再
 *   生成这种文件，但保留读取分支，免得早先导入的图片打不开。
 *
 * 两种格式的魔数不同，据此判断即可，不必额外记录状态。
 */
object EnvelopeCrypto {

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH = 16
    private const val BUFFER = 128 * 1024

    /** ASCII "TG01"，旧版整文件 GCM */
    private val MAGIC_V1 = byteArrayOf(0x54, 0x47, 0x30, 0x31)

    private const val HEADER_V1 = 4 + IV_LENGTH

    /** 判断文件是否为加密容器：`TG01` 或 `TG02` 都算。 */
    fun isEnvelope(file: File): Boolean {
        if (!file.isFile || file.length() < 4) return false
        return try {
            FileInputStream(file).use { input ->
                val head = ByteArray(4)
                if (input.read(head) != 4) return false
                head.contentEquals(MAGIC_V1) || Container.isV2(file)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun encryptBytes(key: SecretKey, plain: ByteArray): ByteArray =
        Container.encryptBytes(key, plain)

    /** 解密任意一种格式的完整密文。 */
    fun decryptBytes(key: SecretKey, data: ByteArray): ByteArray {
        if (data.size >= 4 && data.copyOfRange(0, 4).contentEquals(MAGIC_V1)) {
            return decryptV1(key, data)
        }
        return Container.decryptBytes(key, data)
    }

    private fun decryptV1(key: SecretKey, data: ByteArray): ByteArray {
        if (data.size < HEADER_V1 + TAG_LENGTH) throw IllegalArgumentException("密文长度异常")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE, key,
            GCMParameterSpec(GCM_TAG_BITS, data, MAGIC_V1.size, IV_LENGTH)
        )
        return cipher.doFinal(data, HEADER_V1, data.size - HEADER_V1)
    }

    /** 解密整个文件到内存（解码位图必须拿到完整明文）。 */
    fun decryptFile(key: SecretKey, file: File): ByteArray {
        val header = Container.readHeader(file) ?: return decryptBytes(key, file.readBytes())
        return Container.decryptWhole(key, file, header)
    }

    /** 把内存中的明文加密写成文件（先写 .part 再原子改名）。 */
    fun encryptBytesToFile(key: SecretKey, plain: ByteArray, target: File) {
        Container.encryptStream(key, plain.inputStream(), target)
    }

    /**
     * 流式加密：源文件 -> 目标文件。分块 update，内存占用恒定，
     * 导入几十 MB 的照片也不会出现「整张读进内存」的峰值。
     */
    fun encryptStreamToFile(key: SecretKey, input: InputStream, target: File) {
        Container.encryptStream(key, input, target)
    }

    /**
     * 流式加密：源文件 -> 目标文件。
     *
     * [onProgress] 每加密完一块回报一次已处理字节数。导入进度条靠它推进
     * ——只在文件与文件之间报数的话，一个 3GB 视频会让进度条几分钟不动。
     */
    fun encryptFileToFile(
        key: SecretKey,
        source: File,
        target: File,
        onProgress: ((bytesDone: Long) -> Unit)? = null
    ) {
        FileInputStream(source).use { input ->
            Container.encryptStream(key, input, target, onProgress = onProgress)
        }
    }

    fun decryptToStream(key: SecretKey, file: File, out: OutputStream) {
        val plain = decryptFile(key, file)
        out.write(plain)
        out.flush()
    }

    /** 小文件（缩略图）编码后加密落盘的通用写法。 */
    fun writeEncrypted(key: SecretKey, target: File, build: (ByteArrayOutputStream) -> Unit) {
        val buffer = ByteArrayOutputStream()
        build(buffer)
        encryptBytesToFile(key, buffer.toByteArray(), target)
    }
}
