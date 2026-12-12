package com.bai.studio.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ═══════════════════════════════════════════════════════════
// BAI-STUDIO — Executive Obsidian & Multi-Preset Theme System
// Aligned with A-eye-HQ Visual Architecture
// ═══════════════════════════════════════════════════════════

enum class BaiThemePreset(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val isLight: Boolean = false
) {
    EXECUTIVE_OBSIDIAN(
        id = "executive_obsidian",
        displayName = "Executive Obsidian",
        subtitle = "Futuristic obsidian-glass SOC palette with precision cyan accents"
    ),
    MIDNIGHT_SLATE(
        id = "midnight_slate",
        displayName = "Midnight Slate",
        subtitle = "Low-glare charcoal-indigo for long focus"
    ),
    WARM_OBSIDIAN(
        id = "warm_obsidian",
        displayName = "Warm Obsidian",
        subtitle = "Warm reduced-blue dark for late nights"
    ),
    SOFT_FOREST(
        id = "soft_forest",
        displayName = "Soft Forest",
        subtitle = "Calm slate-teal dark for easy reading"
    ),
    HIGH_CONTRAST_BW(
        id = "high_contrast_bw",
        displayName = "High Contrast B/W",
        subtitle = "Crisp pure black & white monochrome for maximum legibility"
    ),
    LOW_CONTRAST_BW(
        id = "low_contrast_bw",
        displayName = "Low Contrast B/W",
        subtitle = "Soft muted grayscale for minimal eye strain"
    ),
    DAYLIGHT_SLATE(
        id = "daylight_slate",
        displayName = "Daylight Slate",
        subtitle = "Crisp low-glare light slate for bright environments",
        isLight = true
    );

    companion object {
        fun fromId(raw: String?): BaiThemePreset =
            entries.find { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: EXECUTIVE_OBSIDIAN
    }
}

enum class BaiUiMode(
    val id: String,
    val displayName: String,
    val subtitle: String
) {
    EXECUTIVE_COMMAND(
        id = "executive_command",
        displayName = "Executive Command",
        subtitle = "Immersive obsidian-glass command center with floating dock"
    ),
    CLASSIC(
        id = "classic",
        displayName = "Classic Workbench",
        subtitle = "Standard Material navigation bar & tab layout"
    );

    companion object {
        fun fromId(raw: String?): BaiUiMode =
            entries.find { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: EXECUTIVE_COMMAND
    }
}

enum class BaiReadingScale(
    val id: String,
    val displayName: String,
    val bodySp: Float,
    val codeSp: Float,
    val lineHeightSp: Float
) {
    COMPACT("compact", "Compact", 13f, 12f, 19f),
    COMFORTABLE("comfortable", "Comfortable", 14.5f, 13f, 22f),
    LARGE("large", "Large", 16f, 14.5f, 25f);

    companion object {
        fun fromId(raw: String?): BaiReadingScale =
            entries.find { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: COMFORTABLE
    }
}

data class BaiPaletteSpec(
    val bgArgb: Long,
    val surfaceArgb: Long,
    val surfaceElevatedArgb: Long,
    val surfaceSubtleArgb: Long,
    val codeBgArgb: Long,
    val borderArgb: Long,
    val textPrimaryArgb: Long,
    val textSecondaryArgb: Long,
    val textMutedArgb: Long,
    val accentPrimaryArgb: Long,
    val accentSecondaryArgb: Long,
    val successArgb: Long,
    val dangerArgb: Long,
    val warningArgb: Long,
    val userBubbleArgb: Long,
    val replyBubbleArgb: Long,
    val errorBubbleArgb: Long
)

object BaiPalettes {
    val executiveObsidian = BaiPaletteSpec(
        bgArgb = 0xFF06090FL,
        surfaceArgb = 0xFF0B111DL,
        surfaceElevatedArgb = 0xFF111A2CL,
        surfaceSubtleArgb = 0xFF0E1626L,
        codeBgArgb = 0xFF04070CL,
        borderArgb = 0xFF1E3250L,
        textPrimaryArgb = 0xFFF1F5F9L,
        textSecondaryArgb = 0xFFCBD5E1L,
        textMutedArgb = 0xFF64748BL,
        accentPrimaryArgb = 0xFF38BDF8L,
        accentSecondaryArgb = 0xFF818CF8L,
        successArgb = 0xFF34D399L,
        dangerArgb = 0xFFF87171L,
        warningArgb = 0xFFFBBF24L,
        userBubbleArgb = 0xFF102A43L,
        replyBubbleArgb = 0xFF0F172AL,
        errorBubbleArgb = 0xFF2B1219L
    )

    val midnightSlate = BaiPaletteSpec(
        bgArgb = 0xFF0F131AL,
        surfaceArgb = 0xFF151B24L,
        surfaceElevatedArgb = 0xFF1C2430L,
        surfaceSubtleArgb = 0xFF121720L,
        codeBgArgb = 0xFF111722L,
        borderArgb = 0xFF283344L,
        textPrimaryArgb = 0xFFE6ECF4L,
        textSecondaryArgb = 0xFFC5D0E0L,
        textMutedArgb = 0xFF94A3B8L,
        accentPrimaryArgb = 0xFF67C3F8L,
        accentSecondaryArgb = 0xFFEAB354L,
        successArgb = 0xFF5AD88DL,
        dangerArgb = 0xFFF27979L,
        warningArgb = 0xFFF2C15AL,
        userBubbleArgb = 0xFF192638L,
        replyBubbleArgb = 0xFF141B26L,
        errorBubbleArgb = 0xFF2C181CL
    )

    val warmObsidian = BaiPaletteSpec(
        bgArgb = 0xFF121110L,
        surfaceArgb = 0xFF1A1816L,
        surfaceElevatedArgb = 0xFF23201DL,
        surfaceSubtleArgb = 0xFF161412L,
        codeBgArgb = 0xFF161412L,
        borderArgb = 0xFF332E29L,
        textPrimaryArgb = 0xFFECE6DDL,
        textSecondaryArgb = 0xFFD0C7BAL,
        textMutedArgb = 0xFFA59C8FL,
        accentPrimaryArgb = 0xFF82C4E6L,
        accentSecondaryArgb = 0xFFE8B05CL,
        successArgb = 0xFF6DD493L,
        dangerArgb = 0xFFEF827AL,
        warningArgb = 0xFFEAC266L,
        userBubbleArgb = 0xFF25211CL,
        replyBubbleArgb = 0xFF191715L,
        errorBubbleArgb = 0xFF2E1B18L
    )

    val softForest = BaiPaletteSpec(
        bgArgb = 0xFF0E1618L,
        surfaceArgb = 0xFF141F22L,
        surfaceElevatedArgb = 0xFF1B292DL,
        surfaceSubtleArgb = 0xFF111B1DL,
        codeBgArgb = 0xFF10191CL,
        borderArgb = 0xFF26393FL,
        textPrimaryArgb = 0xFFE4EFEFL,
        textSecondaryArgb = 0xFFC1D4D4L,
        textMutedArgb = 0xFF90AAAAFL,
        accentPrimaryArgb = 0xFF6FD0C8L,
        accentSecondaryArgb = 0xFFE7B662L,
        successArgb = 0xFF63D99BL,
        dangerArgb = 0xFFF08080L,
        warningArgb = 0xFFEDC267L,
        userBubbleArgb = 0xFF172B30L,
        replyBubbleArgb = 0xFF131E21L,
        errorBubbleArgb = 0xFF2C191CL
    )

    val highContrastBw = BaiPaletteSpec(
        bgArgb = 0xFF000000L,
        surfaceArgb = 0xFF080808L,
        surfaceElevatedArgb = 0xFF121212L,
        surfaceSubtleArgb = 0xFF040404L,
        codeBgArgb = 0xFF0A0A0AL,
        borderArgb = 0xFF5A5A5AL,
        textPrimaryArgb = 0xFFFFFFFFL,
        textSecondaryArgb = 0xFFE5E5E5L,
        textMutedArgb = 0xFFB8B8B8L,
        accentPrimaryArgb = 0xFFFFFFFFL,
        accentSecondaryArgb = 0xFFD4D4D4L,
        successArgb = 0xFFE5E5E5L,
        dangerArgb = 0xFFFFFFFFL,
        warningArgb = 0xFFD4D4D4L,
        userBubbleArgb = 0xFF1A1A1AL,
        replyBubbleArgb = 0xFF0D0D0DL,
        errorBubbleArgb = 0xFF242424L
    )

    val lowContrastBw = BaiPaletteSpec(
        bgArgb = 0xFF1C1C1CL,
        surfaceArgb = 0xFF222222L,
        surfaceElevatedArgb = 0xFF292929L,
        surfaceSubtleArgb = 0xFF1E1E1EL,
        codeBgArgb = 0xFF202020L,
        borderArgb = 0xFF363636L,
        textPrimaryArgb = 0xFFA8A8A8L,
        textSecondaryArgb = 0xFF8E8E8EL,
        textMutedArgb = 0xFF737373L,
        accentPrimaryArgb = 0xFF9E9E9EL,
        accentSecondaryArgb = 0xFF8A8A8AL,
        successArgb = 0xFF8E8E8EL,
        dangerArgb = 0xFF9E9E9EL,
        warningArgb = 0xFF949494L,
        userBubbleArgb = 0xFF2B2B2BL,
        replyBubbleArgb = 0xFF232323L,
        errorBubbleArgb = 0xFF2D2D2DL
    )

    val daylightSlate = BaiPaletteSpec(
        bgArgb = 0xFFF3F6FAL,
        surfaceArgb = 0xFFFFFFFFL,
        surfaceElevatedArgb = 0xFFE9EFF7L,
        surfaceSubtleArgb = 0xFFE2E8F0L,
        codeBgArgb = 0xFFEFF4FBL,
        borderArgb = 0xFFCBD5E1L,
        textPrimaryArgb = 0xFF0F172AL,
        textSecondaryArgb = 0xFF334155L,
        textMutedArgb = 0xFF64748BL,
        accentPrimaryArgb = 0xFF0284C7L,
        accentSecondaryArgb = 0xFF4F46E5L,
        successArgb = 0xFF059669L,
        dangerArgb = 0xFFDC2626L,
        warningArgb = 0xFFD97706L,
        userBubbleArgb = 0xFFE0F2FEL,
        replyBubbleArgb = 0xFFF8FAFC,
        errorBubbleArgb = 0xFFFEE2E2L
    )

    fun specFor(preset: BaiThemePreset): BaiPaletteSpec = when (preset) {
        BaiThemePreset.EXECUTIVE_OBSIDIAN -> executiveObsidian
        BaiThemePreset.MIDNIGHT_SLATE -> midnightSlate
        BaiThemePreset.WARM_OBSIDIAN -> warmObsidian
        BaiThemePreset.SOFT_FOREST -> softForest
        BaiThemePreset.HIGH_CONTRAST_BW -> highContrastBw
        BaiThemePreset.LOW_CONTRAST_BW -> lowContrastBw
        BaiThemePreset.DAYLIGHT_SLATE -> daylightSlate
    }
}

@Immutable
data class BaiComfortColors(
    val bg: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceSubtle: Color,
    val codeBg: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accentPrimary: Color,
    val accentSecondary: Color,
    val success: Color,
    val danger: Color,
    val warning: Color,
    val userBubble: Color,
    val replyBubble: Color,
    val errorBubble: Color,
    val isLight: Boolean = false
) {
    val glassSpecular: Color
        get() = if (isLight) border.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.14f)

    fun toMaterialColorScheme(isLight: Boolean = this.isLight): ColorScheme = if (isLight) {
        lightColorScheme(
            primary = accentPrimary,
            onPrimary = Color.White,
            primaryContainer = userBubble,
            onPrimaryContainer = textPrimary,
            secondary = accentSecondary,
            onSecondary = Color.White,
            secondaryContainer = surfaceElevated,
            onSecondaryContainer = textPrimary,
            background = bg,
            onBackground = textPrimary,
            surface = surface,
            onSurface = textPrimary,
            surfaceVariant = surfaceElevated,
            onSurfaceVariant = textSecondary,
            surfaceContainer = surface,
            surfaceContainerLow = surfaceSubtle,
            surfaceContainerHigh = surfaceElevated,
            surfaceContainerHighest = surfaceElevated,
            outline = border,
            outlineVariant = border,
            error = danger,
            onError = Color.White
        )
    } else {
        darkColorScheme(
            primary = accentPrimary,
            onPrimary = Color(0xFF071622),
            primaryContainer = userBubble,
            onPrimaryContainer = textPrimary,
            secondary = accentSecondary,
            onSecondary = Color(0xFF1E1404),
            secondaryContainer = surfaceElevated,
            onSecondaryContainer = textPrimary,
            background = bg,
            onBackground = textPrimary,
            surface = surface,
            onSurface = textPrimary,
            surfaceVariant = surfaceElevated,
            onSurfaceVariant = textSecondary,
            surfaceContainer = surface,
            surfaceContainerLow = surfaceSubtle,
            surfaceContainerHigh = surfaceElevated,
            surfaceContainerHighest = surfaceElevated,
            outline = border,
            outlineVariant = border,
            error = danger,
            onError = Color(0xFF1E0909)
        )
    }

    companion object {
        fun fromSpec(spec: BaiPaletteSpec, isLight: Boolean = false): BaiComfortColors = BaiComfortColors(
            bg = Color(spec.bgArgb),
            surface = Color(spec.surfaceArgb),
            surfaceElevated = Color(spec.surfaceElevatedArgb),
            surfaceSubtle = Color(spec.surfaceSubtleArgb),
            codeBg = Color(spec.codeBgArgb),
            border = Color(spec.borderArgb),
            textPrimary = Color(spec.textPrimaryArgb),
            textSecondary = Color(spec.textSecondaryArgb),
            textMuted = Color(spec.textMutedArgb),
            accentPrimary = Color(spec.accentPrimaryArgb),
            accentSecondary = Color(spec.accentSecondaryArgb),
            success = Color(spec.successArgb),
            danger = Color(spec.dangerArgb),
            warning = Color(spec.warningArgb),
            userBubble = Color(spec.userBubbleArgb),
            replyBubble = Color(spec.replyBubbleArgb),
            errorBubble = Color(spec.errorBubbleArgb),
            isLight = isLight
        )
    }
}

@Immutable
data class BaiTextSizes(
    val microSp: Float,
    val captionSp: Float,
    val bodySp: Float,
    val titleSp: Float,
    val codeSp: Float,
    val lineHeightSp: Float
) {
    companion object {
        fun fromScale(scale: BaiReadingScale): BaiTextSizes = when (scale) {
            BaiReadingScale.COMPACT -> BaiTextSizes(9.5f, 11f, 13f, 15.5f, 12f, 19f)
            BaiReadingScale.COMFORTABLE -> BaiTextSizes(10.5f, 12f, 14.5f, 17f, 13f, 22f)
            BaiReadingScale.LARGE -> BaiTextSizes(12f, 13.5f, 16f, 19f, 14.5f, 25f)
        }
    }
}

val LocalBaiColors = staticCompositionLocalOf {
    BaiComfortColors.fromSpec(BaiPalettes.executiveObsidian)
}

val LocalBaiReadingScale = staticCompositionLocalOf {
    BaiReadingScale.COMFORTABLE
}

val LocalBaiTextSizes = staticCompositionLocalOf {
    BaiTextSizes.fromScale(BaiReadingScale.COMFORTABLE)
}

// Backward-compatible color aliases
val BaiPrimary = Color(0xFF38BDF8)
val BaiPrimaryLight = Color(0xFF67C3F8)
val BaiPrimaryDark = Color(0xFF0284C7)
val BaiSecondary = Color(0xFF0B111D)
val BaiGunmetal = Color(0xFF111A2C)
val BaiAccent = Color(0xFF818CF8)
val BaiGold = Color(0xFF38BDF8)
val BaiGoldMuted = Color(0xFF64748B)
val BaiBackground = Color(0xFF06090F)
val BaiBackgroundDeep = Color(0xFF04070C)
val BaiBackgroundGlow = Color(0xFF0B111D)
val BaiSurface = Color(0xFF0B111D)
val BaiSurfaceVariant = Color(0xFF111A2C)

val BaiBackdropBrush = Brush.verticalGradient(
    colors = listOf(
        BaiBackground,
        Color(0xFF080E1A),
        BaiBackgroundGlow,
        BaiBackground
    )
)

val RiskLow = Color(0xFF34D399)
val RiskMedium = Color(0xFFFBBF24)
val RiskHigh = Color(0xFFF87171)
val RiskBlocked = Color(0xFF64748B)

val DiffAdded = Color(0xFF34D399)
val DiffRemoved = Color(0xFFF87171)
val DiffChanged = Color(0xFF38BDF8)
val DiffAddedBackground = Color(0x2634D399)
val DiffRemovedBackground = Color(0x26F87171)

val ChatAssistant = Color(0xFF0F172A)
val ChatUser = Color(0xFF102A43)
val ChatTool = Color(0xFF0B111D)
val ChatToolAccent = Color(0xFF38BDF8)

private val BaiShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

private val BaseTypography = Typography()

val BaiTypography = BaseTypography.copy(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 44.sp, lineHeight = 52.sp, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 36.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp, letterSpacing = 0.15.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.8.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.5.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.5.sp)
)

@Composable
fun BaiStudioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    preset: BaiThemePreset? = null,
    readingScale: BaiReadingScale = BaiReadingScale.COMFORTABLE,
    content: @Composable () -> Unit
) {
    val activePreset = preset ?: if (darkTheme) BaiThemePreset.EXECUTIVE_OBSIDIAN else BaiThemePreset.DAYLIGHT_SLATE
    val comfortColors = BaiComfortColors.fromSpec(
        BaiPalettes.specFor(activePreset),
        isLight = activePreset.isLight
    )
    val textSizes = BaiTextSizes.fromScale(readingScale)
    val scaledTypography = BaiTypography.copy(
        headlineMedium = BaiTypography.headlineMedium.merge(
            TextStyle(fontSize = (textSizes.titleSp + 6f).sp, lineHeight = (textSizes.titleSp + 12f).sp)
        ),
        headlineSmall = BaiTypography.headlineSmall.merge(
            TextStyle(fontSize = (textSizes.titleSp + 3f).sp, lineHeight = (textSizes.titleSp + 9f).sp)
        ),
        titleLarge = BaiTypography.titleLarge.merge(
            TextStyle(fontSize = (textSizes.titleSp + 2f).sp, lineHeight = (textSizes.titleSp + 7f).sp)
        ),
        titleMedium = BaiTypography.titleMedium.merge(
            TextStyle(fontSize = textSizes.titleSp.sp, lineHeight = (textSizes.titleSp + 5f).sp)
        ),
        titleSmall = BaiTypography.titleSmall.merge(
            TextStyle(fontSize = (textSizes.bodySp + 0.5f).sp, lineHeight = (textSizes.bodySp + 5f).sp)
        ),
        bodyLarge = BaiTypography.bodyLarge.merge(
            TextStyle(fontSize = (readingScale.bodySp + 1f).sp, lineHeight = (readingScale.lineHeightSp + 2f).sp)
        ),
        bodyMedium = BaiTypography.bodyMedium.merge(
            TextStyle(fontSize = readingScale.bodySp.sp, lineHeight = readingScale.lineHeightSp.sp)
        ),
        bodySmall = BaiTypography.bodySmall.merge(
            TextStyle(fontSize = (readingScale.bodySp - 1.5f).coerceAtLeast(11.5f).sp, lineHeight = (readingScale.lineHeightSp - 3f).coerceAtLeast(16.5f).sp)
        ),
        labelLarge = BaiTypography.labelLarge.merge(TextStyle(fontSize = textSizes.captionSp.sp, fontFeatureSettings = "tnum")),
        labelMedium = BaiTypography.labelMedium.merge(TextStyle(fontSize = textSizes.microSp.sp, fontFeatureSettings = "tnum")),
        labelSmall = BaiTypography.labelSmall.merge(TextStyle(fontSize = textSizes.microSp.sp, fontFeatureSettings = "tnum"))
    )

    MaterialTheme(
        colorScheme = comfortColors.toMaterialColorScheme(isLight = activePreset.isLight),
        typography = scaledTypography,
        shapes = BaiShapes
    ) {
        CompositionLocalProvider(
            LocalBaiColors provides comfortColors,
            LocalBaiReadingScale provides readingScale,
            LocalBaiTextSizes provides textSizes,
            LocalContentColor provides comfortColors.textPrimary
        ) {
            content()
        }
    }
}
