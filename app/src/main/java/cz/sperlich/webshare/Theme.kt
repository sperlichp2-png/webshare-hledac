package cz.sperlich.webshare

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

// Vlastní barvy appky: tmavé pozadí, jantarová pro přehrávání a výběr.
private val LightBrand = lightColorScheme(
    primary = Color(0xFF7D5200), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE0AE), onPrimaryContainer = Color(0xFF271900),
    secondary = Color(0xFF4C5A60), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE4E6), onSecondaryContainer = Color(0xFF12181D),
    tertiary = Color(0xFF1D4F7A), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCFE4F7), onTertiaryContainer = Color(0xFF0B2438),
    background = Color(0xFFF6F7F6), onBackground = Color(0xFF12181D),
    surface = Color(0xFFF6F7F6), onSurface = Color(0xFF12181D),
    surfaceVariant = Color(0xFFDDE3E3), onSurfaceVariant = Color(0xFF45524F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF2F1),
    surfaceContainer = Color(0xFFE9EDEC), surfaceContainerHigh = Color(0xFFE2E7E6),
    surfaceContainerHighest = Color(0xFFD8DFDE), outline = Color(0xFF6B787C), outlineVariant = Color(0xFFBFC9C8),
)

private val DarkBrand = darkColorScheme(
    primary = Color(0xFFFFC24B), onPrimary = Color(0xFF17130A),
    primaryContainer = Color(0xFF453510), onPrimaryContainer = Color(0xFFFFE0A3),
    secondary = Color(0xFFB4BEBD), onSecondary = Color(0xFF12181D),
    secondaryContainer = Color(0xFF263036), onSecondaryContainer = Color(0xFFF1F3F0),
    tertiary = Color(0xFF8FB8E8), onTertiary = Color(0xFF0F2140),
    tertiaryContainer = Color(0xFF17414A), onTertiaryContainer = Color(0xFFD5ECEF),
    background = Color(0xFF0C1014), onBackground = Color(0xFFF1F3F0),
    surface = Color(0xFF0C1014), onSurface = Color(0xFFF1F3F0),
    surfaceVariant = Color(0xFF263036), onSurfaceVariant = Color(0xFFB4BEBD),
    surfaceContainerLowest = Color(0xFF080B0E), surfaceContainerLow = Color(0xFF12181D),
    surfaceContainer = Color(0xFF151C21), surfaceContainerHigh = Color(0xFF1A2227),
    surfaceContainerHighest = Color(0xFF263036), outline = Color(0xFF6B787C), outlineVariant = Color(0xFF3A474C),
)

private val Archivo = FontFamily(
    Font(R.font.archivo_regular, FontWeight.Normal), Font(R.font.archivo_semi, FontWeight.SemiBold),
    Font(R.font.archivo_semi, FontWeight.Medium), Font(R.font.archivo_bold, FontWeight.Bold), Font(R.font.archivo_bold, FontWeight.Black),
)
/** Široký řez pro velké názvy. */
val Wide = FontFamily(Font(R.font.archivo_wide, FontWeight.Normal))

private val AppType = Typography().run {
    fun TextStyle.f() = copy(fontFamily = Archivo)
    copy(
        displayLarge.f(), displayMedium.f(), displaySmall.f(), headlineLarge.f(), headlineMedium.f(), headlineSmall.f(),
        titleLarge.f(), titleMedium.f(), titleSmall.f(), bodyLarge.f(), bodyMedium.f(), bodySmall.f(),
        labelLarge.f(), labelMedium.f(), labelSmall.f(),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

val canUseDynamicColor: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
fun isAppDark(mode: Int): Boolean = when (mode) {
    1 -> false
    2 -> true
    else -> isSystemInDarkTheme()
}

@Composable
fun AppTheme(mode: Int, dynamic: Boolean, content: @Composable () -> Unit) {
    val dark = isAppDark(mode)
    val ctx = LocalContext.current
    val scheme = when {
        dynamic && canUseDynamicColor -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> DarkBrand
        else -> LightBrand
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(colorScheme = scheme, shapes = AppShapes, typography = AppType, content = content)
}
