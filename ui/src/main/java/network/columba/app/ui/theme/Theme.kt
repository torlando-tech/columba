package network.columba.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

@Composable
fun ColumbaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    selectedTheme: AppTheme = PresetTheme.VIBRANT,
    content: @Composable () -> Unit,
) {
    val colorScheme =
        when {
            // Dynamic (Material You) theme - extracts from wallpaper on Android 12+
            selectedTheme == PresetTheme.DYNAMIC && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                val dynamicScheme = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                // Override outlineVariant to match outline for visible OutlinedButton borders
                dynamicScheme.copy(outlineVariant = dynamicScheme.outline)
            }
            // All other themes use static color schemes from AppTheme
            else -> selectedTheme.getColorScheme(darkTheme)
        }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            // Not every host is an Activity: layoutlib previews (Paparazzi) and
            // wrapped contexts hand us something else, so only tint the system
            // bars when an actual Activity window is available.
            val activity = view.context as? Activity
            if (activity != null) {
                val window = activity.window
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !darkTheme
                insetsController.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content,
    )
}
