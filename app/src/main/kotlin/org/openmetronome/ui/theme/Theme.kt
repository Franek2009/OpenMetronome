package org.openmetronome.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openmetronome.OpenMetronomeApplication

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
