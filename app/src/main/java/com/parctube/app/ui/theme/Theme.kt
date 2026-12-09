package com.parctube.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

object Parc {
    val Background = Color(0xFF0B0D10)
    val Surface = Color(0xFF22262D)
    val SurfaceHigh = Color(0xFF2E333B)
    val Accent = Color(0xFFFF5C39)
    val Text = Color(0xFFE8EAED)
    val TextMuted = Color(0xFF8E959F)
    val TextSoft = Color(0xFFC9CED6)
}

private val colors = darkColorScheme(
    primary = Parc.Accent,
    onPrimary = Color.White,
    background = Parc.Background,
    onBackground = Parc.Text,
    surface = Parc.Background,
    onSurface = Parc.Text,
    surfaceVariant = Parc.Surface,
    onSurfaceVariant = Parc.TextSoft,
    inverseSurface = Color(0xFFF2F3F5),
    inverseOnSurface = Parc.Background,
    border = Parc.Accent,
)

private val typography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 38.sp),
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 19.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp),
    labelSmall = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.5.sp),
)

@Composable
fun ParcTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
