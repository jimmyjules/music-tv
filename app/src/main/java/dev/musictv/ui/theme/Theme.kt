package dev.musictv.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/** TV Sound palette: dark slate background, amber accent (matches the app icon). */
object MusicColors {
    val Accent = Color(0xFFFFB020)
    val AccentDark = Color(0xFF8A5A00)
    val Background = Color(0xFF0C1418)
    val Surface = Color(0xFF17232A)
    val SurfaceVariant = Color(0xFF243540)
    val OnSurface = Color(0xFFF1F1F1)
    val OnSurfaceDim = Color(0xFFAAAAAA)
    val Focus = Color(0xFFFFFFFF)
}

private val colors = darkColorScheme(
    primary = MusicColors.Accent,
    onPrimary = Color.Black,
    primaryContainer = MusicColors.AccentDark,
    onPrimaryContainer = Color.White,
    secondary = MusicColors.Accent,
    onSecondary = Color.Black,
    secondaryContainer = MusicColors.SurfaceVariant,
    onSecondaryContainer = MusicColors.OnSurface,
    background = MusicColors.Background,
    onBackground = MusicColors.OnSurface,
    surface = MusicColors.Surface,
    onSurface = MusicColors.OnSurface,
    surfaceVariant = MusicColors.SurfaceVariant,
    onSurfaceVariant = MusicColors.OnSurfaceDim,
    inverseSurface = Color.White,
    inverseOnSurface = Color.Black,
    border = MusicColors.Focus,
    error = Color(0xFFFF6B6B),
)

private val typography = Typography(
    displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold),
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold),
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp),
)

object Dims {
    val ScreenPaddingH = 48.dp
    val ScreenPaddingV = 27.dp
    val CardSize = 150.dp
    val CardCorner = 8.dp
    val FocusBorder = 3.dp
}

val CardShape = RoundedCornerShape(Dims.CardCorner)

/** The white focus ring used on every focusable element. */
val Border3 = BorderStroke(Dims.FocusBorder, MusicColors.Focus)

val FocusBorder = Border(BorderStroke(Dims.FocusBorder, MusicColors.Focus), shape = CardShape)

@Composable
fun MusicTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
