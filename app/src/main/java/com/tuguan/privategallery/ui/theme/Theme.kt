package com.tuguan.privategallery.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * 微信风格的基础色板。强制使用固定配色，不跟随系统动态色，保证各机型观感一致。
 */
object WeChatColors {
    val Green = Color(0xFF07C160)
    val GreenDark = Color(0xFF06AD56)
    val GreenLight = Color(0xFFE8F7EF)
    val Background = Color(0xFFEDEDED)
    val Surface = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFF191919)
    val TextSecondary = Color(0xFF7F7F7F)
    val Divider = Color(0xFFE5E5E5)
    val Red = Color(0xFFFA5151)
    val Link = Color(0xFF576B95)

    val DarkBackground = Color(0xFF191919)
    val DarkSurface = Color(0xFF232323)
    val DarkTextPrimary = Color(0xFFE5E5E5)
    val DarkTextSecondary = Color(0xFF999999)
    val DarkDivider = Color(0xFF333333)
}

private val LightColors = lightColorScheme(
    primary = WeChatColors.Green,
    onPrimary = Color.White,
    primaryContainer = WeChatColors.GreenLight,
    onPrimaryContainer = WeChatColors.GreenDark,
    secondary = WeChatColors.Link,
    onSecondary = Color.White,
    background = WeChatColors.Background,
    onBackground = WeChatColors.TextPrimary,
    surface = WeChatColors.Surface,
    onSurface = WeChatColors.TextPrimary,
    surfaceVariant = Color(0xFFF7F7F7),
    onSurfaceVariant = WeChatColors.TextSecondary,
    outline = Color(0xFFD8D8D8),
    error = WeChatColors.Red,
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = WeChatColors.Green,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1B3D2A),
    onPrimaryContainer = Color(0xFFA8E6C1),
    secondary = WeChatColors.Link,
    onSecondary = Color.White,
    background = WeChatColors.DarkBackground,
    onBackground = WeChatColors.DarkTextPrimary,
    surface = WeChatColors.DarkSurface,
    onSurface = WeChatColors.DarkTextPrimary,
    surfaceVariant = Color(0xFF2C2C2C),
    onSurfaceVariant = WeChatColors.DarkTextSecondary,
    outline = Color(0xFF444444),
    error = WeChatColors.Red,
    onError = Color.White
)

@Composable
fun TuGuanTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // 微信的视觉在各机型上高度一致，因此不使用 Android 12+ 动态取色。
    val colorScheme = if (darkTheme) DarkColors else LightColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
