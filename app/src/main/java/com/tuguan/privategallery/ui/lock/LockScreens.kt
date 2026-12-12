package com.tuguan.privategallery.ui.lock

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tuguan.privategallery.ui.theme.WeChatColors

/** 这台设备能不能用指纹：有硬件 + 已录入。只认指纹，不认人脸。 */
private fun biometricAvailable(context: android.content.Context): Boolean =
    FingerprintUnlocker(context).isAvailable()

/** 微信设置页风格的分组：白底圆角块，行间细分割线。 */
@Composable
private fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(WeChatColors.Surface)
    ) { content() }
}

@Composable
private fun SettingsRow(
    title: String,
    value: String? = null,
    showArrow: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = WeChatColors.TextPrimary)
        Spacer(Modifier.weight(1f))
        if (value != null) {
            Text(value, style = MaterialTheme.typography.bodyMedium, color = WeChatColors.TextSecondary)
            Spacer(Modifier.width(4.dp))
        }
        trailing?.invoke()
        if (showArrow) {
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = WeChatColors.TextSecondary.copy(alpha = 0.6f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun GroupDivider() {
    Divider(
        color = WeChatColors.Divider,
        thickness = 0.5.dp,
        modifier = Modifier.padding(start = 16.dp)
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = WeChatColors.TextSecondary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

@Composable
private fun PrimaryButton(
    text: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = WeChatColors.Green,
            contentColor = WeChatColors.Surface,
            disabledContainerColor = WeChatColors.Green.copy(alpha = 0.35f),
            disabledContentColor = WeChatColors.Surface
        ),
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupLockScreen(lockManager: AppLockManager, onDone: () -> Unit) {
    var pwd1 by remember { mutableStateOf("") }
    var pwd2 by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    fun save() {
        when {
            pwd1.length < 4 -> message = "密码至少 4 位"
            pwd1 != pwd2 -> message = "两次输入不一致"
            else -> {
                lockManager.setTextPassword(pwd1)
                onDone()
            }
        }
    }

    Scaffold(containerColor = WeChatColors.Background) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(64.dp))

            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(WeChatColors.GreenLight),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = null,
                    tint = WeChatColors.Green,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.height(16.dp))
            Text("设置解锁密码", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "密码只保存在本机，忘记无法找回",
                style = MaterialTheme.typography.bodySmall,
                color = WeChatColors.TextSecondary
            )
            Spacer(Modifier.height(32.dp))

            OutlinedTextField(
                value = pwd1,
                onValueChange = { pwd1 = it },
                placeholder = { Text("密码（至少 4 位）") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                colors = lockFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = pwd2,
                onValueChange = { pwd2 = it },
                placeholder = { Text("确认密码") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                colors = lockFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )

            message?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = WeChatColors.Red, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(20.dp))
            PrimaryButton("开始使用", onClick = { save() })

            Spacer(Modifier.height(16.dp))
            // 首设只要求密码：手势、指纹是「用顺手了再说」的事，放进安全设置里
            Text(
                "手势解锁、指纹解锁可以稍后在「安全」里添加",
                style = MaterialTheme.typography.bodySmall,
                color = WeChatColors.TextSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun lockFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = WeChatColors.Green,
    unfocusedBorderColor = WeChatColors.Divider,
    focusedContainerColor = WeChatColors.Surface,
    unfocusedContainerColor = WeChatColors.Surface
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockScreen(lockManager: AppLockManager, onSuccess: () -> Unit) {
    val context = LocalContext.current
    val fingerprint = remember { FingerprintUnlocker(context.applicationContext) }

    val hasPattern = lockManager.isPatternSet()
    val hasBio = lockManager.isBiometricEnabled()
    val bioUsable = hasBio && biometricAvailable(context)

    /** 退到哪一级：手势优先于密码。 */
    val fallbackLabel = if (hasPattern) "手势" else "密码"

    // 只呈现一种方式，优先级：指纹 > 手势 > 密码。
    // 但优先级不能变成「唯一出路」——指纹被系统锁定、传感器抖动、用户误触取消，
    // 都必须能落到下一级，否则用户会被自己的锁挡在门外。
    var method by remember {
        mutableStateOf(
            when {
                bioUsable -> "biometric"
                hasPattern -> "pattern"
                else -> "text"
            }
        )
    }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember {
        mutableStateOf(if (hasBio && !bioUsable) "指纹当前不可用，请用$fallbackLabel 解锁" else null)
    }
    var patternErrorSignal by remember { mutableStateOf(0) }
    var patternClearSignal by remember { mutableStateOf(0) }
    /** 加一次就重弹一次指纹：首次进入与「重新识别」共用同一条路径。 */
    var bioAttempt by remember { mutableStateOf(0) }
    /** 传感器是否正在等手指。用来做那个很轻的呼吸圈。 */
    var bioScanning by remember { mutableStateOf(false) }
    /** 刚按了一次但没对上：图标转红提示重试。 */
    var bioFailed by remember { mutableStateOf(false) }

    fun checkText() {
        if (lockManager.verifyTextPassword(input)) {
            onSuccess()
        } else {
            error = "密码错误"
            input = ""
        }
    }

    fun startFingerprint() {
        bioScanning = true
        bioFailed = false
        fingerprint.start(
            onSucceeded = { onSuccess() },
            onFailed = {
                // 手指没对上，传感器还在监听，让它接着按，不切方式
                bioFailed = true
            },
            onError = { code, _ ->
                bioScanning = false
                bioFailed = false
                note = fingerprint.friendlyError(code, fallbackLabel)
                method = if (hasPattern) "pattern" else "text"
            }
        )
    }

    // 进页面（或点了「重新识别」）就直接开始监听，不用再点一次按钮
    LaunchedEffect(bioAttempt) {
        if (method == "biometric") startFingerprint()
    }

    // 切到别的方式就立刻停下传感器，别让它在后台一直亮着
    LaunchedEffect(method) {
        if (method != "biometric") {
            fingerprint.cancel()
            bioScanning = false
            bioFailed = false
        }
    }
    DisposableEffect(Unit) {
        onDispose { fingerprint.cancel() }
    }

    Scaffold(containerColor = WeChatColors.Background) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(72.dp))

            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(WeChatColors.GreenLight),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = null,
                    tint = WeChatColors.Green,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.height(16.dp))
            Text("图管已锁定", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(28.dp))

            when (method) {
                "biometric" -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // 呼吸圈：只在等手指时轻轻起伏，安静地说「我在听」。
                    // 不用系统弹框，是因为 OEM 那层浮层又暗又挤，和这个白底页面完全不搭。
                    val transition = rememberInfiniteTransition(label = "finger")
                    val breath by transition.animateFloat(
                        initialValue = 0f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1500),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "breath"
                    )
                    val ringAlpha = if (bioScanning) 0.10f + 0.12f * breath else 0.08f

                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            modifier = Modifier
                                .size(128.dp)
                                .clip(CircleShape)
                                .background(WeChatColors.Green.copy(alpha = ringAlpha))
                        )
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(CircleShape)
                                .background(WeChatColors.GreenLight)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    // 点一下重新开始一轮（超时或被系统收回后能自己再来）
                                    bioAttempt++
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Filled.Fingerprint,
                                contentDescription = "指纹解锁",
                                tint = if (bioFailed) WeChatColors.Red else WeChatColors.Green,
                                modifier = Modifier.size(44.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = if (bioFailed) "没识别上，请再试一次" else "轻触指纹传感器",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (bioFailed) WeChatColors.Red else WeChatColors.TextSecondary
                    )
                    TextButton(onClick = {
                        method = if (hasPattern) "pattern" else "text"
                    }) {
                        Text(
                            "用$fallbackLabel 解锁",
                            style = MaterialTheme.typography.bodySmall,
                            color = WeChatColors.TextSecondary.copy(alpha = 0.75f)
                        )
                    }
                }

                "pattern" -> PatternLockView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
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

                else -> {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("输入密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { checkText() }),
                        colors = lockFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(16.dp))
                    PrimaryButton("解锁", onClick = { checkText() })
                }
            }

            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = WeChatColors.Red, style = MaterialTheme.typography.bodySmall)
            }

            note?.let {
                Spacer(Modifier.height(12.dp))
                Text(
                    it,
                    color = WeChatColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
            }

            // 指纹已启用、当前却停在其他方式上（被降级了）：留一个回去的入口
            if (hasBio && method != "biometric") {
                Spacer(Modifier.height(20.dp))
                TextButton(onClick = {
                    error = null
                    note = null
                    method = "biometric"
                    bioAttempt++
                }) {
                    Icon(
                        Icons.Filled.Fingerprint,
                        contentDescription = null,
                        tint = WeChatColors.Green,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("改用指纹", color = WeChatColors.Green)
                }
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
        containerColor = WeChatColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("安全") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = WeChatColors.TextPrimary)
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
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsGroup {
                SettingsRow(
                    title = "文本密码",
                    value = if (textDone) "已设置" else "未设置",
                    showArrow = !changingText,
                    onClick = { if (!changingText) changingText = true }
                )
                if (changingText) {
                    GroupDivider()
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = pwd1,
                            onValueChange = { pwd1 = it },
                            placeholder = { Text("新密码（至少 4 位）") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            colors = lockFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pwd2,
                            onValueChange = { pwd2 = it },
                            placeholder = { Text("确认密码") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            colors = lockFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton("保存", modifier = Modifier.weight(1f)) {
                                when {
                                    pwd1.length < 4 -> message = "密码至少 4 位"
                                    pwd1 != pwd2 -> message = "两次输入不一致"
                                    else -> {
                                        lockManager.setTextPassword(pwd1)
                                        textDone = true
                                        changingText = false
                                        pwd1 = ""
                                        pwd2 = ""
                                        message = null
                                    }
                                }
                            }
                            TextButton(onClick = { changingText = false }) {
                                Text("取消", color = WeChatColors.TextSecondary)
                            }
                        }
                    }
                }
                if (textDone && patternDone) {
                    GroupDivider()
                    SettingsRow(
                        title = "移除文本密码",
                        onClick = {
                            lockManager.clearTextPassword()
                            textDone = false
                            message = null
                        }
                    )
                }
            }

            SettingsGroup {
                SettingsRow(
                    title = "手势密码",
                    value = if (patternDone) "已设置" else "未设置",
                    showArrow = !changingPattern,
                    onClick = {
                        if (!changingPattern) {
                            changingPattern = true
                            firstPattern = null
                            patternClear++
                        }
                    }
                )
                if (changingPattern) {
                    GroupDivider()
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            if (firstPattern == null) "绘制新手势，至少 4 个点" else "再画一次确认",
                            style = MaterialTheme.typography.bodySmall,
                            color = WeChatColors.TextSecondary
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
                                    patternError = null
                                } else {
                                    patternError = "两次不一致，请重画"
                                    firstPattern = null
                                    patternClear++
                                }
                            },
                            onTooShort = { patternError = "至少连接 4 个点" }
                        )
                        patternError?.let {
                            Text(it, color = WeChatColors.Red, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            firstPattern = null
                            patternError = null
                            patternClear++
                        }) { Text("重画", color = WeChatColors.TextSecondary) }
                    }
                }
                if (patternDone && textDone) {
                    GroupDivider()
                    SettingsRow(
                        title = "移除手势密码",
                        onClick = {
                            lockManager.clearPattern()
                            patternDone = false
                            message = null
                        }
                    )
                }
            }

            if (hasBiometric) {
                SettingsGroup {
                    SettingsRow(
                        title = "指纹解锁",
                        trailing = {
                            Switch(
                                checked = bioDone,
                                enabled = textDone || patternDone,
                                onCheckedChange = { checked ->
                                    lockManager.setBiometricEnabled(checked)
                                    bioDone = checked
                                },
                                colors = SwitchDefaults.colors(checkedTrackColor = WeChatColors.Green)
                            )
                        }
                    )
                }
            }

            SettingsGroup {
                SettingsRow(title = "自动锁定", value = autoLockLabel(autoLock))
                GroupDivider()
                listOf(
                    "立即锁定" to AppLockManager.AUTO_LOCK_IMMEDIATE,
                    "30 秒" to AppLockManager.AUTO_LOCK_30S,
                    "5 分钟" to AppLockManager.AUTO_LOCK_5M,
                    "不自动锁" to AppLockManager.AUTO_LOCK_NEVER
                ).forEach { (label, millis) ->
                    GroupDivider()
                    SettingsRow(
                        title = label,
                        onClick = {
                            lockManager.setAutoLockMillis(millis)
                            autoLock = millis
                        },
                        trailing = {
                            if (autoLock == millis) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = WeChatColors.Green,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    )
                }
            }

            message?.let {
                Text(it, color = WeChatColors.Red, style = MaterialTheme.typography.bodySmall)
            }

            SettingsGroup {
                SettingsRow(
                    title = "清除所有密码",
                    onClick = { showClearConfirm = true },
                    trailing = {
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = WeChatColors.TextSecondary.copy(alpha = 0.6f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = WeChatColors.Surface,
            title = { Text("清除所有密码", style = MaterialTheme.typography.titleMedium) },
            text = { Text("清除后无需解锁即可使用", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = {
                    lockManager.clearAll()
                    showClearConfirm = false
                    onLockRemoved()
                }) { Text("清除", color = WeChatColors.Red) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("取消", color = WeChatColors.TextSecondary)
                }
            }
        )
    }
}

private fun autoLockLabel(millis: Long): String = when (millis) {
    AppLockManager.AUTO_LOCK_IMMEDIATE -> "立即"
    AppLockManager.AUTO_LOCK_30S -> "30 秒"
    AppLockManager.AUTO_LOCK_5M -> "5 分钟"
    else -> "不自动锁"
}
