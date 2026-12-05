package com.tuguan.privategallery

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.tuguan.privategallery.data.SessionGuard
import com.tuguan.privategallery.ui.GalleryScreen
import com.tuguan.privategallery.ui.lock.AppLockManager
import com.tuguan.privategallery.ui.lock.SecuritySettingsScreen
import com.tuguan.privategallery.ui.lock.SetupLockScreen
import com.tuguan.privategallery.ui.lock.UnlockScreen
import com.tuguan.privategallery.ui.theme.TuGuanTheme

private enum class Destination { SETUP, UNLOCK, CONTENT }

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TuGuanTheme {
                AppRoot()
            }
        }
    }
}

@Composable
private fun AppRoot() {
    val context = LocalContext.current
    val lockManager = remember { AppLockManager(context.applicationContext) }

    var destination by remember {
        mutableStateOf(if (lockManager.isConfigured()) Destination.UNLOCK else Destination.SETUP)
    }
    var showSettings by remember { mutableStateOf(false) }
    var backgroundAt by remember { mutableStateOf(Long.MAX_VALUE) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, destination, lockManager) {
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                // 退到后台就把敏感内存清掉：DEK 归零、已解码的位图全部丢弃。
                // 回到前台时按需重新向 Keystore 解包，只多几毫秒。
                SessionGuard.purge()
                backgroundAt = System.currentTimeMillis()
            }

            override fun onStart(owner: LifecycleOwner) {
                if (destination == Destination.CONTENT) {
                    val elapsed = System.currentTimeMillis() - backgroundAt
                    if (elapsed >= lockManager.autoLockMillis()) {
                        SessionGuard.purge()
                        destination = Destination.UNLOCK
                        showSettings = false
                    }
                }
                backgroundAt = Long.MAX_VALUE
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    when {
        showSettings -> SecuritySettingsScreen(
            lockManager = lockManager,
            onBack = { showSettings = false },
            onLockRemoved = {
                showSettings = false
                destination = Destination.SETUP
            }
        )

        destination == Destination.SETUP -> SetupLockScreen(
            lockManager = lockManager,
            onDone = { destination = Destination.CONTENT }
        )

        destination == Destination.UNLOCK -> UnlockScreen(
            lockManager = lockManager,
            onSuccess = { destination = Destination.CONTENT }
        )

        destination == Destination.CONTENT -> GalleryScreen(
            onLock = {
                SessionGuard.purge()
                destination = Destination.UNLOCK
            },
            onOpenSecuritySettings = { showSettings = true }
        )
    }
}
