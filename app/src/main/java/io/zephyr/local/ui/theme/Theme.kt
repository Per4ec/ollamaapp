package io.zephyr.local.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import io.zephyr.local.data.AppThemes

/**
 * Theme palette for one of the supported [AppThemes]: OLED black, midnight
 * blue, light and warm paper. All UI colors are getters over [activePalette],
 * so switching the theme in Settings recomposes every screen at once.
 */
data class Palette(
    val isDark: Boolean,
    val ink: Color,
    val inkSoft: Color,
    val panel: Color,
    val panelHigh: Color,
    val panelHighest: Color,
    val surface: Color,
    val strokeSoft: Color,
    val strokeStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val accent: Color,
    val accentDim: Color,
    val accentInk: Color,
    val azure: Color,
    val violet: Color,
    val amber: Color,
    val rose: Color,
    val redSoft: Color,
    val greenSoft: Color,
    val moonBlue: Color,
    val userBubble: Color,
    val userBubbleBorder: Color,
    val thinkingSurface: Color,
    val thinkingBar: Color,
    val backdrop: List<Color>,
    val codeSurface: Color,
    val codeText: Color,
    val codeBorder: Color,
    val codeHeader: Color,
    val link: Color,
    val inlineCodeBg: Color,
    val errorBg: Color,
    val errorBorder: Color,
    val errorText: Color,
    val warning: Color,
    val success: Color,
    val drawerSurface: Color,
    val pickerStart: Color,
    val pickerEnd: Color,
    val pickerBorder: Color,
    val liquidFill: Color,
    val liquidInk: Color,
    val mote: Color
)

private val MoonBlueConst = Color(0xFF3B82F6)

private val OledPalette = Palette(
    isDark = true,
    ink = Color(0xFF0A0A0A),
    inkSoft = Color(0xFF111111),
    panel = Color(0xFF1E1E1E),
    panelHigh = Color(0xFF262626),
    panelHighest = Color(0xFF303030),
    surface = Color(0xFF161616),
    strokeSoft = Color(0x14FFFFFF),
    strokeStrong = Color(0x2BFFFFFF),
    textPrimary = Color(0xFFEDEDED),
    textSecondary = Color(0xFFA6A6A6),
    textTertiary = Color(0xFF737373),
    accent = Color(0xFFE6E6E6),
    accentDim = Color(0xFFDADADA),
    accentInk = Color(0xFF141414),
    azure = Color(0xFFDADADA),
    violet = Color(0xFFB4B4B4),
    amber = Color(0xFFD4A24C),
    rose = Color(0xFFE07A7A),
    redSoft = Color(0xFFF28B82),
    greenSoft = Color(0xFF9BC9B0),
    moonBlue = MoonBlueConst,
    userBubble = Color(0xFF2A2A2A),
    userBubbleBorder = Color(0xFF3B3B3B),
    thinkingSurface = Color(0xFF141414),
    thinkingBar = Color(0x33FFFFFF),
    backdrop = listOf(Color(0xFF0A0A0A), Color(0xFF101010), Color(0xFF070707)),
    codeSurface = Color(0xFF090C0F),
    codeText = Color(0xFFD6E2EA),
    codeBorder = Color(0x12FFFFFF),
    codeHeader = Color(0x08FFFFFF),
    link = Color(0xFF7CC4FF),
    inlineCodeBg = Color(0xFF12211E),
    errorBg = Color(0x22FF7A7A),
    errorBorder = Color(0x55FF7A7A),
    errorText = Color(0xFFFFB4B4),
    warning = Color(0xFFF5B84E),
    success = Color(0xFF9BC9B0),
    drawerSurface = Color(0xFF0E0E0E),
    pickerStart = Color(0xFF2E2E2E),
    pickerEnd = Color(0xFF181818),
    pickerBorder = Color(0x14FFFFFF),
    liquidFill = Color(0xFFF7F8FA),
    liquidInk = Color(0xFF101010),
    mote = Color.White
)

private val MidnightPalette = Palette(
    isDark = true,
    ink = Color(0xFF070B12),
    inkSoft = Color(0xFF0B111B),
    panel = Color(0xFF121A26),
    panelHigh = Color(0xFF182333),
    panelHighest = Color(0xFF1F2C3F),
    surface = Color(0xFF0D141F),
    strokeSoft = Color(0x1FFFFFFF),
    strokeStrong = Color(0x33A9C4E8),
    textPrimary = Color(0xFFE8EDF5),
    textSecondary = Color(0xFFA4B0C2),
    textTertiary = Color(0xFF6E7C90),
    accent = Color(0xFFDCE6F2),
    accentDim = Color(0xFFC7D4E6),
    accentInk = Color(0xFF0B111B),
    azure = Color(0xFF9DB8D9),
    violet = Color(0xFFA9B4C8),
    amber = Color(0xFFD4A24C),
    rose = Color(0xFFE07A7A),
    redSoft = Color(0xFFF28B82),
    greenSoft = Color(0xFF9BC9B0),
    moonBlue = MoonBlueConst,
    userBubble = Color(0xFF1A2638),
    userBubbleBorder = Color(0xFF2A3A52),
    thinkingSurface = Color(0xFF0C131D),
    thinkingBar = Color(0x33B7CCE8),
    backdrop = listOf(Color(0xFF070B12), Color(0xFF0B1320), Color(0xFF05080E)),
    codeSurface = Color(0xFF08111C),
    codeText = Color(0xFFD6E2F0),
    codeBorder = Color(0x14A9C4E8),
    codeHeader = Color(0x0AA9C4E8),
    link = Color(0xFF8FB8F0),
    inlineCodeBg = Color(0xFF132031),
    errorBg = Color(0x22FF7A7A),
    errorBorder = Color(0x55FF7A7A),
    errorText = Color(0xFFFFB4B4),
    warning = Color(0xFFF5B84E),
    success = Color(0xFF9BC9B0),
    drawerSurface = Color(0xFF0A1019),
    pickerStart = Color(0xFF1D293B),
    pickerEnd = Color(0xFF101925),
    pickerBorder = Color(0x1FA9C4E8),
    liquidFill = Color(0xFFF0F4FA),
    liquidInk = Color(0xFF0B111B),
    mote = Color(0xFFE6EEFA)
)

private val LightPalette = Palette(
    isDark = false,
    ink = Color(0xFFF4F4F2),
    inkSoft = Color(0xFFEDEDEA),
    panel = Color(0xFFFFFFFF),
    panelHigh = Color(0xFFF2F2EF),
    panelHighest = Color(0xFFE7E7E3),
    surface = Color(0xFFFAFAF8),
    strokeSoft = Color(0x16000000),
    strokeStrong = Color(0x33000000),
    textPrimary = Color(0xFF1A1A1A),
    textSecondary = Color(0xFF5C5C5C),
    textTertiary = Color(0xFF8A8A8A),
    accent = Color(0xFF1F1F1F),
    accentDim = Color(0xFF151515),
    accentInk = Color(0xFFFAFAFA),
    azure = Color(0xFF4B5563),
    violet = Color(0xFF6B7280),
    amber = Color(0xFFB7791F),
    rose = Color(0xFFB34A4A),
    redSoft = Color(0xFFB3261E),
    greenSoft = Color(0xFF2F7D54),
    moonBlue = MoonBlueConst,
    userBubble = Color(0xFFE8E8E4),
    userBubbleBorder = Color(0xFFD6D6D0),
    thinkingSurface = Color(0xFFEFEFEB),
    thinkingBar = Color(0x22000000),
    backdrop = listOf(Color(0xFFF4F4F2), Color(0xFFEFEFEC), Color(0xFFE9E9E5)),
    codeSurface = Color(0xFFF1F1EE),
    codeText = Color(0xFF24292F),
    codeBorder = Color(0x1F000000),
    codeHeader = Color(0x0A000000),
    link = Color(0xFF2563EB),
    inlineCodeBg = Color(0xFFE8E8E3),
    errorBg = Color(0x1FB3261E),
    errorBorder = Color(0x55B3261E),
    errorText = Color(0xFF9A1B13),
    warning = Color(0xFF9A6A17),
    success = Color(0xFF2F7D54),
    drawerSurface = Color(0xFFFAFAF8),
    pickerStart = Color(0xFFFFFFFF),
    pickerEnd = Color(0xFFF2F2EF),
    pickerBorder = Color(0x1A000000),
    liquidFill = Color(0xFF1F1F1F),
    liquidInk = Color(0xFFFAFAFA),
    mote = Color(0x99000000)
)

private val WarmPalette = Palette(
    isDark = false,
    ink = Color(0xFFF5EFE3),
    inkSoft = Color(0xFFEFE7D8),
    panel = Color(0xFFFBF6EC),
    panelHigh = Color(0xFFF0E8D9),
    panelHighest = Color(0xFFE6DCC8),
    surface = Color(0xFFF8F2E7),
    strokeSoft = Color(0x1A4A3B28),
    strokeStrong = Color(0x384A3B28),
    textPrimary = Color(0xFF2A2318),
    textSecondary = Color(0xFF6A5D4A),
    textTertiary = Color(0xFF93846E),
    accent = Color(0xFF3A2E1F),
    accentDim = Color(0xFF2A2116),
    accentInk = Color(0xFFFBF6EC),
    azure = Color(0xFF7A6A52),
    violet = Color(0xFF8A7A64),
    amber = Color(0xFFB07A26),
    rose = Color(0xFFB5544A),
    redSoft = Color(0xFFB3392F),
    greenSoft = Color(0xFF4E7F5B),
    moonBlue = MoonBlueConst,
    userBubble = Color(0xFFE9DFCC),
    userBubbleBorder = Color(0xFFD9CDB6),
    thinkingSurface = Color(0xFFF0E8D8),
    thinkingBar = Color(0x224A3B28),
    backdrop = listOf(Color(0xFFF5EFE3), Color(0xFFEFE6D5), Color(0xFFE9DEC8)),
    codeSurface = Color(0xFFF0E8D8),
    codeText = Color(0xFF33291C),
    codeBorder = Color(0x1F4A3B28),
    codeHeader = Color(0x0A4A3B28),
    link = Color(0xFF8A5A1F),
    inlineCodeBg = Color(0xFFE9DEC8),
    errorBg = Color(0x1FB3392F),
    errorBorder = Color(0x55B3392F),
    errorText = Color(0xFF8F2A22),
    warning = Color(0xFF9A6A17),
    success = Color(0xFF4E7F5B),
    drawerSurface = Color(0xFFF8F2E7),
    pickerStart = Color(0xFFFBF6EC),
    pickerEnd = Color(0xFFF0E8D9),
    pickerBorder = Color(0x1F4A3B28),
    liquidFill = Color(0xFF3A2E1F),
    liquidInk = Color(0xFFFBF6EC),
    mote = Color(0x994A3B28)
)

private val activePalette = mutableStateOf(OledPalette)

fun paletteFor(themeId: String?): Palette = when (AppThemes.coerce(themeId)) {
    AppThemes.MIDNIGHT -> MidnightPalette
    AppThemes.LIGHT -> LightPalette
    AppThemes.WARM -> WarmPalette
    else -> OledPalette
}

fun themeIsDark(themeId: String?): Boolean = paletteFor(themeId).isDark

val Ink: Color get() = activePalette.value.ink
val InkSoft: Color get() = activePalette.value.inkSoft
val Panel: Color get() = activePalette.value.panel
val PanelHigh: Color get() = activePalette.value.panelHigh
val PanelHighest: Color get() = activePalette.value.panelHighest
val Surface: Color get() = activePalette.value.surface
val StrokeSoft: Color get() = activePalette.value.strokeSoft
val StrokeStrong: Color get() = activePalette.value.strokeStrong
val TextPrimary: Color get() = activePalette.value.textPrimary
val TextSecondary: Color get() = activePalette.value.textSecondary
val TextTertiary: Color get() = activePalette.value.textTertiary
val Accent: Color get() = activePalette.value.accent
val AccentDim: Color get() = activePalette.value.accentDim
val AccentInk: Color get() = activePalette.value.accentInk
val Azure: Color get() = activePalette.value.azure
val Violet: Color get() = activePalette.value.violet
val Amber: Color get() = activePalette.value.amber
val Rose: Color get() = activePalette.value.rose
val RedSoft: Color get() = activePalette.value.redSoft
val GreenSoft: Color get() = activePalette.value.greenSoft
val MoonBlue: Color get() = activePalette.value.moonBlue
val UserBubble: Color get() = activePalette.value.userBubble
val UserBubbleBorder: Color get() = activePalette.value.userBubbleBorder
val ThinkingSurface: Color get() = activePalette.value.thinkingSurface
val ThinkingBar: Color get() = activePalette.value.thinkingBar

val CodeSurface: Color get() = activePalette.value.codeSurface
val CodeText: Color get() = activePalette.value.codeText
val CodeBorder: Color get() = activePalette.value.codeBorder
val CodeHeader: Color get() = activePalette.value.codeHeader
val LinkColor: Color get() = activePalette.value.link
val InlineCodeBg: Color get() = activePalette.value.inlineCodeBg
val ErrorBg: Color get() = activePalette.value.errorBg
val ErrorBorder: Color get() = activePalette.value.errorBorder
val ErrorText: Color get() = activePalette.value.errorText
val WarningColor: Color get() = activePalette.value.warning
val SuccessColor: Color get() = activePalette.value.success
val DrawerSurface: Color get() = activePalette.value.drawerSurface
val PickerStart: Color get() = activePalette.value.pickerStart
val PickerEnd: Color get() = activePalette.value.pickerEnd
val PickerBorder: Color get() = activePalette.value.pickerBorder
val LiquidFillColor: Color get() = activePalette.value.liquidFill
val LiquidInkColor: Color get() = activePalette.value.liquidInk
val MoteColor: Color get() = activePalette.value.mote
val BackdropColors: List<Color> get() = activePalette.value.backdrop
val IsDarkTheme: Boolean get() = activePalette.value.isDark

/** Translucent ink wash that flips from white-on-dark to black-on-light. */
fun wash(alpha: Float): Color =
    if (activePalette.value.isDark) Color.White.copy(alpha = alpha) else Color.Black.copy(alpha = alpha)

fun schemeFor(palette: Palette) = if (palette.isDark) {
    darkColorScheme(
        primary = palette.accent,
        onPrimary = palette.accentInk,
        primaryContainer = palette.panelHighest,
        onPrimaryContainer = palette.textPrimary,
        secondary = palette.azure,
        onSecondary = palette.ink,
        tertiary = palette.violet,
        background = palette.ink,
        onBackground = palette.textPrimary,
        surface = palette.panel,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.panelHigh,
        onSurfaceVariant = palette.textSecondary,
        surfaceContainer = palette.panel,
        surfaceContainerHigh = palette.panelHigh,
        surfaceContainerHighest = palette.panelHighest,
        outline = palette.strokeStrong,
        outlineVariant = palette.strokeSoft,
        error = palette.redSoft,
        onError = Color(0xFF2A0808)
    )
} else {
    lightColorScheme(
        primary = palette.accent,
        onPrimary = palette.accentInk,
        primaryContainer = palette.panelHighest,
        onPrimaryContainer = palette.textPrimary,
        secondary = palette.azure,
        onSecondary = palette.ink,
        tertiary = palette.violet,
        background = palette.ink,
        onBackground = palette.textPrimary,
        surface = palette.panel,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.panelHigh,
        onSurfaceVariant = palette.textSecondary,
        surfaceContainer = palette.panel,
        surfaceContainerHigh = palette.panelHigh,
        surfaceContainerHighest = palette.panelHighest,
        outline = palette.strokeStrong,
        outlineVariant = palette.strokeSoft,
        error = palette.redSoft,
        onError = Color.White
    )
}

val LType = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 38.sp,
        lineHeight = 42.sp,
        letterSpacing = (-1.0).sp
    ),
    displayMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 35.sp,
        letterSpacing = (-0.7).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 25.sp,
        lineHeight = 31.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 23.sp,
        letterSpacing = (-0.1).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.1.sp,
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None
        )
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.1.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        letterSpacing = 0.1.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        letterSpacing = 0.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        letterSpacing = 0.5.sp
    )
)

val Mono = FontFamily.Monospace

@Composable
fun LumenTheme(themeId: String = AppThemes.DEFAULT_ID, content: @Composable () -> Unit) {
    val id = AppThemes.coerce(themeId)
    val palette = remember(id) { paletteFor(id) }
    val scheme = remember(id) { schemeFor(palette) }
    SideEffect { activePalette.value = palette }
    MaterialTheme(
        colorScheme = scheme,
        typography = LType,
        content = content
    )
}
