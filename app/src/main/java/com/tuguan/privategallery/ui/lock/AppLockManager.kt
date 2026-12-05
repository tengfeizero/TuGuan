package com.tuguan.privategallery.ui.lock

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 应用锁配置与校验。
 * 文本密码和手势都只保存 PBKDF2 哈希 + 随机盐，不保存明文。
 */
class AppLockManager(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isConfigured(): Boolean = isTextSet() || isPatternSet() || isBiometricEnabled()

    fun isTextSet(): Boolean = prefs.getString(KEY_TEXT_HASH, null) != null

    fun isPatternSet(): Boolean = prefs.getString(KEY_PATTERN_HASH, null) != null

    fun isBiometricEnabled(): Boolean = prefs.getBoolean(KEY_BIOMETRIC, false)

    fun canEnableBiometric(): Boolean = isTextSet() || isPatternSet()

    fun setTextPassword(password: String) {
        val salt = randomSalt()
        prefs.edit()
            .putString(KEY_TEXT_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_TEXT_HASH, hash(password.toCharArray(), salt))
            .apply()
    }

    fun verifyTextPassword(password: String): Boolean {
        val saltB64 = prefs.getString(KEY_TEXT_SALT, null) ?: return false
        val hashB64 = prefs.getString(KEY_TEXT_HASH, null) ?: return false
        return constantTimeEquals(
            Base64.decode(hashB64, Base64.NO_WRAP),
            Base64.decode(hash(password.toCharArray(), Base64.decode(saltB64, Base64.NO_WRAP)), Base64.NO_WRAP)
        )
    }

    fun clearTextPassword() {
        prefs.edit().remove(KEY_TEXT_HASH).remove(KEY_TEXT_SALT).apply()
        if (!canEnableBiometric() && isBiometricEnabled()) setBiometricEnabled(false)
    }

    fun setPattern(pattern: List<Int>) {
        val salt = randomSalt()
        val secret = pattern.joinToString("-").toCharArray()
        prefs.edit()
            .putString(KEY_PATTERN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PATTERN_HASH, hash(secret, salt))
            .apply()
    }

    fun verifyPattern(pattern: List<Int>): Boolean {
        val saltB64 = prefs.getString(KEY_PATTERN_SALT, null) ?: return false
        val hashB64 = prefs.getString(KEY_PATTERN_HASH, null) ?: return false
        val secret = pattern.joinToString("-").toCharArray()
        return constantTimeEquals(
            Base64.decode(hashB64, Base64.NO_WRAP),
            Base64.decode(hash(secret, Base64.decode(saltB64, Base64.NO_WRAP)), Base64.NO_WRAP)
        )
    }

    fun clearPattern() {
        prefs.edit().remove(KEY_PATTERN_HASH).remove(KEY_PATTERN_SALT).apply()
        if (!canEnableBiometric() && isBiometricEnabled()) setBiometricEnabled(false)
    }

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC, enabled).apply()
    }

    fun autoLockMillis(): Long = prefs.getLong(KEY_AUTO_LOCK, AUTO_LOCK_30S)

    fun setAutoLockMillis(millis: Long) {
        prefs.edit().putLong(KEY_AUTO_LOCK, millis).apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private fun randomSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    private fun hash(secret: CharArray, salt: ByteArray): String {
        val spec = PBEKeySpec(secret, salt, ITERATIONS, KEY_LENGTH)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            Base64.encodeToString(factory.generateSecret(spec).encoded, Base64.NO_WRAP)
        } finally {
            spec.clearPassword()
        }
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
        a.size == b.size && MessageDigest.isEqual(a, b)

    companion object {
        private const val PREFS = "tuguan_lock_prefs"
        private const val KEY_TEXT_HASH = "text_hash"
        private const val KEY_TEXT_SALT = "text_salt"
        private const val KEY_PATTERN_HASH = "pattern_hash"
        private const val KEY_PATTERN_SALT = "pattern_salt"
        private const val KEY_BIOMETRIC = "biometric_enabled"
        private const val KEY_AUTO_LOCK = "auto_lock_millis"
        private const val ITERATIONS = 20_000
        private const val KEY_LENGTH = 256

        const val AUTO_LOCK_IMMEDIATE = 0L
        const val AUTO_LOCK_30S = 30_000L
        const val AUTO_LOCK_5M = 300_000L
        const val AUTO_LOCK_NEVER = Long.MAX_VALUE
    }
}
