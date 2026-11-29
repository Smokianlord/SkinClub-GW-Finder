package com.smokianlord.skinclubgwfinder.ui.theme

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object ScColors {
    val Bg = Color(0xFF121026)
    val Surface = Color(0xFF1C1A31)
    val Surface2 = Color(0xFF272440)
    val Surface3 = Color(0xFF342F56)
    val Line = Color(0xFF302C50)
    val LineStrong = Color(0xFF484377)
    val Text = Color(0xFFF7F6FF)
    val TextSoft = Color(0xFFDEDFF7)
    val Muted = Color(0xFF928DC4)

    val Pink = Color(0xFFFF33C8)
    val Hot = Color(0xFFFF005E)
    val Blue = Color(0xFF2203FB)
    val Violet = Color(0xFF5426FF)
    val QuizPurple = Color(0xFF9678FF)
    val Cyan = Color(0xFF00E5FF)
    val PromoText = Color(0xFFAAF5FF)
    val Lime = Color(0xFF48FF60)
    val Gold = Color(0xFFFFCC00)
    val Danger = Color(0xFFFF3D6E)
    val LinkColor = Color(0xFFFF82DE)
    val PrizePink = Color(0xFFFF96E2)
    val EndedText = Color(0xFFA09CCD)
    val LogsBg = Color(0xFF100E22)
    val LogsText = Color(0xFFBEBAEB)

    val AvatarPalette = listOf(Pink, Cyan, Lime, Gold, Hot, QuizPurple)

    fun mix(a: Color, b: Color, t: Float): Color {
        val k = t.coerceIn(0f, 1f)
        return Color(
            red = a.red * (1f - k) + b.red * k,
            green = a.green * (1f - k) + b.green * k,
            blue = a.blue * (1f - k) + b.blue * k,
            alpha = a.alpha * (1f - k) + b.alpha * k
        )
    }
}

@Composable
fun chamferShape(cutDp: Dp = 8.dp): Shape {
    val cutPx = with(LocalDensity.current) { cutDp.toPx() }
    return remember(cutPx) {
        GenericShape { size, _ ->
            val c = cutPx.coerceAtMost(minOf(size.width, size.height) / 2f)
            moveTo(c, 0f)
            lineTo(size.width, 0f)
            lineTo(size.width, size.height - c)
            lineTo(size.width - c, size.height)
            lineTo(0f, size.height)
            lineTo(0f, c)
            close()
        }
    }
}

@Composable
fun SkinClubBackdrop(modifier: Modifier = Modifier) {
    Spacer(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val hotBrush = Brush.radialGradient(
                    colors = listOf(ScColors.Hot.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(size.width * 0.12f, size.height * 0.08f),
                    radius = size.maxDimension * 0.55f
                )
                val violetBrush = Brush.radialGradient(
                    colors = listOf(ScColors.Violet.copy(alpha = 0.20f), Color.Transparent),
                    center = Offset(size.width * 0.92f, size.height * 0.22f),
                    radius = size.maxDimension * 0.50f
                )
                val pinkBrush = Brush.radialGradient(
                    colors = listOf(ScColors.Pink.copy(alpha = 0.10f), Color.Transparent),
                    center = Offset(size.width * 0.5f, size.height * 0.92f),
                    radius = size.maxDimension * 0.5f
                )
                onDrawBehind {
                    drawRect(color = ScColors.Bg)
                    drawCircle(brush = hotBrush, center = Offset(size.width * 0.12f, size.height * 0.08f), radius = size.maxDimension * 0.55f)
                    drawCircle(brush = violetBrush, center = Offset(size.width * 0.92f, size.height * 0.22f), radius = size.maxDimension * 0.50f)
                    drawCircle(brush = pinkBrush, center = Offset(size.width * 0.5f, size.height * 0.92f), radius = size.maxDimension * 0.5f)
                }
            }
    )
}

private val SkinClubDarkColorScheme = darkColorScheme(
    primary = ScColors.Hot,
    onPrimary = Color.White,
    primaryContainer = ScColors.Surface2,
    onPrimaryContainer = ScColors.Text,
    secondary = ScColors.Cyan,
    onSecondary = ScColors.Bg,
    tertiary = ScColors.Pink,
    background = ScColors.Bg,
    onBackground = ScColors.Text,
    surface = ScColors.Surface,
    onSurface = ScColors.Text,
    surfaceVariant = ScColors.Surface2,
    onSurfaceVariant = ScColors.Muted,
    outline = ScColors.LineStrong,
    error = ScColors.Danger
)

private val SkinClubTypography = Typography(
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 18.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 13.5.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 11.5.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
)

@Composable
fun SkinClubMobileTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SkinClubDarkColorScheme,
        typography = SkinClubTypography,
        content = content
    )
}
