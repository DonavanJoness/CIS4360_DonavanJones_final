package edu.temple.motionguard.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal val Navy = Color(0xFF0B1324)
internal val Panel = Color(0xFF17233A)
internal val Muted = Color(0xFFB5C4DA)
internal val Blue = Color(0xFF7AB6FF)
internal val Green = Color(0xFF68E5AE)
internal val Yellow = Color(0xFFFFD57A)
internal val Red = Color(0xFFFFA5AE)
internal val AlarmNavy = Color(0xFF2C101C)

private val colors = darkColorScheme(
    primary = Blue,
    onPrimary = Navy,
    background = Navy,
    onBackground = Color.White,
    surface = Panel,
    onSurface = Color.White,
    onSurfaceVariant = Muted,
    error = Red
)

@Composable
fun MotionGuardTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
