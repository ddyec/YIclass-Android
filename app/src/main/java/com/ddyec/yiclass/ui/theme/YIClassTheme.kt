package com.ddyec.yiclass.ui.theme

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class AccentPreset(
    val id: Int,
    val name: String,
    val swatchLight: Color,
    val swatchDark: Color,
    val primaryLight: Color,
    val onPrimaryLight: Color,
    val primaryContainerLight: Color,
    val onPrimaryContainerLight: Color,
    val primaryDark: Color,
    val onPrimaryDark: Color,
    val primaryContainerDark: Color,
    val onPrimaryContainerDark: Color,
    val ambientLight: Color,
    val ambientDark: Color
)

val YIAccentPresets = listOf(
    AccentPreset(
        id = 0,
        name = "深海蓝",
        swatchLight = Color(0xFF1E5AF2),
        swatchDark = Color(0xFF72A8FF),
        primaryLight = Color(0xFF1E5AF2),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFDDE7FF),
        onPrimaryContainerLight = Color(0xFF0A2E7A),
        primaryDark = Color(0xFF72A8FF),
        onPrimaryDark = Color(0xFF061B44),
        primaryContainerDark = Color(0xFF183366),
        onPrimaryContainerDark = Color(0xFFDCE8FF),
        ambientLight = Color(0xFF3E78FF),
        ambientDark = Color(0xFF2B64DF)
    ),
    AccentPreset(
        id = 1,
        name = "翡松绿",
        swatchLight = Color(0xFF0E8768),
        swatchDark = Color(0xFF56DFB8),
        primaryLight = Color(0xFF0E8768),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFD2F5EA),
        onPrimaryContainerLight = Color(0xFF054231),
        primaryDark = Color(0xFF56DFB8),
        onPrimaryDark = Color(0xFF032E22),
        primaryContainerDark = Color(0xFF0F3D31),
        onPrimaryContainerDark = Color(0xFFCFF7EA),
        ambientLight = Color(0xFF16A07D),
        ambientDark = Color(0xFF147D61)
    ),
    AccentPreset(
        id = 2,
        name = "暮光紫",
        swatchLight = Color(0xFF6F44D9),
        swatchDark = Color(0xFFBC9AFF),
        primaryLight = Color(0xFF6F44D9),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFECE2FF),
        onPrimaryContainerLight = Color(0xFF34147A),
        primaryDark = Color(0xFFBC9AFF),
        onPrimaryDark = Color(0xFF26095E),
        primaryContainerDark = Color(0xFF332063),
        onPrimaryContainerDark = Color(0xFFECE2FF),
        ambientLight = Color(0xFF8358EE),
        ambientDark = Color(0xFF5C34BF)
    ),
    AccentPreset(
        id = 3,
        name = "琥珀橙",
        swatchLight = Color(0xFFC85A17),
        swatchDark = Color(0xFFFFA870),
        primaryLight = Color(0xFFC85A17),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFFE5D4),
        onPrimaryContainerLight = Color(0xFF592303),
        primaryDark = Color(0xFFFFA870),
        onPrimaryDark = Color(0xFF421800),
        primaryContainerDark = Color(0xFF4E260D),
        onPrimaryContainerDark = Color(0xFFFFE5D4),
        ambientLight = Color(0xFFE0732C),
        ambientDark = Color(0xFFB55114)
    ),
    AccentPreset(
        id = 4,
        name = "绯樱粉",
        swatchLight = Color(0xFFC92F5B),
        swatchDark = Color(0xFFFF86AA),
        primaryLight = Color(0xFFC92F5B),
        onPrimaryLight = Color(0xFFFFFFFF),
        primaryContainerLight = Color(0xFFFFDFE8),
        onPrimaryContainerLight = Color(0xFF5E0D25),
        primaryDark = Color(0xFFFF86AA),
        onPrimaryDark = Color(0xFF4A061B),
        primaryContainerDark = Color(0xFF52182C),
        onPrimaryContainerDark = Color(0xFFFFE1EA),
        ambientLight = Color(0xFFE44C77),
        ambientDark = Color(0xFFB42A54)
    )
)

@Immutable
data class CourseTone(
    val fillTop: Color,
    val fillBottom: Color,
    val stroke: Color,
    val accent: Color,
    val ink: Color,
    val onAccent: Color,
    val chipBg: Color
)

@Immutable
data class CategoryTone(
    val bg: Color,
    val fg: Color
)

enum class YICategory { BLUE, INDIGO, EMERALD, AMBER, TEAL, ROSE }

@Immutable
data class YIExtendedColors(
    val isDark: Boolean,
    val cardSurface: Color,
    val cardSurfaceElevated: Color,
    val sheetSurface: Color,
    val dockSurface: Color,
    val dockBorder: Color,
    val dockTopSpec: Color,
    val gridHairline: Color,
    val subtleDivider: Color,
    val breakBandBg: Color,
    val ambientPrimary: Color,
    val ambientSecondary: Color,
    val successBg: Color,
    val successFg: Color,
    val courseTones: List<CourseTone>,
    val categories: Map<YICategory, CategoryTone>
) {
    fun course(index: Int): CourseTone = courseTones[Math.floorMod(index, courseTones.size)]
    fun category(cat: YICategory): CategoryTone = categories[cat] ?: categories.getValue(YICategory.BLUE)
}

private val LightCourseTones = listOf(
    CourseTone(
        fillTop = Color(0xFFFFF4F6),
        fillBottom = Color(0xFFFFE9EF),
        stroke = Color(0xFFF3C6D3),
        accent = Color(0xFFD93B68),
        ink = Color(0xFF541227),
        onAccent = Color(0xFFFFFFFF),
        chipBg = Color(0xCCFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFFF2F6FF),
        fillBottom = Color(0xFFE7EFFF),
        stroke = Color(0xFFC4D7FF),
        accent = Color(0xFF2559E6),
        ink = Color(0xFF0E2874),
        onAccent = Color(0xFFFFFFFF),
        chipBg = Color(0xCCFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFFEEFCF7),
        fillBottom = Color(0xFFDEF6EE),
        stroke = Color(0xFFB3E5D4),
        accent = Color(0xFF0D8666),
        ink = Color(0xFF074031),
        onAccent = Color(0xFFFFFFFF),
        chipBg = Color(0xCCFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFFFFF8EC),
        fillBottom = Color(0xFFFFEFD4),
        stroke = Color(0xFFF0D29E),
        accent = Color(0xFFB86900),
        ink = Color(0xFF4C2A00),
        onAccent = Color(0xFFFFFFFF),
        chipBg = Color(0xCCFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFFF7F2FF),
        fillBottom = Color(0xFFEDE2FF),
        stroke = Color(0xFFD8C2FF),
        accent = Color(0xFF7940CC),
        ink = Color(0xFF351369),
        onAccent = Color(0xFFFFFFFF),
        chipBg = Color(0xCCFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFFEEF8FF),
        fillBottom = Color(0xFFE0F0FD),
        stroke = Color(0xFFB7DCFC),
        accent = Color(0xFF0E74B8),
        ink = Color(0xFF073252),
        onAccent = Color(0xFFFFFFFF),
        chipBg = Color(0xCCFFFFFF)
    )
)

private val DarkCourseTones = listOf(
    CourseTone(
        fillTop = Color(0xFF3C202C),
        fillBottom = Color(0xFF2B1620),
        stroke = Color(0xFF613347),
        accent = Color(0xFFFF86AA),
        ink = Color(0xFFFFEBF1),
        onAccent = Color(0xFF3B0819),
        chipBg = Color(0x1CFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFF1F2F55),
        fillBottom = Color(0xFF16213E),
        stroke = Color(0xFF35508C),
        accent = Color(0xFF82B0FF),
        ink = Color(0xFFEBF2FF),
        onAccent = Color(0xFF071A47),
        chipBg = Color(0x1CFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFF173B33),
        fillBottom = Color(0xFF102A24),
        stroke = Color(0xFF276154),
        accent = Color(0xFF56DFB8),
        ink = Color(0xFFE3FBF4),
        onAccent = Color(0xFF042D23),
        chipBg = Color(0x1CFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFF3C2C17),
        fillBottom = Color(0xFF2C2010),
        stroke = Color(0xFF664C26),
        accent = Color(0xFFF8BF60),
        ink = Color(0xFFFFF3DF),
        onAccent = Color(0xFF382000),
        chipBg = Color(0x1CFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFF332250),
        fillBottom = Color(0xFF24183A),
        stroke = Color(0xFF563A85),
        accent = Color(0xFFCCA2FF),
        ink = Color(0xFFF5ECFF),
        onAccent = Color(0xFF240A4B),
        chipBg = Color(0x1CFFFFFF)
    ),
    CourseTone(
        fillTop = Color(0xFF19354B),
        fillBottom = Color(0xFF122636),
        stroke = Color(0xFF2B5B7E),
        accent = Color(0xFF6FC7FC),
        ink = Color(0xFFE6F6FF),
        onAccent = Color(0xFF042238),
        chipBg = Color(0x1CFFFFFF)
    )
)

private val LightCategories = mapOf(
    YICategory.BLUE to CategoryTone(Color(0xFFE3ECFF), Color(0xFF1E5AF2)),
    YICategory.INDIGO to CategoryTone(Color(0xFFEDE8FF), Color(0xFF6442CB)),
    YICategory.EMERALD to CategoryTone(Color(0xFFDEF6EC), Color(0xFF0D8666)),
    YICategory.AMBER to CategoryTone(Color(0xFFFFF0D6), Color(0xFFB86900)),
    YICategory.TEAL to CategoryTone(Color(0xFFE0F3FA), Color(0xFF0B7596)),
    YICategory.ROSE to CategoryTone(Color(0xFFFFE6EC), Color(0xFFC92A4C))
)

private val DarkCategories = mapOf(
    YICategory.BLUE to CategoryTone(Color(0xFF182C54), Color(0xFF82B1FF)),
    YICategory.INDIGO to CategoryTone(Color(0xFF27214B), Color(0xFFC4A5FF)),
    YICategory.EMERALD to CategoryTone(Color(0xFF14352B), Color(0xFF58DFB8)),
    YICategory.AMBER to CategoryTone(Color(0xFF382914), Color(0xFFF8BF5E)),
    YICategory.TEAL to CategoryTone(Color(0xFF132F3E), Color(0xFF64CCE9)),
    YICategory.ROSE to CategoryTone(Color(0xFF3A1D28), Color(0xFFFF89A9))
)

val LocalYIColors = staticCompositionLocalOf {
    val defaultScheme = buildColorScheme(dark = false, preset = YIAccentPresets[0])
    buildExtendedColors(dark = false, scheme = defaultScheme, preset = YIAccentPresets[0], dynamic = false)
}

/**
 * Derives every structural surface, hairline, break-band wash, and floating dock tint
 * directly from the active Material 3 [ColorScheme] so both curated themes and Android 12+
 * Material You dynamic color palettes stay 100% cohesive with zero jarring hue clashes.
 */
private fun buildExtendedColors(
    dark: Boolean,
    scheme: ColorScheme,
    preset: AccentPreset,
    dynamic: Boolean
): YIExtendedColors {
    val cardSurf = if (dark) scheme.surfaceContainerLow else scheme.surfaceContainerLowest
    val cardElev = if (dark) scheme.surfaceContainer else scheme.surfaceContainerLowest
    val dockSurf = if (dark) {
        scheme.surfaceContainerHigh.copy(alpha = 0.88f)
    } else {
        scheme.surfaceContainerLowest.copy(alpha = 0.96f)
    }
    return YIExtendedColors(
        isDark = dark,
        cardSurface = cardSurf,
        cardSurfaceElevated = cardElev,
        sheetSurface = cardSurf,
        dockSurface = dockSurf,
        dockBorder = scheme.outlineVariant.copy(alpha = if (dark) 0.44f else 0.88f),
        dockTopSpec = if (dark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.92f),
        gridHairline = scheme.outlineVariant.copy(alpha = if (dark) 0.36f else 0.56f),
        subtleDivider = scheme.outlineVariant.copy(alpha = if (dark) 0.28f else 0.44f),
        // Whisper-soft luminance tint directly over the sheet surface — seamless under any dynamic hue
        breakBandBg = scheme.onSurface.copy(alpha = if (dark) 0.025f else 0.020f),
        ambientPrimary = if (dynamic) scheme.primary else if (dark) preset.ambientDark else preset.ambientLight,
        ambientSecondary = if (dynamic) scheme.tertiary else if (dark) Color(0xFF4F3494) else Color(0xFF8E63F0),
        successBg = if (dark) Color(0xFF13382C) else Color(0xFFD4F5E5),
        successFg = if (dark) Color(0xFF6BEBC4) else Color(0xFF0A5C42),
        courseTones = if (dark) DarkCourseTones else LightCourseTones,
        categories = if (dark) DarkCategories else LightCategories
    )
}

private fun buildColorScheme(dark: Boolean, preset: AccentPreset): ColorScheme {
    return if (dark) {
        darkColorScheme(
            primary = preset.primaryDark,
            onPrimary = preset.onPrimaryDark,
            primaryContainer = preset.primaryContainerDark,
            onPrimaryContainer = preset.onPrimaryContainerDark,
            secondary = Color(0xFFB7C2DF),
            onSecondary = Color(0xFF1E273B),
            secondaryContainer = Color(0xFF1F2739),
            onSecondaryContainer = Color(0xFFDBE4F8),
            tertiary = Color(0xFFDDBBF0),
            onTertiary = Color(0xFF3D2250),
            tertiaryContainer = Color(0xFF4D2F63),
            onTertiaryContainer = Color(0xFFF4E0FF),
            error = Color(0xFFFF8A8A),
            onError = Color(0xFF560909),
            errorContainer = Color(0xFF6E1A1A),
            onErrorContainer = Color(0xFFFFDAD6),
            background = Color(0xFF0B0E15),
            onBackground = Color(0xFFF2F5FB),
            surface = Color(0xFF0B0E15),
            onSurface = Color(0xFFF2F5FB),
            surfaceVariant = Color(0xFF21293B),
            onSurfaceVariant = Color(0xFF939EB5),
            // Matches official M3 dark elevation hierarchy: lowest < surface < low < default < high < highest
            surfaceContainerLowest = Color(0xFF07090E),
            surfaceContainerLow = Color(0xFF131823),
            surfaceContainer = Color(0xFF19202F),
            surfaceContainerHigh = Color(0xFF212A3D),
            surfaceContainerHighest = Color(0xFF2C3750),
            outline = Color(0xFF69748D),
            outlineVariant = Color(0xFF2A344B)
        )
    } else {
        lightColorScheme(
            primary = preset.primaryLight,
            onPrimary = preset.onPrimaryLight,
            primaryContainer = preset.primaryContainerLight,
            onPrimaryContainer = preset.onPrimaryContainerLight,
            secondary = Color(0xFF4F5B78),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFE5EBFA),
            onSecondaryContainer = Color(0xFF2D3752),
            tertiary = Color(0xFF6E4E86),
            onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFF3E2FF),
            onTertiaryContainer = Color(0xFF492A61),
            error = Color(0xFFC92A2A),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFFE3E3),
            onErrorContainer = Color(0xFF7D1414),
            background = Color(0xFFF5F6FA),
            onBackground = Color(0xFF111520),
            surface = Color(0xFFF5F6FA),
            onSurface = Color(0xFF111520),
            surfaceVariant = Color(0xFFE3E7F1),
            onSurfaceVariant = Color(0xFF616A7D),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFEEF1F7),
            surfaceContainer = Color(0xFFE7ECF5),
            surfaceContainerHigh = Color(0xFFE0E5F0),
            surfaceContainerHighest = Color(0xFFD6DDE9),
            outline = Color(0xFF798399),
            outlineVariant = Color(0xFFDDE2EE)
        )
    }
}

private val YIShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val YITypography = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 15.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
)

object YIMotion {
    fun <T> expressiveSpring() = spring<T>(dampingRatio = 0.72f, stiffness = 420f)
    fun <T> snappySpring() = spring<T>(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium)
}

@Composable
fun YIClassTheme(
    themeMode: Int = -1,
    dynamicColor: Boolean = false,
    accentPresetId: Int = 0,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        1 -> false
        2 -> true
        else -> systemDark
    }
    val preset = YIAccentPresets.getOrElse(accentPresetId) { YIAccentPresets[0] }
    val context = LocalContext.current
    val useDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val dynamicContext = if (useDynamic) context else null
    val scheme = remember(dark, preset, useDynamic, dynamicContext) {
        if (useDynamic) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            buildColorScheme(dark, preset)
        }
    }
    val extended = remember(dark, scheme, preset, useDynamic) {
        buildExtendedColors(dark = dark, scheme = scheme, preset = preset, dynamic = useDynamic)
    }

    CompositionLocalProvider(LocalYIColors provides extended) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = YIShapes,
            typography = YITypography,
            content = content
        )
    }
}
