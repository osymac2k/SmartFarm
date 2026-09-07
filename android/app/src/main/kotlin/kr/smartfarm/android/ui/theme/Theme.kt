package kr.smartfarm.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val SmartFarmColors = darkColorScheme(
    primary = Accent,
    onPrimary = Background,
    primaryContainer = AccentSoft,
    onPrimaryContainer = Accent,
    secondary = Blue,
    onSecondary = Background,
    tertiary = Purple,
    background = Background,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = Elevated,
    onSurfaceVariant = TextDim,
    outline = Line,
    outlineVariant = Line,
    error = Red,
    onError = TextPrimary,
)

private val SmartFarmTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp),
    bodyMedium = TextStyle(fontSize = 13.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelMedium = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.sp),
)

/** 앱은 관제 화면 특성상 항상 다크 테마를 사용한다. */
@Composable
fun SmartFarmTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = SmartFarmColors,
        typography = SmartFarmTypography,
        content = content,
    )
}
