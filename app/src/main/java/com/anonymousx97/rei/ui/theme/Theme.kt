package com.anonymousx97.rei.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// Botanical sage Material 3 fallback palette matching the Rei clover icon (used on API 24-30).
private val DarkColorScheme = darkColorScheme(
    background = Color(0xFF0F140E),
    surface = Color(0xFF151B14),
    surfaceVariant = Color(0xFF222B20),
    surfaceContainerLowest = Color(0xFF0A0F09),
    surfaceContainerLow = Color(0xFF151C14),
    surfaceContainer = Color(0xFF1A2218),
    surfaceContainerHigh = Color(0xFF242E22),
    surfaceContainerHighest = Color(0xFF2F3A2C),
    onBackground = Color(0xFFE2E6DE),
    onSurface = Color(0xFFE2E6DE),
    onSurfaceVariant = Color(0xFFC2C9BD),
    outline = Color(0xFF434E40),
    outlineVariant = Color(0xFF2E372B),
    primary = Color(0xFFA4D49E),
    onPrimary = Color(0xFF103815),
    primaryContainer = Color(0xFF1C3522),
    onPrimaryContainer = Color(0xFFCBE8C6),
    secondary = Color(0xFFB9CCB4),
    onSecondary = Color(0xFF243423),
    secondaryContainer = Color(0xFF394B37),
    onSecondaryContainer = Color(0xFFD5E8CF),
    tertiary = Color(0xFF7FD99B),
    onTertiary = Color(0xFF07381B),
    tertiaryContainer = Color(0xFF16522C),
    onTertiaryContainer = Color(0xFFA8F5BE),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val LightColorScheme = lightColorScheme(
    background = Color(0xFFF6FAF4),
    surface = Color(0xFFEEF4EB),
    surfaceVariant = Color(0xFFE0E9DC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F7EF),
    surfaceContainer = Color(0xFFEDF3EA),
    surfaceContainerHigh = Color(0xFFE3ECE0),
    surfaceContainerHighest = Color(0xFFDCE6D8),
    onBackground = Color(0xFF181D17),
    onSurface = Color(0xFF181D17),
    onSurfaceVariant = Color(0xFF424940),
    outline = Color(0xFF72796F),
    outlineVariant = Color(0xFFC2CDBD),
    primary = Color(0xFF2D5A36),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCBE8C6),
    onPrimaryContainer = Color(0xFF0C2010),
    secondary = Color(0xFF51634F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD4E8CF),
    onSecondaryContainer = Color(0xFF101F10),
    tertiary = Color(0xFF1E7E43),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC6F2D2),
    onTertiaryContainer = Color(0xFF04210F),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

private val ReiTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.25).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.3.sp
    )
)

private val ReiShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SwiftSlateTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(activity.window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ReiTypography,
        shapes = ReiShapes,
        content = content
    )
}
