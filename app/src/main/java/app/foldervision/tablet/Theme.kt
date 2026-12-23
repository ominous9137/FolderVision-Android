package app.foldervision.tablet

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val light = lightColorScheme(
    primary = Color(0xFF1F6FB2),
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFCFE3F5),
    onSecondaryContainer = Color(0xFF0E2A42),
    background = Color.White,
    surface = Color.White,
    onSurface = Color(0xFF1C1F22),
    onSurfaceVariant = Color(0xFF5C6368),
    surfaceContainerLow = Color(0xFFF3F6F6),
    surfaceContainer = Color(0xFFECEFF0),
    outlineVariant = Color(0xFFD5DADC),
)

private val dark = darkColorScheme(
    primary = Color(0xFF7DB9EC),
    onPrimary = Color(0xFF06243C),
    secondaryContainer = Color(0xFF2B4B66),
    onSecondaryContainer = Color(0xFFDCECF9),
    background = Color(0xFF17191B),
    surface = Color(0xFF17191B),
    onSurface = Color(0xFFE6E8EA),
    onSurfaceVariant = Color(0xFFA3ABB0),
    surfaceContainerLow = Color(0xFF1E2123),
    surfaceContainer = Color(0xFF282C2F),
    outlineVariant = Color(0xFF3A4044),
)

@Composable
fun FolderVisionTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) dark else light, content = content)
