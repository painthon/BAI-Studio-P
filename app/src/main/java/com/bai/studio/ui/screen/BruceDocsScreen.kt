package com.bai.studio.ui.screen

import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.data.BruceDocsSyncStatus
import com.bai.studio.data.TacticalTopic
import com.bai.studio.ui.designsystem.BaiCardVariant
import com.bai.studio.ui.designsystem.BaiStatusPill
import com.bai.studio.ui.designsystem.BaiSurfaceCard
import com.bai.studio.ui.designsystem.BaiTokens
import com.bai.studio.ui.theme.LocalBaiColors
import com.bai.studio.ui.viewmodel.BruceDocsViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BruceDocsScreen(
    initialTopic: TacticalTopic? = null,
    onAskCoach: (TacticalTopic, String) -> Unit = { _, _ -> },
    onOpenDojo: (TacticalTopic) -> Unit = {},
    onOpenTool: (TacticalTopic) -> Unit = {},
    viewModel: BruceDocsViewModel = hiltViewModel()
) {
    val colors = LocalBaiColors.current
    val selectedDoc by viewModel.selectedDoc.collectAsState()
    val docContent by viewModel.docContent.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val searchHits by viewModel.searchHits.collectAsState()
    val syncMeta by viewModel.syncMeta.collectAsState()
    val syncStatus by viewModel.syncStatus.collectAsState()
    val isSpeaking by viewModel.isSpeaking.collectAsState()

    var showCatalog by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("All") }

    LaunchedEffect(initialTopic) {
        if (initialTopic != null) {
            viewModel.openByTopic(initialTopic)
            showCatalog = false
        }
    }

    val categories = remember { listOf("All") + viewModel.docs.map { it.category }.distinct() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header & Sync Bar
        BaiSurfaceCard(variant = BaiCardVariant.TACTICAL) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bruce Firmware Docs (Offline)",
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val statusText = when (val s = syncStatus) {
                        BruceDocsSyncStatus.Idle -> if (syncMeta.lastSyncedMs > 0L) {
                            val fmt = SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(syncMeta.lastSyncedMs))
                            "Synced $fmt (${syncMeta.syncedFiles} docs)"
                        } else {
                            "Bundled offline (${viewModel.docs.size} docs)"
                        }
                        is BruceDocsSyncStatus.Syncing -> "Syncing ${s.completed}/${s.total}: ${s.currentFile}"
                        is BruceDocsSyncStatus.Synced -> "Synced (${s.updatedCount} updated)"
                        is BruceDocsSyncStatus.Failed -> "Sync error: ${s.message}"
                    }
                    Text(text = statusText, color = colors.textMuted, fontSize = 11.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.toggleSpeakCurrentDoc() }) {
                        Icon(
                            imageVector = if (isSpeaking) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                            contentDescription = "Read Aloud",
                            tint = if (isSpeaking) colors.danger else colors.accentSecondary
                        )
                    }
                    IconButton(
                        onClick = { viewModel.syncNow() },
                        enabled = syncStatus !is BruceDocsSyncStatus.Syncing
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = "Sync Bruce Docs", tint = colors.accentPrimary)
                    }
                    OutlinedButton(onClick = { showCatalog = !showCatalog }) {
                        Icon(Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(if (showCatalog) "Reader" else "Index (${viewModel.docs.size})", fontSize = 11.sp)
                    }
                }
            }
        }

        // Cross-Awareness Action Bar for Active Doc
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val topic = selectedDoc.topic
            Surface(
                shape = RoundedCornerShape(BaiTokens.RadiusPill),
                color = colors.accentPrimary.copy(alpha = 0.14f),
                border = BorderStroke(BaiTokens.BorderHairline, colors.accentPrimary.copy(alpha = 0.45f)),
                modifier = Modifier.clickable { onAskCoach(topic, selectedDoc.title) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.School, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(14.dp))
                    Text("Ask Coach (${topic.shortLabel})", color = colors.accentPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Surface(
                shape = RoundedCornerShape(BaiTokens.RadiusPill),
                color = colors.accentSecondary.copy(alpha = 0.14f),
                border = BorderStroke(BaiTokens.BorderHairline, colors.accentSecondary.copy(alpha = 0.45f)),
                modifier = Modifier.clickable { onOpenDojo(topic) }
            ) {
                Text(
                    "Dojo (${topic.shortLabel})",
                    color = colors.accentSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
            Surface(
                shape = RoundedCornerShape(BaiTokens.RadiusPill),
                color = colors.surfaceElevated,
                border = BorderStroke(BaiTokens.BorderHairline, colors.border),
                modifier = Modifier.clickable { onOpenTool(topic) }
            ) {
                Text(
                    "Open ${topic.shortLabel} Tool",
                    color = colors.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        // Search Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { viewModel.updateSearch(it) },
            placeholder = { Text("Search all Bruce docs (e.g., CC1101, deauth, BadUSB)…", fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { viewModel.updateSearch("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (searchQuery.isNotBlank()) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 84.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(searchHits, key = { it.doc.fileName }) { hit ->
                    BaiSurfaceCard(
                        modifier = Modifier.clickable {
                            viewModel.selectDoc(hit.doc)
                            viewModel.updateSearch("")
                            showCatalog = false
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(hit.doc.title, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            BaiStatusPill(label = hit.doc.topic.shortLabel, color = colors.accentPrimary)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(hit.snippet, color = colors.textSecondary, fontSize = 11.sp)
                    }
                }
            }
        } else if (showCatalog) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat, fontSize = 11.sp) }
                    )
                }
            }
            val filtered = viewModel.docs.filter { selectedCategory == "All" || it.category == selectedCategory }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 84.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.fileName }) { doc ->
                    BaiSurfaceCard(
                        variant = if (doc.fileName == selectedDoc.fileName) BaiCardVariant.TACTICAL else BaiCardVariant.GLASS,
                        modifier = Modifier.clickable {
                            viewModel.selectDoc(doc)
                            showCatalog = false
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(doc.title, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text("${doc.category} · ${doc.fileName}", color = colors.textMuted, fontSize = 11.sp)
                            }
                            BaiStatusPill(label = doc.topic.shortLabel, color = colors.accentSecondary)
                        }
                    }
                }
            }
        } else {
            // Markdown Reader Pane
            BaiSurfaceCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = selectedDoc.title,
                        color = colors.accentPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    BaiStatusPill(label = selectedDoc.fileName, color = colors.textMuted)
                }
                Spacer(Modifier.height(8.dp))
                val context = LocalContext.current
                val linkifiedDoc = remember(docContent, colors.accentPrimary) {
                    buildLinkifiedDocText(docContent, colors.accentPrimary)
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 64.dp)
                ) {
                    @Suppress("DEPRECATION")
                    ClickableText(
                        text = linkifiedDoc,
                        style = TextStyle(
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp
                        ),
                        onClick = { offset ->
                            linkifiedDoc.getStringAnnotations(tag = "URL", start = offset, end = offset)
                                .firstOrNull()?.let { annotation ->
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(annotation.item)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(intent)
                                    }.onFailure {
                                        Toast.makeText(context, "Unable to open link", Toast.LENGTH_SHORT).show()
                                    }
                                }
                        }
                    )
                }
            }
        }
    }
}

private val DOC_LINK_REGEX = Regex("""\[([^\]]+)\]\((https?://[^\s)]+)\)|(https?://[^\s\)\]>,"']+)""")

private fun buildLinkifiedDocText(content: String, linkColor: Color): AnnotatedString {
    return buildAnnotatedString {
        var lastIndex = 0
        for (match in DOC_LINK_REGEX.findAll(content)) {
            if (match.range.first > lastIndex) {
                append(content.substring(lastIndex, match.range.first))
            }
            val mdLabel = match.groups[1]?.value
            val mdUrl = match.groups[2]?.value
            val bareUrl = match.groups[3]?.value
            val display = mdLabel ?: bareUrl ?: match.value
            val url = mdUrl ?: bareUrl ?: match.value

            pushStringAnnotation(tag = "URL", annotation = url)
            pushStyle(
                SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                    fontWeight = FontWeight.SemiBold
                )
            )
            append(display)
            pop()
            pop()
            lastIndex = match.range.last + 1
        }
        if (lastIndex < content.length) {
            append(content.substring(lastIndex))
        }
    }
}
