package app.leaf.viewer.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF1F6F54), onPrimary = Color.White,
    background = Color.White, onBackground = Color(0xFF1B1D1C),
    surface = Color.White, onSurface = Color(0xFF1B1D1C),
    surfaceVariant = Color(0xFFF1F3F2), onSurfaceVariant = Color(0xFF5D6461),
    surfaceContainer = Color(0xFFF1F3F2), surfaceContainerHighest = Color(0xFFE6E9E8),
    outline = Color(0xFF8A918E), outlineVariant = Color(0xFFE0E4E2),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8ACBB1), onPrimary = Color(0xFF06291D),
    background = Color(0xFF121413), onBackground = Color(0xFFE4E7E5),
    surface = Color(0xFF121413), onSurface = Color(0xFFE4E7E5),
    surfaceVariant = Color(0xFF1F2321), onSurfaceVariant = Color(0xFFA3ABA7),
    surfaceContainer = Color(0xFF1F2321), surfaceContainerHighest = Color(0xFF2B302E),
    outline = Color(0xFF78807C), outlineVariant = Color(0xFF2B302E),
)

@Composable
fun LeafTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
