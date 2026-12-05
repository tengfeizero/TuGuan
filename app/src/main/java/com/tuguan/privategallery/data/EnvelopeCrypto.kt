package com.tuguan.privategallery.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 文件级 AES-256-GCM，用 [KeyVault] 的 DEK 做实际加解密。
 *
 * 文件布局：`"TG01"` + 12 字节 IV + 密文（末尾 16 字节 GCM tag）。
 * 前缀固定魔数，用来区分「信封加密文件」与旧版的明文文件 / 旧版 Keystore 密文，
 * 迁移时据此判断，不必额外记录状态。
 */
object EnvelopeCrypto {

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH = 16
    private const val BUFFER = 128 * 1024

    /** ASCII "TG01" */
    private val MAGIC = byteArrayOf(0x54, 0x47, 0x30, 0x31)

    private val HEADER = MAGIC.size + IV_LENGTH

    /** 判断文件是否为信封加密格式：长度够且魔数匹配。 */
    fun isEnvelope(file: File): Boolean {
        if (!file.isFile || file.length() < (HEADER + TAG_LENGTH).toLong()) return false
        return try {
            FileInputStream(file).use { input ->
                val head = ByteArray(MAGIC.size)
                if (input.read(head) != MAGIC.size) return false
                head.contentEquals(MAGIC)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun encryptBytes(key: SecretKey, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val body = cipher.doFinal(plain)
        val out = ByteArray(MAGIC.size + IV_LENGTH + body.size)
        System.arraycopy(MAGIC, 0, out, 0, MAGIC.size)
        System.arraycopy(iv, 0, out, MAGIC.size, IV_LENGTH)
        System.arraycopy(body, 0, out, MAGIC.size + IV_LENGTH, body.size)
        return out
    }

    fun decryptBytes(key: SecretKey, data: ByteArray): ByteArray {
        if (data.size < HEADER + TAG_LENGTH) throw IllegalArgumentException("密文长度异常")
        if (!data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw IllegalArgumentException("不是信封加密格式")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE, key,
            GCMParameterSpec(GCM_TAG_BITS, data, MAGIC.size, IV_LENGTH)
        )
        return cipher.doFinal(data, HEADER, data.size - HEADER)
    }

    /** 解密整个文件到内存（解码位图必须拿到完整明文）。 */
    fun decryptFile(key: SecretKey, file: File): ByteArray =
        decryptBytes(key, file.readBytes())

    /** 把内存中的明文加密写成文件（先写 .part 再原子改名）。 */
    fun encryptBytesToFile(key: SecretKey, plain: ByteArray, target: File) {
        writeAtomically(target) { out ->
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            out.write(MAGIC)
            out.write(cipher.iv)
            out.write(cipher.doFinal(plain))
        }
    }

    /**
     * 流式加密：源文件 -> 目标文件。分块 update，内存占用恒定，
     * 导入几十 MB 的照片也不会出现「整张读进内存」的峰值。
     */
    fun encryptStreamToFile(key: SecretKey, input: InputStream, target: File) {
        writeAtomically(target) { out ->
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            out.write(MAGIC)
            out.write(cipher.iv)

            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                val enc = cipher.update(buffer, 0, read)
                if (enc != null && enc.isNotEmpty()) out.write(enc)
            }
            out.write(cipher.doFinal())
        }
    }

    fun encryptFileToFile(key: SecretKey, source: File, target: File) {
        FileInputStream(source).use { encryptStreamToFile(key, it, target) }
    }

    fun decryptToStream(key: SecretKey, file: File, out: java.io.OutputStream) {
        val plain = decryptFile(key, file)
        out.write(plain)
        out.flush()
    }

    /** 小文件（缩略图）编码后加密落盘的通用写法。 */
    fun writeEncrypted(key: SecretKey, target: File, build: (java.io.ByteArrayOutputStream) -> Unit) {
        val buffer = ByteArrayOutputStream()
        build(buffer)
        encryptBytesToFile(key, buffer.toByteArray(), target)
    }

    private inline fun writeAtomically(target: File, block: (FileOutputStream) -> Unit) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent, target.name + ".part")
        FileOutputStream(tmp).use { out ->
            block(out)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw java.io.IOException("写入 ${target.name} 失败")
        }
    }
}
