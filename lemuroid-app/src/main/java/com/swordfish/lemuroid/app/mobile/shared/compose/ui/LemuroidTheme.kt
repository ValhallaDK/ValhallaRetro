package com.swordfish.lemuroid.app.mobile.shared.compose.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import com.swordfish.lemuroid.app.utils.android.compose.CenterFocusedItemSpec

private val LightColorScheme =
    lightColorScheme(
        primary = primaryLight,
        onPrimary = onPrimaryLight,
        primaryContainer = primaryContainerLight,
        onPrimaryContainer = onPrimaryContainerLight,
        secondary = secondaryLight,
        onSecondary = onSecondaryLight,
        secondaryContainer = secondaryContainerLight,
        onSecondaryContainer = onSecondaryContainerLight,
        tertiary = tertiaryLight,
        onTertiary = onTertiaryLight,
        tertiaryContainer = tertiaryContainerLight,
        onTertiaryContainer = onTertiaryContainerLight,
        error = errorLight,
        onError = onErrorLight,
        errorContainer = errorContainerLight,
        onErrorContainer = onErrorContainerLight,
        background = backgroundLight,
        onBackground = onBackgroundLight,
        surface = surfaceLight,
        onSurface = onSurfaceLight,
        surfaceVariant = surfaceVariantLight,
        onSurfaceVariant = onSurfaceVariantLight,
        outline = outlineLight,
        outlineVariant = outlineVariantLight,
        scrim = scrimLight,
        inverseSurface = inverseSurfaceLight,
        inverseOnSurface = inverseOnSurfaceLight,
        inversePrimary = inversePrimaryLight,
        surfaceDim = surfaceDimLight,
        surfaceBright = surfaceBrightLight,
        surfaceContainerLowest = surfaceContainerLowestLight,
        surfaceContainerLow = surfaceContainerLowLight,
        surfaceContainer = surfaceContainerLight,
        surfaceContainerHigh = surfaceContainerHighLight,
        surfaceContainerHighest = surfaceContainerHighestLight,
    )

private val DarkColorScheme =
    darkColorScheme(
        primary = primaryDark,
        onPrimary = onPrimaryDark,
        primaryContainer = primaryContainerDark,
        onPrimaryContainer = onPrimaryContainerDark,
        secondary = secondaryDark,
        onSecondary = onSecondaryDark,
        secondaryContainer = secondaryContainerDark,
        onSecondaryContainer = onSecondaryContainerDark,
        tertiary = tertiaryDark,
        onTertiary = onTertiaryDark,
        tertiaryContainer = tertiaryContainerDark,
        onTertiaryContainer = onTertiaryContainerDark,
        error = errorDark,
        onError = onErrorDark,
        errorContainer = errorContainerDark,
        onErrorContainer = onErrorContainerDark,
        background = backgroundDark,
        onBackground = onBackgroundDark,
        surface = surfaceDark,
        onSurface = onSurfaceDark,
        surfaceVariant = surfaceVariantDark,
        onSurfaceVariant = onSurfaceVariantDark,
        outline = outlineDark,
        outlineVariant = outlineVariantDark,
        scrim = scrimDark,
        inverseSurface = inverseSurfaceDark,
        inverseOnSurface = inverseOnSurfaceDark,
        inversePrimary = inversePrimaryDark,
        surfaceDim = surfaceDimDark,
        surfaceBright = surfaceBrightDark,
        surfaceContainerLowest = surfaceContainerLowestDark,
        surfaceContainerLow = surfaceContainerLowDark,
        surfaceContainer = surfaceContainerDark,
        surfaceContainerHigh = surfaceContainerHighDark,
        surfaceContainerHighest = surfaceContainerHighestDark,
    )

/** Persistent mobile appearance; emulator configuration is independent. */
enum class ValhallaAppearance(val label: String, val accent: Color, val base: Color, val panel: Color, val accentText: Color) {
    GOLD("Valhalla Gold", Color(0xFFEAC47B), Color(0xFF100F0D), Color(0xFF211E19), Color(0xFF251A08)),
    FROST("Niflheim Frost", Color(0xFF9DDCF4), Color(0xFF0B121C), Color(0xFF182837), Color(0xFF092330)),
    FIRE("Muspelheim Fire", Color(0xFFFFAB83), Color(0xFF180F10), Color(0xFF301C1A), Color(0xFF391409)),
    NEON("Retro Neon", Color(0xFFD8B2FF), Color(0xFF110C20), Color(0xFF251B39), Color(0xFF27103E)),
    ;

    fun colors() = DarkColorScheme.copy(
        primary = accent,
        onPrimary = accentText,
        primaryContainer = panel,
        onPrimaryContainer = accent,
        secondary = accent,
        onSecondary = accentText,
        secondaryContainer = panel,
        onSecondaryContainer = accent,
        tertiary = accent,
        onTertiary = accentText,
        background = base,
        onBackground = Color(0xFFF5EFE6),
        surface = base,
        onSurface = Color(0xFFF5EFE6),
        surfaceVariant = panel,
        onSurfaceVariant = Color(0xFFD3CFC8),
        outline = accent.copy(alpha = 0.65f),
        outlineVariant = accent.copy(alpha = 0.20f),
        surfaceDim = base,
        surfaceBright = panel,
        surfaceContainerLowest = base,
        surfaceContainerLow = panel,
        surfaceContainer = panel,
        surfaceContainerHigh = panel,
        surfaceContainerHighest = panel,
    )

    companion object {
        private const val KEY = "appearance"
        private fun prefs(context: Context) = context.getSharedPreferences("valhalla_appearance", Context.MODE_PRIVATE)
        fun read(context: Context): ValhallaAppearance =
            entries.firstOrNull { it.name == prefs(context).getString(KEY, null) } ?: GOLD
        fun save(context: Context, appearance: ValhallaAppearance) {
            prefs(context).edit().putString(KEY, appearance.name).apply()
        }

        @Composable
        fun observe(): ValhallaAppearance {
            val context = LocalContext.current.applicationContext
            var appearance by remember(context) { mutableStateOf(read(context)) }
            DisposableEffect(context) {
                val preferences = prefs(context)
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == KEY) appearance = read(context)
                }
                preferences.registerOnSharedPreferenceChangeListener(listener)
                onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
            }
            return appearance
        }
    }
}

private val ValhallaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

private val ValhallaTypography = Typography().let {
    it.copy(
        headlineMedium = it.headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = it.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = it.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = it.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LemuroidTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val appearance = ValhallaAppearance.observe()
    val colors = if (darkTheme) appearance.colors() else LightColorScheme

    MaterialTheme(colorScheme = colors, shapes = ValhallaShapes, typography = ValhallaTypography) {
        CompositionLocalProvider(
            LocalRippleThemeConfiguration provides RippleDefaults.InsetFocusRingRippleThemeConfiguration,
            LocalBringIntoViewSpec provides CenterFocusedItemSpec,
        ) {
            content()
        }
    }
}
