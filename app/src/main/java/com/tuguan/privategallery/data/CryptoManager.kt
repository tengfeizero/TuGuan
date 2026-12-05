package com.tuguan.privategallery.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 用 Android Keystore 中的 AES-256-GCM 密钥加解密图片。
 * 密文格式：[12 字节 IV][ ciphertext + 16 字节 GCM tag ]
 * 明文只在内存中存在，不落盘。
 */
class CryptoManager {

    private val keyAlias = "tuguan_image_key_v1"

    private val keyStore: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private val key: SecretKey = if (keyStore.containsAlias(keyAlias)) {
        keyStore.getKey(keyAlias, null) as SecretKey
    } else {
        createKey()
    }

    private fun createKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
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

    // 每次调用各自创建 Cipher 实例，AndroidKeystore 密钥可并发使用。
    // 不要在这里加全局锁：大文件解密一排队，查看页打开就会多等好几秒。
    fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain)
        return iv + encrypted
    }

    fun decrypt(data: ByteArray): ByteArray {
        require(data.size >= IV_LENGTH + TAG_LENGTH) { "密文数据不完整" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // 直接从源数组取 IV 与密文，避免两次全量 copyOfRange 造成的内存峰值。
        cipher.init(
            Cipher.DECRYPT_MODE, key,
            GCMParameterSpec(TAG_LENGTH * 8, data, 0, IV_LENGTH)
        )
        return cipher.doFinal(data, IV_LENGTH, data.size - IV_LENGTH)
    }

    private companion object {
        const val IV_LENGTH = 12
        const val TAG_LENGTH = 16
    }
}
