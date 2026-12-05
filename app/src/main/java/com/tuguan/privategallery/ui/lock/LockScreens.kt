package com.tuguan.privategallery.ui.lock

import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.tuguan.privategallery.ui.theme.WeChatColors

private fun biometricAvailable(context: android.content.Context): Boolean =
    BiometricManager.from(context)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

private tailrec fun android.content.Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupLockScreen(lockManager: AppLockManager, onDone: () -> Unit) {
    val context = LocalContext.current
    val hasBiometric = remember { biometricAvailable(context) }

    var textDone by remember { mutableStateOf(lockManager.isTextSet()) }
    var patternDone by remember { mutableStateOf(lockManager.isPatternSet()) }
    var bioDone by remember { mutableStateOf(lockManager.isBiometricEnabled()) }

    var pwd1 by remember { mutableStateOf("") }
    var pwd2 by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    var firstPattern by remember { mutableStateOf<List<Int>?>(null) }
    var patternClear by remember { mutableStateOf(0) }
    var patternError by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("设置图管密码") },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = WeChatColors.Background,
                titleContentColor = WeChatColors.TextPrimary
            )
        )
    }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "请至少设置一种解锁方式。密码只保存在本机，忘记后无法找回，只能清除应用数据。",
                style = MaterialTheme.typography.bodyMedium
            )

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("文本密码", style = MaterialTheme.typography.titleMedium)
                    if (textDone) {
                        Text("已设置", color = MaterialTheme.colorScheme.primary)
                    } else {
                        OutlinedTextField(
                            value = pwd1,
                            onValueChange = { pwd1 = it },
                            label = { Text("密码（至少 4 位）") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pwd2,
                            onValueChange = { pwd2 = it },
                            label = { Text("再输入一次") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                when {
                                    pwd1.length < 4 -> message = "文本密码至少 4 位"
                                    pwd1 != pwd2 -> message = "两次输入的密码不一致"
                                    else -> {
                                        lockManager.setTextPassword(pwd1)
                                        textDone = true
                                        pwd1 = ""
                                        pwd2 = ""
                                        message = "文本密码已设置"
                                    }
                                }
                            }),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                when {
                                    pwd1.length < 4 -> message = "文本密码至少 4 位"
                                    pwd1 != pwd2 -> message = "两次输入的密码不一致"
                                    else -> {
                                        lockManager.setTextPassword(pwd1)
                                        textDone = true
                                        pwd1 = ""
                                        pwd2 = ""
                                        message = "文本密码已设置"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("保存文本密码") }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("手势密码", style = MaterialTheme.typography.titleMedium)
                    if (patternDone) {
                        Text("已设置", color = MaterialTheme.colorScheme.primary)
                    } else {
                        Text(
                            if (firstPattern == null) "绘制手势（至少连接 4 个点）" else "请再画一次确认",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        PatternLockView(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            clearSignal = patternClear,
                            onPatternComplete = { pattern ->
                                if (firstPattern == null) {
                                    firstPattern = pattern
                                    patternClear++
                                    patternError = null
                                } else if (pattern == firstPattern) {
                                    lockManager.setPattern(pattern)
                                    patternDone = true
                                    firstPattern = null
                                    patternClear++
                                    patternError = "手势密码已设置"
                                } else {
                                    patternError = "两次手势不一致，请重画"
                                    firstPattern = null
                                    patternClear++
                                }
                            },
                            onTooShort = { patternError = "至少连接 4 个点" }
                        )
                        patternError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        TextButton(onClick = {
                            firstPattern = null
                            patternClear++
                        }) { Text("重画") }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("指纹 / 生物识别", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    if (hasBiometric) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("启用指纹解锁", modifier = Modifier.weight(1f))
                            Switch(
                                checked = bioDone,
                                onCheckedChange = { checked ->
                                    if (checked && !textDone && !patternDone) {
                                        message = "请先设置文本密码或手势密码作为备用"
                                    } else {
                                        lockManager.setBiometricEnabled(checked)
                                        bioDone = checked
                                    }
                                }
                            )
                        }
                    } else {
                        Text("当前设备没有可用的生物特征，或尚未录入。")
                    }
                }
            }

            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Button(
                onClick = onDone,
                enabled = textDone || patternDone || bioDone,
                modifier = Modifier.fillMaxWidth()
            ) { Text("完成设置") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockScreen(lockManager: AppLockManager, onSuccess: () -> Unit) {
    val context = LocalContext.current
    val activity = context.findFragmentActivity()

    val hasText = lockManager.isTextSet()
    val hasPattern = lockManager.isPatternSet()
    val hasBio = lockManager.isBiometricEnabled()

    var method by remember {
        mutableStateOf(if (hasText) "text" else if (hasPattern) "pattern" else "biometric")
    }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var patternErrorSignal by remember { mutableStateOf(0) }
    var patternClearSignal by remember { mutableStateOf(0) }
    var bioError by remember { mutableStateOf<String?>(null) }

    fun checkText() {
        if (lockManager.verifyTextPassword(input)) {
            onSuccess()
        } else {
            error = "密码错误"
            input = ""
        }
    }

    fun startBiometric() {
        if (activity == null) {
            bioError = "当前环境无法启动生物识别"
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationFailed() {
                    bioError = "识别失败，请重试"
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED) {
                        bioError = errString.toString()
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("图管解锁")
            .setSubtitle("验证指纹或生物特征")
            .setNegativeButtonText("使用其他方式")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("图管已锁定") },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = WeChatColors.Background,
                titleContentColor = WeChatColors.TextPrimary
            )
        )
    }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("请选择一种方式解锁", style = MaterialTheme.typography.titleMedium)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasText) {
                    Button(onClick = { method = "text"; error = null }) { Text("文本密码") }
                }
                if (hasPattern) {
                    Button(onClick = { method = "pattern"; error = null }) { Text("手势密码") }
                }
            }

            when (method) {
                "text" -> {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text("输入密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { checkText() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(onClick = { checkText() }, modifier = Modifier.fillMaxWidth()) {
                        Text("解锁")
                    }
                }

                "pattern" -> {
                    PatternLockView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp),
                        errorSignal = patternErrorSignal,
                        clearSignal = patternClearSignal,
                        onPatternComplete = { pattern ->
                            if (lockManager.verifyPattern(pattern)) {
                                onSuccess()
                            } else {
                                error = "手势错误"
                                patternErrorSignal++
                            }
                        },
                        onTooShort = { error = "至少连接 4 个点" }
                    )
                }
            }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            if (hasBio) {
                Divider()
                Button(onClick = { startBiometric() }, modifier = Modifier.fillMaxWidth()) {
                    Text("使用指纹 / 生物识别解锁")
                }
                bioError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecuritySettingsScreen(
    lockManager: AppLockManager,
    onBack: () -> Unit,
    onLockRemoved: () -> Unit
) {
    val context = LocalContext.current
    val hasBiometric = remember { biometricAvailable(context) }

    var textDone by remember { mutableStateOf(lockManager.isTextSet()) }
    var patternDone by remember { mutableStateOf(lockManager.isPatternSet()) }
    var bioDone by remember { mutableStateOf(lockManager.isBiometricEnabled()) }
    var autoLock by remember { mutableStateOf(lockManager.autoLockMillis()) }

    var changingText by remember { mutableStateOf(false) }
    var pwd1 by remember { mutableStateOf("") }
    var pwd2 by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    var changingPattern by remember { mutableStateOf(false) }
    var firstPattern by remember { mutableStateOf<List<Int>?>(null) }
    var patternClear by remember { mutableStateOf(0) }
    var patternError by remember { mutableStateOf<String?>(null) }

    var showClearConfirm by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("安全设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = WeChatColors.TextPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = WeChatColors.Background,
                    titleContentColor = WeChatColors.TextPrimary,
                    navigationIconContentColor = WeChatColors.TextPrimary
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("文本密码", style = MaterialTheme.typography.titleMedium)
                    Text(if (textDone) "已设置" else "未设置")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { changingText = !changingText }) {
                            Text(if (changingText) "取消修改" else if (textDone) "修改" else "设置")
                        }
                        if (textDone && patternDone) {
                            TextButton(onClick = {
                                lockManager.clearTextPassword()
                                textDone = false
                                message = "文本密码已移除"
                            }) { Text("移除") }
                        }
                    }
                    if (changingText) {
                        OutlinedTextField(
                            value = pwd1,
                            onValueChange = { pwd1 = it },
                            label = { Text("新密码（至少 4 位）") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pwd2,
                            onValueChange = { pwd2 = it },
                            label = { Text("再输入一次") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                when {
                                    pwd1.length < 4 -> message = "至少 4 位"
                                    pwd1 != pwd2 -> message = "两次不一致"
                                    else -> {
                                        lockManager.setTextPassword(pwd1)
                                        textDone = true
                                        changingText = false
                                        pwd1 = ""
                                        pwd2 = ""
                                        message = "文本密码已更新"
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("保存") }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("手势密码", style = MaterialTheme.typography.titleMedium)
                    Text(if (patternDone) "已设置" else "未设置")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            changingPattern = !changingPattern
                            firstPattern = null
                            patternClear++
                        }) {
                            Text(if (changingPattern) "取消修改" else if (patternDone) "修改" else "设置")
                        }
                        if (patternDone && textDone) {
                            TextButton(onClick = {
                                lockManager.clearPattern()
                                patternDone = false
                                message = "手势密码已移除"
                            }) { Text("移除") }
                        }
                    }
                    if (changingPattern) {
                        Text(
                            if (firstPattern == null) "绘制新手势（至少 4 点）" else "再画一次确认"
                        )
                        PatternLockView(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            clearSignal = patternClear,
                            onPatternComplete = { pattern ->
                                if (firstPattern == null) {
                                    firstPattern = pattern
                                    patternClear++
                                    patternError = null
                                } else if (pattern == firstPattern) {
                                    lockManager.setPattern(pattern)
                                    patternDone = true
                                    changingPattern = false
                                    firstPattern = null
                                    patternClear++
                                    patternError = "手势密码已更新"
                                } else {
                                    patternError = "两次手势不一致，请重画"
                                    firstPattern = null
                                    patternClear++
                                }
                            },
                            onTooShort = { patternError = "至少连接 4 个点" }
                        )
                        patternError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("指纹 / 生物识别", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    if (hasBiometric) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("启用指纹解锁", modifier = Modifier.weight(1f))
                            Switch(
                                checked = bioDone,
                                enabled = textDone || patternDone,
                                onCheckedChange = { checked ->
                                    lockManager.setBiometricEnabled(checked)
                                    bioDone = checked
                                }
                            )
                        }
                        if (!textDone && !patternDone) {
                            Text("需要先保留文本密码或手势密码", color = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        Text("当前设备没有可用的生物特征。")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("自动锁定", style = MaterialTheme.typography.titleMedium)
                    listOf(
                        "进入后台立即锁定" to AppLockManager.AUTO_LOCK_IMMEDIATE,
                        "后台 30 秒后锁定" to AppLockManager.AUTO_LOCK_30S,
                        "后台 5 分钟后锁定" to AppLockManager.AUTO_LOCK_5M,
                        "不自动锁定" to AppLockManager.AUTO_LOCK_NEVER
                    ).forEach { (label, millis) ->
                        Button(
                            onClick = {
                                lockManager.setAutoLockMillis(millis)
                                autoLock = millis
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (autoLock == millis) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                contentColor = if (autoLock == millis) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        ) { Text(label) }
                    }
                }
            }

            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            TextButton(
                onClick = { showClearConfirm = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text("清除所有密码设置", color = MaterialTheme.colorScheme.error) }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清除所有密码") },
            text = { Text("清除后「图管」将不再需要解锁，确定继续吗？") },
            confirmButton = {
                TextButton(onClick = {
                    lockManager.clearAll()
                    showClearConfirm = false
                    onLockRemoved()
                }) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            }
        )
    }
}
