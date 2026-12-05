package com.tuguan.privategallery.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * 微信风格的基础色板。固定配色、不跟随动态取色，保证各机型观感一致。
 */
object WeChatColors {
    val Green = Color(0xFF07C160)
    val GreenDark = Color(0xFF06AD56)
    val GreenLight = Color(0xFFE8F7EF)
    val Background = Color(0xFFEDEDED)
    val Surface = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFF191919)
    val TextSecondary = Color(0xFF888888)
    val Divider = Color(0xFFE5E5E5)
    val Red = Color(0xFFFA5151)
    val Link = Color(0xFF576B95)

    val DarkBackground = Color(0xFF191919)
    val DarkSurface = Color(0xFF232323)
    val DarkTextPrimary = Color(0xFFE5E5E5)
    val DarkTextSecondary = Color(0xFF999999)
    val DarkDivider = Color(0xFF333333)
}

/**
 * 统一字阶：5 档覆盖全部界面，层级靠 尺寸+字重+颜色 组合，不堆样式。
 */
val TuGuanTypography = Typography(
    // 顶栏/页面标题
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    // 弹窗标题、区块标题
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium),
    // 列表主文字
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    // 正文、输入框
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    // 次要说明、元信息
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    // 按钮
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    // 小标签
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium)
)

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
        typography = TuGuanTypography,
        content = content
    )
}
