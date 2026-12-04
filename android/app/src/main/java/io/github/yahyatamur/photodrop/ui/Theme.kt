package io.github.yahyatamur.photodrop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val Ground = Color(0xFF0E0F11)
    val Surface = Color(0xFF17191D)
    val Raised = Color(0xFF1E2126)
    val Line = Color(0xFF4A4E56)
    val Text = Color(0xFFF2F2F0)
    val Muted = Color(0xFFA3A6AD)
    val Accent = Color(0xFFF5B83D)
    val Scrim = Color(0x990E0F11)
    val BadgeGray = Color(0xFF2A2D33)
    val CloseGray = Color(0xFF3A3D44)
    val Error = Color(0xFFFF8A80)
    val Delete = Color(0xFFE5484D)
}

@Composable
fun PhotoDropTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Accent,
            onPrimary = Palette.Ground,
            background = Palette.Ground,
            surface = Palette.Surface,
            onSurface = Palette.Text,
            surfaceContainerHigh = Palette.Raised,
        ),
        content = content,
    )
}
