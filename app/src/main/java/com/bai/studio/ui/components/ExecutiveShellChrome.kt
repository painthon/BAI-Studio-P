package com.bai.studio.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.bai.studio.ui.designsystem.BaiStatusPill
import com.bai.studio.ui.designsystem.BaiTokens
import com.bai.studio.ui.theme.BaiThemePreset
import com.bai.studio.ui.theme.LocalBaiColors

data class BaiNavItem(
    val route: String,
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val subtitle: String = ""
)

@Composable
fun BaiAmbientBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = LocalBaiColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg)
            .drawBehind {
                if (!colors.isLight) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                colors.accentPrimary.copy(alpha = 0.08f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.88f, size.height * 0.08f),
                            radius = size.width * 0.72f
                        ),
                        center = Offset(size.width * 0.88f, size.height * 0.08f),
                        radius = size.width * 0.72f
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                colors.accentSecondary.copy(alpha = 0.06f),
                                Color.Transparent
                            ),
                            center = Offset(size.width * 0.12f, size.height * 0.88f),
                            radius = size.width * 0.65f
                        ),
                        center = Offset(size.width * 0.12f, size.height * 0.88f),
                        radius = size.width * 0.65f
                    )
                }
            },
        content = content
    )
}

@Composable
fun BaiExecutiveTopBar(
    appTitle: String,
    activeRouteTitle: String,
    preset: BaiThemePreset,
    activeRoute: String? = null,
    onOpenCoach: () -> Unit = {},
    onOpenDocs: () -> Unit = {},
    onOpenDojo: () -> Unit = {},
    onOpenMindMap: () -> Unit = {},
    onOpenCommandPalette: () -> Unit,
    onCycleTheme: () -> Unit
) {
    val colors = LocalBaiColors.current
    val haptics = LocalHapticFeedback.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(BaiTokens.RadiusMd),
        color = colors.surface.copy(alpha = 0.88f),
        border = BorderStroke(
            BaiTokens.BorderHairline,
            Brush.linearGradient(
                listOf(
                    colors.accentPrimary.copy(alpha = 0.30f),
                    colors.border.copy(alpha = 0.60f)
                )
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.accentPrimary)
                    )
                    Text(
                        text = appTitle,
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "/ $activeRouteTitle",
                        color = colors.accentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TopBarQuickPill(
                        label = "Menu",
                        icon = Icons.Default.Menu,
                        color = colors.textPrimary,
                        selected = false,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenCommandPalette()
                        }
                    )
                    TopBarQuickPill(
                        label = "Cycle Theme",
                        icon = Icons.Default.Palette,
                        color = colors.accentSecondary,
                        selected = false,
                        showLabel = false,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCycleTheme()
                        }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TopBarQuickPill(
                    label = "Docs",
                    icon = Icons.AutoMirrored.Filled.MenuBook,
                    color = colors.accentSecondary,
                    selected = activeRoute == "bruce_docs",
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenDocs()
                    }
                )
                TopBarQuickPill(
                    label = "Dojo",
                    icon = Icons.Default.FitnessCenter,
                    color = colors.accentPrimary,
                    selected = activeRoute == "bruce_dojo",
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenDojo()
                    }
                )
                TopBarQuickPill(
                    label = "Coach",
                    icon = Icons.Default.School,
                    color = colors.accentPrimary,
                    selected = false,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenCoach()
                    }
                )
                TopBarQuickPill(
                    label = "Map",
                    icon = Icons.Default.AccountTree,
                    color = colors.accentSecondary,
                    selected = false,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenMindMap()
                    }
                )
            }
        }
    }
}

@Composable
private fun TopBarQuickPill(
    label: String,
    icon: ImageVector,
    color: Color,
    selected: Boolean,
    showLabel: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(BaiTokens.RadiusPill),
        color = color.copy(alpha = if (selected) 0.28f else 0.12f),
        border = BorderStroke(
            BaiTokens.BorderHairline,
            color.copy(alpha = if (selected) 0.85f else 0.42f)
        ),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (showLabel) 9.dp else 7.dp,
                vertical = 4.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = color,
                modifier = Modifier.size(if (showLabel) 13.dp else 15.dp)
            )
            if (showLabel) {
                Text(
                    text = label,
                    color = color,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun BaiExecutiveFloatingDock(
    items: List<BaiNavItem>,
    effectiveRoute: String?,
    onSelect: (BaiNavItem) -> Unit
) {
    val colors = LocalBaiColors.current
    val haptics = LocalHapticFeedback.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(BaiTokens.RadiusLg),
            color = colors.surface.copy(alpha = 0.94f),
            border = BorderStroke(
                BaiTokens.BorderHairline,
                Brush.linearGradient(
                    listOf(
                        colors.accentPrimary.copy(alpha = 0.34f),
                        colors.border.copy(alpha = 0.65f),
                        colors.accentSecondary.copy(alpha = 0.25f)
                    )
                )
            ),
            shadowElevation = 8.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEach { item ->
                    val selected = item.route == effectiveRoute
                    val fg = if (selected) colors.accentPrimary else colors.textMuted
                    val bg = if (selected) colors.accentPrimary.copy(alpha = 0.16f) else Color.Transparent

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(BaiTokens.RadiusMd))
                            .background(bg)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(item)
                            }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = item.title,
                            tint = fg,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = item.title,
                            color = fg,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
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
fun BaiCommandPaletteDialog(
    items: List<BaiNavItem>,
    onNavigate: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalBaiColors.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, items) {
        if (query.isBlank()) items
        else items.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.subtitle.contains(query, ignoreCase = true) ||
                it.route.contains(query, ignoreCase = true)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(BaiTokens.RadiusLg),
            color = colors.surfaceElevated,
            border = BorderStroke(BaiTokens.BorderHairline, colors.accentPrimary.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Command Palette",
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = colors.textMuted)
                    }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Jump to workspace or tool...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(BaiTokens.RadiusMd)
                )

                LazyColumn(
                    modifier = Modifier.height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it.route }) { item ->
                        Surface(
                            shape = RoundedCornerShape(BaiTokens.RadiusSm),
                            color = colors.surfaceSubtle,
                            border = BorderStroke(BaiTokens.BorderHairline, colors.border.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(BaiTokens.RadiusSm))
                                .clickable {
                                    onNavigate(item.route)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = item.selectedIcon,
                                    contentDescription = item.title,
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        color = colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (item.subtitle.isNotBlank()) {
                                        Text(
                                            text = item.subtitle,
                                            color = colors.textMuted,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
