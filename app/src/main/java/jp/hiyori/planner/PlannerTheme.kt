package jp.hiyori.planner

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

private val lightColors = lightColorScheme(
    primary = Color(0xFF50338A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9DFFF),
    onPrimaryContainer = Color(0xFF30165F),
    secondaryContainer = Color(0xFFEDE5F8),
    onSecondaryContainer = Color(0xFF362450),
    background = Color(0xFFF8F7FC),
    onBackground = Color(0xFF201A2D),
    surface = Color.White,
    onSurface = Color(0xFF201A2D),
    surfaceVariant = Color(0xFFF1ECF7),
    onSurfaceVariant = Color(0xFF5D526B),
    outline = Color(0xFF786A84),
    outlineVariant = Color(0xFFDFD7E8),
)

private val darkWarning = Color(0xFFF2DE93)

private val darkColors = darkColorScheme(
    primary = Color(0xFFA8CCFA),
    onPrimary = Color(0xFF122842),
    primaryContainer = Color(0xFF263748),
    onPrimaryContainer = Color(0xFFDCEBFF),
    inversePrimary = Color(0xFF284D77),
    secondary = Color(0xFFC9C9C9),
    onSecondary = Color(0xFF242424),
    secondaryContainer = Color(0xFF292929),
    onSecondaryContainer = Color(0xFFEDEDED),
    background = Color.Black,
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF0D0D0D),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF242424),
    onSurfaceVariant = Color(0xFFBFBFBF),
    surfaceTint = Color(0xFFBBBBBB),
    inverseSurface = Color(0xFFE4E4E4),
    inverseOnSurface = Color(0xFF212121),
    outline = Color(0xFF909090),
    outlineVariant = Color(0xFF3B3B3B),
    error = darkWarning,
    onError = Color(0xFF2E260D),
    errorContainer = Color(0xFF433817),
    onErrorContainer = Color(0xFFFFF1C4),
    surfaceDim = Color.Black,
    surfaceBright = Color(0xFF343434),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF121212),
    surfaceContainer = Color(0xFF191919),
    surfaceContainerHigh = Color(0xFF222222),
    surfaceContainerHighest = Color(0xFF2B2B2B),
)

private val plannerFont = FontFamily(
    Font(R.font.zen_kaku_medium, FontWeight.Medium),
    Font(R.font.zen_kaku_bold, FontWeight.Bold),
)

private fun TextStyle.plannerText(weight: FontWeight = FontWeight.Medium) =
    copy(fontFamily = plannerFont, fontWeight = weight)

private val plannerTypography = Typography().run {
    Typography(
        displayLarge = displayLarge.plannerText(FontWeight.Bold),
        displayMedium = displayMedium.plannerText(FontWeight.Bold),
        displaySmall = displaySmall.plannerText(FontWeight.Bold),
        headlineLarge = headlineLarge.plannerText(FontWeight.Bold),
        headlineMedium = headlineMedium.plannerText(FontWeight.Bold),
        headlineSmall = headlineSmall.plannerText(FontWeight.Bold),
        titleLarge = titleLarge.plannerText(FontWeight.Bold),
        titleMedium = titleMedium.plannerText(FontWeight.Bold),
        titleSmall = titleSmall.plannerText(FontWeight.Bold),
        bodyLarge = bodyLarge.plannerText(),
        bodyMedium = bodyMedium.plannerText(),
        bodySmall = bodySmall.plannerText(),
        labelLarge = labelLarge.plannerText(FontWeight.Bold),
        labelMedium = labelMedium.plannerText(FontWeight.Bold),
        labelSmall = labelSmall.plannerText(FontWeight.Bold),
    )
}

internal val holidayInk: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFFFF8086) else Color(0xFFAF2638)

internal val overdueInk: Color
    @Composable get() = if (isSystemInDarkTheme()) darkWarning else Color(0xFF9C3156)

internal val saturdayInk: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFFA3B7D1) else Color(0xFF3D548D)

@Composable
internal fun PlannerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColors else lightColors,
        typography = plannerTypography,
        content = content,
    )
}
