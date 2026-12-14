package com.bai.studio.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.data.TacticalTopic
import com.bai.studio.ui.components.ResizableTextAnswerBox
import com.bai.studio.ui.components.TextAnswerResizeAndFullscreenIcons
import com.bai.studio.ui.components.rememberResizableTextState
import com.bai.studio.ui.designsystem.BaiCardVariant
import com.bai.studio.ui.designsystem.BaiStatusPill
import com.bai.studio.ui.designsystem.BaiSurfaceCard
import com.bai.studio.ui.designsystem.BaiTokens
import com.bai.studio.ui.theme.LocalBaiColors
import com.bai.studio.ui.viewmodel.DojoViewModel

@Composable
fun DojoScreen(
    initialTopic: TacticalTopic? = null,
    onOpenDoc: (TacticalTopic) -> Unit = {},
    onAskCoach: (TacticalTopic, String) -> Unit = { _, _ -> },
    onOpenTool: (TacticalTopic) -> Unit = {},
    viewModel: DojoViewModel = hiltViewModel()
) {
    val colors = LocalBaiColors.current
    val progress by viewModel.progress.collectAsState()
    val topicFilter by viewModel.topicFilter.collectAsState()
    val selectedTier by viewModel.selectedTier.collectAsState()
    val lastEval by viewModel.lastEval.collectAsState()

    var answerDraft by remember(selectedTier.id) { mutableStateOf("") }
    var showHint by remember(selectedTier.id) { mutableStateOf(false) }

    LaunchedEffect(initialTopic) {
        if (initialTopic != null) {
            viewModel.setTopicFilter(initialTopic)
        }
    }

    val visibleTiers = remember(topicFilter) {
        viewModel.allTiers.filter { topicFilter == null || it.topic == topicFilter }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(lastEval) {
        if (lastEval != null) {
            listState.animateScrollToItem(2)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            BaiSurfaceCard(variant = BaiCardVariant.TACTICAL) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "Bruce Offline Dojo",
                            color = colors.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Mastery: ${progress.completedTierIds.size}/${viewModel.allTiers.size} Tiers · ${progress.xp} XP",
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                    BaiStatusPill(
                        label = "${(progress.completedTierIds.size * 100) / viewModel.allTiers.size}%",
                        color = colors.accentPrimary
                    )
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress.completedTierIds.size.toFloat() / viewModel.allTiers.size.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.accentPrimary,
                    trackColor = colors.surfaceElevated
                )
            }
        }

        // Topic Filter Chips
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = topicFilter == null,
                    onClick = { viewModel.setTopicFilter(null) },
                    label = { Text("All (20)", fontSize = 11.sp) }
                )
                TacticalTopic.entries.forEach { t ->
                    FilterChip(
                        selected = topicFilter == t,
                        onClick = { viewModel.setTopicFilter(t) },
                        label = { Text(t.shortLabel, fontSize = 11.sp) }
                    )
                }
            }
        }

        // Active Mission Card
        item {
            val isCompleted = selectedTier.id in progress.completedTierIds
            BaiSurfaceCard(variant = BaiCardVariant.GLASS) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Tier ${selectedTier.number}: ${selectedTier.title}",
                        color = colors.accentPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BaiStatusPill(label = selectedTier.difficulty, color = colors.accentSecondary)
                        if (isCompleted) {
                            Icon(Icons.Default.CheckCircle, contentDescription = "Mastered", tint = colors.success, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(selectedTier.mission, color = colors.textPrimary, fontSize = 12.sp)

                if (showHint) {
                    Spacer(Modifier.height(6.dp))
                    Text("Hint: ${selectedTier.hint}", color = colors.warning, fontSize = 11.sp)
                }

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = answerDraft,
                    onValueChange = { answerDraft = it },
                    placeholder = { Text("Enter your hypothesis, protocol, or Bruce CLI answer…", fontSize = 12.sp) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.submitAnswer(answerDraft) },
                        enabled = answerDraft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary)
                    ) {
                        Text("Check Answer", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { showHint = !showHint }) {
                        Text(if (showHint) "Hide Hint" else "Hint", fontSize = 12.sp)
                    }
                }

                lastEval?.let { eval ->
                    val evalState = rememberResizableTextState(eval.feedback)
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(BaiTokens.RadiusSm),
                        color = (if (eval.passed) colors.success else colors.warning).copy(alpha = 0.14f),
                        border = BorderStroke(
                            BaiTokens.BorderHairline,
                            (if (eval.passed) colors.success else colors.warning).copy(alpha = 0.45f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (eval.passed) "Evaluation Passed" else "Coach Feedback",
                                    color = if (eval.passed) colors.success else colors.warning,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextAnswerResizeAndFullscreenIcons(
                                        state = evalState,
                                        tint = colors.textSecondary,
                                        iconSize = 14.dp,
                                        buttonSize = 24.dp
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            ResizableTextAnswerBox(
                                text = eval.feedback,
                                title = "Dojo Evaluation",
                                state = evalState,
                                textColor = colors.textPrimary,
                                textStyle = androidx.compose.material3.MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                handleTint = colors.textSecondary.copy(alpha = 0.35f)
                            )
                        }
                    }
                }

                // Cross-Awareness Bar
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(BaiTokens.RadiusPill),
                        color = colors.accentSecondary.copy(alpha = 0.14f),
                        border = BorderStroke(BaiTokens.BorderHairline, colors.accentSecondary.copy(alpha = 0.45f)),
                        modifier = Modifier.clickable { onOpenDoc(selectedTier.topic) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.MenuBook, contentDescription = null, tint = colors.accentSecondary, modifier = Modifier.size(14.dp))
                            Text("Read ${selectedTier.topic.shortLabel} Doc", color = colors.accentSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(BaiTokens.RadiusPill),
                        color = colors.accentPrimary.copy(alpha = 0.14f),
                        border = BorderStroke(BaiTokens.BorderHairline, colors.accentPrimary.copy(alpha = 0.45f)),
                        modifier = Modifier.clickable {
                            onAskCoach(selectedTier.topic, "Help me reason through Dojo Tier ${selectedTier.number}: ${selectedTier.title}")
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.School, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(14.dp))
                            Text("Ask Coach", color = colors.accentPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(BaiTokens.RadiusPill),
                        color = colors.surfaceElevated,
                        border = BorderStroke(BaiTokens.BorderHairline, colors.border),
                        modifier = Modifier.clickable { onOpenTool(selectedTier.topic) }
                    ) {
                        Text(
                            "Open ${selectedTier.topic.shortLabel} Tool",
                            color = colors.textPrimary,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // Tier List
        items(visibleTiers, key = { it.id }) { tier ->
            val done = tier.id in progress.completedTierIds
            BaiSurfaceCard(
                variant = if (tier.id == selectedTier.id) BaiCardVariant.TACTICAL else BaiCardVariant.SUBTLE,
                modifier = Modifier.clickable { viewModel.selectTier(tier) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Tier ${tier.number} · ${tier.title}",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text("${tier.topic.title} · ${tier.difficulty}", color = colors.textMuted, fontSize = 11.sp)
                    }
                    if (done) {
                        BaiStatusPill(label = "PASS", color = colors.success)
                    } else {
                        BaiStatusPill(label = tier.topic.shortLabel, color = colors.accentSecondary)
                    }
                }
            }
        }
    }
}
