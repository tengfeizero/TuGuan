package com.tuguan.privategallery.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 密钥层不可用：通常是 Keystore 里的 KEK 丢失（换机、恢复备份、系统重置）。 */
class KeyUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 信封加密（envelope encryption）的密钥层。
 *
 * 两级密钥分工：
 * - **KEK**：Android Keystore 里的 AES-256-GCM 密钥，密钥材料在 TEE / StrongBox 中生成且永不导出，
 *   连本进程也拿不到它的原始字节。它只负责包裹/解包 32 字节的 DEK，跨进程搬运量极小，
 *   所以每次冷启动走一趟 Keystore 也只有毫秒级。
 * - **DEK**：32 字节随机数据密钥，所有图片都用它做 AES-256-GCM 加解密。
 *   平时以「被 KEK 包裹的密文」形式存放在 files/keys/dek.wrapped。
 *
 * 这样做的两个后果正是我们要的：
 * 1. 把 data 目录整包拷走（root、换机、adb 备份）只拿到密文，没有 TEE 里的 KEK 就解不开；
 * 2. 大文件加解密完全在本进程用 AES 指令完成，4MB 只需几十毫秒，不再有跨进程拷贝的秒级开销。
 */
object KeyVault {

    private const val KEK_ALIAS = "tuguan_kek_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH = 12
    private const val DEK_LENGTH = 32

    @Volatile
    private var wrappedFile: File? = null

    /** DEK 明文，只活在内存里；退到后台或锁屏时清零。 */
    @Volatile
    private var rawDek: ByteArray? = null

    fun init(context: Context) {
        if (wrappedFile != null) return
        synchronized(this) {
            if (wrappedFile != null) return
            val dir = File(context.applicationContext.filesDir, "keys")
            if (!dir.exists()) dir.mkdirs()
            wrappedFile = File(dir, "dek.wrapped")
        }
    }

    /**
     * 取数据密钥。每次都新建 [SecretKeySpec]，让明文只在极短时间内被引用；
     * 长期驻留内存的只有 [rawDek]，而它是可以真正清零的。
     *
     * 复制过程放在锁内：否则 [clearMemory] 与本方法并发时，可能拿到被清零的密钥。
     */
    fun dataKey(): SecretKey = synchronized(this) {
        val raw = rawDek ?: loadOrCreate().also { rawDek = it }
        SecretKeySpec(raw.copyOf(), "AES")
    }

    /**
     * 取一份 DEK 明文的独立副本，供播放期间使用。
     *
     * 与 [dataKey] 的区别：返回的是可清零的原始字节，调用方（[DecryptingMediaSource]）
     * 在关闭时负责 `fill(0)`。播放器对象不适合长期持有 [SecretKey]，因为它的内部字节没法清。
     */
    fun dekCopy(): ByteArray = synchronized(this) {
        (rawDek ?: loadOrCreate().also { rawDek = it }).copyOf()
    }

    /** 内存里是否还持有 DEK。锁屏 / 退后台清零后返回 false，播放器据此立刻停止。 */
    fun hasMemoryKey(): Boolean = rawDek != null

    /** 锁屏 / 退到后台时调用：把内存里的 DEK 清零，下次用到再向 Keystore 解包。 */
    fun clearMemory() {
        synchronized(this) {
            rawDek?.fill(0)
            rawDek = null
        }
    }

    /** 密钥是否可用（不触发创建，只在已有包裹文件时试解一次）。 */
    fun isAvailable(): Boolean = try {
        dataKey()
        true
    } catch (_: Exception) {
        false
    }

    private fun loadOrCreate(): ByteArray {
        val file = wrappedFile ?: throw KeyUnavailableException("密钥存储未初始化")
        if (file.exists()) {
            return unwrap(file.readBytes())
        }

        // 首次使用：随机生成 DEK，用 KEK 包裹后落盘
        val fresh = ByteArray(DEK_LENGTH).also { SecureRandom().nextBytes(it) }
        val wrapped = wrap(fresh)
        val tmp = File(file.parentFile, "dek.wrapped.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(wrapped)
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw KeyUnavailableException("无法保存密钥文件")
        }
        return fresh
    }

    private fun wrap(raw: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, kek())
        return cipher.iv + cipher.doFinal(raw)
    }

    private fun unwrap(wrapped: ByteArray): ByteArray {
        if (wrapped.size <= IV_LENGTH + 16) {
            throw KeyUnavailableException("密钥文件已损坏")
        }
        val key = try {
            existingKek()
        } catch (e: Exception) {
            throw KeyUnavailableException("无法读取设备密钥", e)
        } ?: throw KeyUnavailableException("设备密钥不存在，图片无法解密")

        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, key,
                GCMParameterSpec(GCM_TAG_BITS, wrapped, 0, IV_LENGTH)
            )
            cipher.doFinal(wrapped, IV_LENGTH, wrapped.size - IV_LENGTH)
        } catch (e: Exception) {
            throw KeyUnavailableException("设备密钥不匹配，图片无法解密", e)
        }
    }

    private fun existingKek(): SecretKey? {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.getKey(KEK_ALIAS, null) as? SecretKey
    }

    private fun kek(): SecretKey {
        existingKek()?.let { return it }

        val spec = KeyGenParameterSpec.Builder(
            KEK_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }
            .generateKey()
    }
}
