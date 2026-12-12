package com.bai.studio.ui.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bai.studio.ui.theme.LocalBaiColors

/**
 * Standardized spatial, radius, and border tokens aligned with A-eye-HQ's Executive Obsidian UI.
 */
object BaiTokens {
    val SpaceXs: Dp = 4.dp
    val SpaceSm: Dp = 8.dp
    val SpaceMd: Dp = 12.dp
    val SpaceLg: Dp = 16.dp
    val SpaceXl: Dp = 20.dp

    val RadiusSm: Dp = 10.dp
    val RadiusMd: Dp = 14.dp
    val RadiusLg: Dp = 18.dp
    val RadiusPill: Dp = 999.dp

    val BorderHairline: Dp = 0.75.dp
    val BorderDefault: Dp = 1.dp
    val BorderFocus: Dp = 1.5.dp

    const val GlassAlpha: Float = 0.90f
    const val SubtleAlpha: Float = 0.88f
    const val DisabledAlpha: Float = 0.38f

    val MinTouchTarget: Dp = 48.dp
}

object BaiMotion {
    val QuickTween = tween<Float>(110)
    val StandardTween = tween<Float>(170)
    val SelectionSpring = spring<Color>(stiffness = Spring.StiffnessMediumLow)
}

enum class BaiCardVariant {
    /** Obsidian glass card with top specular sheen & luminous hairline gradient border. */
    GLASS,
    /** Tactical card with a crisp left severity/domain accent rail. */
    TACTICAL,
    /** Quiet nested card for list rows and sub-panels. */
    SUBTLE
}

fun HapticFeedback.tick() = performHapticFeedback(HapticFeedbackType.TextHandleMove)
fun HapticFeedback.confirm() = performHapticFeedback(HapticFeedbackType.LongPress)

/**
 * Unified obsidian-glass surface primitive shared across BAI-Studio workspaces.
 */
@Composable
fun BaiSurfaceCard(
    modifier: Modifier = Modifier,
    variant: BaiCardVariant = BaiCardVariant.GLASS,
    accentColor: Color = LocalBaiColors.current.accentPrimary,
    borderAlpha: Float = 0.34f,
    contentPadding: PaddingValues = PaddingValues(13.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalBaiColors.current
    val radius = when (variant) {
        BaiCardVariant.GLASS -> BaiTokens.RadiusLg
        BaiCardVariant.TACTICAL -> BaiTokens.RadiusMd
        BaiCardVariant.SUBTLE -> BaiTokens.RadiusSm
    }
    val containerColor = when (variant) {
        BaiCardVariant.GLASS -> colors.surfaceElevated.copy(alpha = BaiTokens.GlassAlpha)
        BaiCardVariant.TACTICAL -> colors.surfaceElevated.copy(alpha = 0.86f)
        BaiCardVariant.SUBTLE -> colors.surfaceSubtle.copy(alpha = BaiTokens.SubtleAlpha)
    }
    val border = when (variant) {
        BaiCardVariant.GLASS -> BorderStroke(
            BaiTokens.BorderHairline,
            Brush.linearGradient(
                listOf(
                    accentColor.copy(alpha = borderAlpha),
                    colors.border.copy(alpha = 0.55f),
                    accentColor.copy(alpha = borderAlpha * 0.45f)
                )
            )
        )
        BaiCardVariant.TACTICAL -> BorderStroke(
            BaiTokens.BorderHairline,
            accentColor.copy(alpha = borderAlpha)
        )
        BaiCardVariant.SUBTLE -> BorderStroke(
            BaiTokens.BorderHairline,
            colors.border.copy(alpha = 0.45f)
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(radius),
        color = containerColor,
        border = border,
        shadowElevation = if (variant == BaiCardVariant.GLASS) 4.dp else 0.dp
    ) {
        Box(
            modifier = Modifier.drawBehind {
                if (variant == BaiCardVariant.GLASS) {
                    drawLine(
                        color = colors.glassSpecular,
                        start = Offset(radius.toPx(), 0.5f),
                        end = Offset(size.width - radius.toPx(), 0.5f),
                        strokeWidth = 1.dp.toPx()
                    )
                } else if (variant == BaiCardVariant.TACTICAL) {
                    val railW = 3.dp.toPx()
                    drawRect(
                        color = accentColor.copy(alpha = 0.9f),
                        topLeft = Offset(0f, 8.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(railW, (size.height - 16.dp.toPx()).coerceAtLeast(8f))
                    )
                }
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                content = content
            )
        }
    }
}

data class BaiSegmentedItem<T>(
    val value: T,
    val label: String,
    val icon: ImageVector? = null
)

@Composable
fun <T> BaiSegmentedTabBar(
    items: List<BaiSegmentedItem<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = LocalBaiColors.current.accentPrimary
) {
    val colors = LocalBaiColors.current
    val haptics = LocalHapticFeedback.current
    val scrollState = rememberScrollState()

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(BaiTokens.RadiusMd),
        color = colors.surface.copy(alpha = 0.85f),
        border = BorderStroke(BaiTokens.BorderHairline, colors.border.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(scrollState)
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val isSelected = item.value == selected
                val bg by animateColorAsState(
                    targetValue = if (isSelected) accentColor.copy(alpha = 0.18f) else Color.Transparent,
                    animationSpec = BaiMotion.SelectionSpring,
                    label = "segBg"
                )
                val borderCol by animateColorAsState(
                    targetValue = if (isSelected) accentColor.copy(alpha = 0.55f) else Color.Transparent,
                    animationSpec = BaiMotion.SelectionSpring,
                    label = "segBorder"
                )
                val fg = if (isSelected) accentColor else colors.textSecondary

                Surface(
                    shape = RoundedCornerShape(BaiTokens.RadiusSm),
                    color = bg,
                    border = if (isSelected) BorderStroke(BaiTokens.BorderHairline, borderCol) else null,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .clip(RoundedCornerShape(BaiTokens.RadiusSm))
                        .clickable {
                            haptics.tick()
                            onSelect(item.value)
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (item.icon != null) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = item.label,
                                tint = fg,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Text(
                            text = item.label,
                            color = fg,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BaiStatusPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    dotColor: Color = color
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(BaiTokens.RadiusPill),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(BaiTokens.BorderHairline, color.copy(alpha = 0.42f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                color = color,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun BaiShimmerLines(
    lineCount: Int = 3,
    modifier: Modifier = Modifier
) {
    val colors = LocalBaiColors.current
    val transition = rememberInfiniteTransition(label = "shimmer")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shimmerAlpha"
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        repeat(lineCount) { idx ->
            val fraction = if (idx == lineCount - 1) 0.65f else 1f
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.border.copy(alpha = alpha))
            )
        }
    }
}
