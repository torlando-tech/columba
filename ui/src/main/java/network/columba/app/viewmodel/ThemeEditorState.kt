package network.columba.app.viewmodel

import androidx.compose.ui.graphics.Color

/**
 * Color role selection for theme editing
 */
enum class ColorRole {
    PRIMARY,
    SECONDARY,
    TERTIARY,
}

/**
 * State for the theme editor screen
 */
@androidx.compose.runtime.Immutable
data class ThemeEditorState(
    val themeId: Long? = null,
    val themeName: String = "",
    val themeDescription: String = "",
    // Default purple
    val primarySeedColor: Color = Color(0xFF6200EE),
    // Default teal
    val secondarySeedColor: Color = Color(0xFF03DAC6),
    // Default red
    val tertiarySeedColor: Color = Color(0xFFB00020),
    val selectedColorRole: ColorRole = ColorRole.PRIMARY,
    // Auto-generate secondary/tertiary from primary
    val useHarmonizedColors: Boolean = true,
    // Backup of custom colors before harmonization (for toggle restoration)
    val lastCustomSecondaryColor: Color? = null,
    val lastCustomTertiaryColor: Color? = null,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null,
)

