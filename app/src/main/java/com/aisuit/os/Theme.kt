package com.aisuit.os

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Suit {
    val Bg = Color(0xFF181715)
    val Card = Color(0xFF21201D)
    val CardHigh = Color(0xFF26241F)
    val Border = Color(0xFF2D2B27)
    val Text = Color(0xFFECEAE4)
    val Muted = Color(0xFF9C988F)
    val Accent = Color(0xFFD97757)
    val AccentSoft = Color(0x33D97757)
    val Sage = Color(0xFF5C8D6B)
    val SageSoft = Color(0x335C8D6B)
    val Danger = Color(0xFFB3402A)
    val OnAccent = Color(0xFF1B120C)
}

private val SuitScheme = darkColorScheme(
    primary = Suit.Accent,
    onPrimary = Suit.OnAccent,
    primaryContainer = Suit.AccentSoft,
    onPrimaryContainer = Suit.Text,
    secondary = Suit.Sage,
    onSecondary = Color(0xFF0F1712),
    tertiary = Suit.Sage,
    background = Suit.Bg,
    onBackground = Suit.Text,
    surface = Suit.Bg,
    onSurface = Suit.Text,
    surfaceVariant = Suit.Card,
    onSurfaceVariant = Suit.Muted,
    outline = Suit.Border,
    outlineVariant = Suit.Border,
    error = Suit.Danger,
    onError = Suit.Text,
    scrim = Color(0xFF000000)
)

private val SuitTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp, lineHeight = 26.sp, color = Suit.Text
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp, lineHeight = 22.sp, color = Suit.Text
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal,
        fontSize = 15.sp, lineHeight = 22.sp, color = Suit.Text
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal,
        fontSize = 14.sp, lineHeight = 21.sp, color = Suit.Text
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal,
        fontSize = 12.sp, lineHeight = 17.sp, color = Suit.Muted
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp, lineHeight = 18.sp, color = Suit.Text
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium,
        fontSize = 11.sp, lineHeight = 14.sp, color = Suit.Muted
    )
)

private val SuitShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AiSuitTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SuitScheme,
        typography = SuitTypography,
        shapes = SuitShapes,
        content = content
    )
}
