package com.tuguan.privategallery.data

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 锁屏 / 退到后台时统一清空敏感内存。
 *
 * 做两件事：
 * 1. 把内存里的 DEK 明文清零（[KeyVault.clearMemory]），下次需要时再向 Keystore 解包，代价几毫秒；
 * 2. 让所有登记的缓存（解码后的 Bitmap 等）整体失效。
 *
 * 注意这是「缩小窗口」而不是「消灭内存痕迹」：JVM 里仍可能有 GC 尚未回收的副本，
 * 真正防的是「设备被拷走 / 进程被 dump 时没有现成的密钥和明文图」。
 */
object SessionGuard {

    private val purgers = CopyOnWriteArrayList<() -> Unit>()

    fun register(purger: () -> Unit) {
        purgers.add(purger)
    }

    fun purge() {
        KeyVault.clearMemory()
        purgers.forEach { runCatching { it() } }
    }
}
