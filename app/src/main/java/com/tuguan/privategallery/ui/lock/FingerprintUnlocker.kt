package com.tuguan.privategallery.ui.lock

import android.content.Context
import android.hardware.fingerprint.FingerprintManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper

/**
 * 指纹校验：直接用底层的 [FingerprintManager]，**不弹系统对话框**。
 *
 * 为什么不用 `androidx.biometric.BiometricPrompt`：它的弹框是 OEM 画的半屏浮层，
 * 标题、副标题、取消按钮一个都去不掉，放在这个全屏锁定页上又暗又突兀。
 * 而 FingerprintManager 只负责采样比对，界面全由我们自己画
 * ——一个指纹图标加一行提示就够了。
 *
 * 代价：它只认「指纹」这一种生物特征（不认人脸），且从 API 28 起被标记为废弃。
 * 在 API 28~35 上 AOSP 仍保留可用；个别只支持人脸的设备 isHardwareDetected 为 false，
 * 此时 [isAvailable] 返回 false，锁屏会自动退到手势 / 密码，不会把人挡在门外。
 */
class FingerprintUnlocker(private val context: Context) {

    @Suppress("DEPRECATION")
    private val manager: FingerprintManager? =
        context.getSystemService(Context.FINGERPRINT_SERVICE) as? FingerprintManager

    private var cancellation: CancellationSignal? = null

    /** 有指纹硬件，且系统里至少录了一枚指纹。 */
    @Suppress("DEPRECATION")
    fun isAvailable(): Boolean {
        val fm = manager ?: return false
        return runCatching { fm.isHardwareDetected && fm.hasEnrolledFingerprints() }.getOrDefault(false)
    }

    fun cancel() {
        runCatching { cancellation?.cancel() }
        cancellation = null
    }

    /**
     * 开始监听传感器。手指按上去由系统比对，结果回调到这里。
     *
     * [onFailed] 是「手指没对上」——此时传感器仍在监听，UI 只需提示重试；
     * [onError] 是「这一轮结束了」（取消、超时、尝试次数过多、硬件异常），需要退到次选方式。
     */
    @Suppress("DEPRECATION")
    fun start(
        onSucceeded: () -> Unit,
        onFailed: () -> Unit,
        onError: (code: Int, message: String) -> Unit
    ) {
        val fm = manager ?: run {
            onError(FingerprintManager.FINGERPRINT_ERROR_HW_NOT_PRESENT, "这台设备不支持指纹")
            return
        }
        cancel()

        val signal = CancellationSignal()
        cancellation = signal
        val callback = object : FingerprintManager.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: FingerprintManager.AuthenticationResult?) {
                cancellation = null
                onSucceeded()
            }

            override fun onAuthenticationFailed() {
                onFailed()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                cancellation = null
                onError(errorCode, errString?.toString().orEmpty())
            }
        }
        // crypto 传 null：只做「是不是本人」的判断，不绑定 Keystore 密钥。
        // 图管的密钥由 KeyVault 自己管，锁屏这一步只需要一个通过 / 不通过。
        runCatching { fm.authenticate(null, signal, 0, callback, Handler(Looper.getMainLooper())) }
            .onFailure { e ->
                cancellation = null
                onError(FingerprintManager.FINGERPRINT_ERROR_HW_UNAVAILABLE, e.message.orEmpty())
            }
    }

    /**
     * 把系统的错误码翻成一句人话。
     *
     * 系统给的 errString 是 OEM 本地化的，偶尔会是英文长句（"Too many attempts. Try again later."），
     * 直接用会在这个安静的白底页上格外扎眼，所以按类型收成一句话。
     */
    @Suppress("DEPRECATION")
    fun friendlyError(code: Int, fallbackLabel: String): String = when (code) {
        FingerprintManager.FINGERPRINT_ERROR_LOCKOUT,
        FingerprintManager.FINGERPRINT_ERROR_LOCKOUT_PERMANENT ->
            "指纹尝试次数过多，请用$fallbackLabel 解锁"

        FingerprintManager.FINGERPRINT_ERROR_CANCELED,
        FingerprintManager.FINGERPRINT_ERROR_USER_CANCELED ->
            "已取消指纹，请用$fallbackLabel 解锁"

        FingerprintManager.FINGERPRINT_ERROR_HW_UNAVAILABLE,
        FingerprintManager.FINGERPRINT_ERROR_HW_NOT_PRESENT ->
            "指纹暂不可用，请用$fallbackLabel 解锁"

        FingerprintManager.FINGERPRINT_ERROR_TIMEOUT ->
            "指纹识别超时，请用$fallbackLabel 解锁"

        else -> "指纹识别失败，请用$fallbackLabel 解锁"
    }
}
