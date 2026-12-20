package org.openmetronome.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openmetronome.OpenMetronomeApplication

internal val LocalPalette = staticCompositionLocalOf { Appearance().current(true) }

@Composable
fun OpenMetronomeTheme(content: @Composable () -> Unit) {
    val application = LocalContext.current.applicationContext as? OpenMetronomeApplication
    val settings = application?.data?.appearance?.collectAsStateWithLifecycle()?.value ?: Appearance()
    val current = settings.current(isSystemInDarkTheme())
    val view = LocalView.current
    val window = androidx.activity.compose.LocalActivity.current?.window
    if (window != null && !view.isInEditMode) SideEffect {
        val light = foreground(current.background) != -1
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }
    PaletteTheme(current, content)
}

@Composable
internal fun PaletteTheme(palette: Palette, content: @Composable () -> Unit) {
    val scheme = remember(palette) {
        val p = palette
        val base = if (foreground(p.background) == -1) darkColorScheme() else lightColorScheme()
        val bg = Color(p.background)
        val panel = Color(p.surface)
        val text = Color(p.ink)
        val main = Color(readable(p.accent, p.background, 4.55))
        val onMain = Color(foreground(main.toArgb()))
        val muted = Color(readable(p.muted, p.surface, 4.5))
        val rule = Color(mix(p.background, p.ink, if (p.id == "high-contrast") .7 else .24))
        base.copy(
            primary = main, onPrimary = onMain, primaryContainer = panel, onPrimaryContainer = text,
            secondary = main, onSecondary = onMain, secondaryContainer = main, onSecondaryContainer = onMain,
            tertiary = main, onTertiary = onMain, tertiaryContainer = panel, onTertiaryContainer = text,
            background = bg, onBackground = text, surface = bg, onSurface = text, surfaceVariant = panel,
            onSurfaceVariant = muted, surfaceContainer = panel, surfaceContainerLow = panel,
            surfaceContainerHigh = panel, surfaceContainerHighest = panel, surfaceContainerLowest = bg,
            surfaceBright = panel, surfaceDim = bg, surfaceTint = Color.Transparent,
            inverseSurface = text, inverseOnSurface = bg, outline = Color(p.line), outlineVariant = rule,
            error = Color(readable(0xffdf403b.toInt(), p.surface, 4.6)),
        )
    }
    val shape = remember(palette.id) {
        val radius = when (palette.id) {
            "terminal", "retro-lcd", "redstone", "high-contrast", "art-deco" -> 0
            "arch-btw", "studio", "blueprint", "graphite" -> 4
            "pastel", "candy", "ocean", "liquid-glass" -> 22
            else -> 9
        }
        Shapes(medium = RoundedCornerShape(radius.dp))
    }
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme, shapes = shape, content = content)
    }
}
