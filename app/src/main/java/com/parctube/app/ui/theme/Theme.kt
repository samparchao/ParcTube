package com.parctube.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

object Parc {
    val Background = Color(0xFF0B0D10)
    val Surface = Color(0xFF22262D)
    val SurfaceHigh = Color(0xFF2E333B)
    val Accent = Color(0xFFFF6877)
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
    // Outlines on chips and buttons: neutral, so unfocused controls don't all glow red.
    border = Color(0xFF3A3F47),
    borderVariant = Color(0xFF2E333B),
)

private val typography = Typography(
    // Fire TV runs at 960x540 dp, so sizes are tuned for that canvas.
    displaySmall = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp),
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 17.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp),
)

@Composable
fun ParcTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography) {
        // tv-material's default content colour is black outside a Surface, which made every
        // un-coloured heading invisible on the dark background.
        CompositionLocalProvider(LocalContentColor provides Parc.Text, content = content)
    }
}
