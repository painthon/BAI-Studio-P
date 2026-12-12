package com.bai.studio.ui.components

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bai.studio.data.MindMapDocument
import com.bai.studio.data.MindMapManagerStore
import com.bai.studio.data.MindMapNode
import com.bai.studio.data.MindMapOutlineCodec
import com.bai.studio.data.TacticalTopic
import com.bai.studio.ui.designsystem.BaiCardVariant
import com.bai.studio.ui.designsystem.BaiSegmentedItem
import com.bai.studio.ui.designsystem.BaiSegmentedTabBar
import com.bai.studio.ui.designsystem.BaiStatusPill
import com.bai.studio.ui.designsystem.BaiSurfaceCard
import com.bai.studio.ui.designsystem.BaiTokens
import com.bai.studio.ui.theme.LocalBaiColors

private enum class MindMapTab(val label: String) {
    MAP("MindMap"),
    OUTLINER("Outliner"),
    MANAGER("Manager")
}

@Composable
fun MindMapStudioDialog(
    store: MindMapManagerStore,
    onAskCoach: (TacticalTopic, String) -> Unit,
    onOpenDoc: (TacticalTopic) -> Unit,
    onOpenDojo: (TacticalTopic) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalBaiColors.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    val docs by store.documents.collectAsState()
    var activeDocId by remember(docs) { mutableStateOf(docs.firstOrNull()?.id ?: "") }
    val activeDoc: MindMapDocument = docs.firstOrNull { it.id == activeDocId } ?: docs.first()

    var activeTab by remember { mutableStateOf(MindMapTab.MAP) }
    var outlineDraft by remember(activeDoc.id, activeDoc.updatedAtMs) {
        mutableStateOf(MindMapOutlineCodec.toMarkdownOutline(activeDoc.root))
    }
    var newChildLabel by remember { mutableStateOf("") }
    var selectedNodeId by remember(activeDoc.id) { mutableStateOf(activeDoc.root.id) }
    var newMapTitle by remember { mutableStateOf("") }
    var newMapTopic by remember { mutableStateOf(activeDoc.topic) }
    var undoStack by remember(activeDoc.id) { mutableStateOf<List<MindMapNode>>(emptyList()) }
    var redoStack by remember(activeDoc.id) { mutableStateOf<List<MindMapNode>>(emptyList()) }

    fun findNode(root: MindMapNode, id: String): MindMapNode? {
        if (root.id == id) return root
        for (c in root.children) {
            findNode(c, id)?.let { return it }
        }
        return null
    }

    fun updateActiveRoot(newRoot: MindMapNode) {
        undoStack = (undoStack + activeDoc.root).takeLast(50)
        redoStack = emptyList()
        store.upsertDocument(activeDoc.copy(root = newRoot))
    }

    fun undoRoot() {
        val prev = undoStack.lastOrNull() ?: return
        undoStack = undoStack.dropLast(1)
        redoStack = (redoStack + activeDoc.root).takeLast(50)
        store.upsertDocument(activeDoc.copy(root = prev))
        if (findNode(prev, selectedNodeId) == null) selectedNodeId = prev.id
    }

    fun redoRoot() {
        val next = redoStack.lastOrNull() ?: return
        redoStack = redoStack.dropLast(1)
        undoStack = (undoStack + activeDoc.root).takeLast(50)
        store.upsertDocument(activeDoc.copy(root = next))
        if (findNode(next, selectedNodeId) == null) selectedNodeId = next.id
    }

    fun addChildToNode(root: MindMapNode, targetId: String, childLabel: String): MindMapNode {
        if (root.id == targetId) {
            return root.copy(children = root.children + MindMapNode(label = childLabel))
        }
        return root.copy(children = root.children.map { addChildToNode(it, targetId, childLabel) })
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        color = colors.bg
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeDoc.title,
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Topic: ${activeDoc.topic.title}",
                        color = colors.textMuted,
                        fontSize = 11.sp
                    )
                }
                IconButton(onClick = { undoRoot() }, enabled = undoStack.isNotEmpty()) {
                    Icon(
                        Icons.AutoMirrored.Filled.Undo,
                        contentDescription = "Undo",
                        tint = if (undoStack.isNotEmpty()) colors.textPrimary else colors.textMuted.copy(alpha = 0.35f)
                    )
                }
                IconButton(onClick = { redoRoot() }, enabled = redoStack.isNotEmpty()) {
                    Icon(
                        Icons.AutoMirrored.Filled.Redo,
                        contentDescription = "Redo",
                        tint = if (redoStack.isNotEmpty()) colors.textPrimary else colors.textMuted.copy(alpha = 0.35f)
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close MindMap", tint = colors.textSecondary)
                }
            }

            // Cross-Awareness Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(BaiTokens.RadiusPill),
                    color = colors.accentPrimary.copy(alpha = 0.14f),
                    border = BorderStroke(BaiTokens.BorderHairline, colors.accentPrimary.copy(alpha = 0.45f)),
                    modifier = Modifier.clickable {
                        val outline = MindMapOutlineCodec.toMarkdownOutline(activeDoc.root)
                        onAskCoach(activeDoc.topic, "Review and expand my ${activeDoc.title} outline:\n$outline")
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.School, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(14.dp))
                        Text("Send to Coach", color = colors.accentPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(BaiTokens.RadiusPill),
                    color = colors.accentSecondary.copy(alpha = 0.14f),
                    border = BorderStroke(BaiTokens.BorderHairline, colors.accentSecondary.copy(alpha = 0.45f)),
                    modifier = Modifier.clickable { onOpenDoc(activeDoc.topic) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.MenuBook, contentDescription = null, tint = colors.accentSecondary, modifier = Modifier.size(14.dp))
                        Text("${activeDoc.topic.shortLabel} Doc", color = colors.accentSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(BaiTokens.RadiusPill),
                    color = colors.surfaceElevated,
                    border = BorderStroke(BaiTokens.BorderHairline, colors.border),
                    modifier = Modifier.clickable { onOpenDojo(activeDoc.topic) }
                ) {
                    Text(
                        "${activeDoc.topic.shortLabel} Dojo",
                        color = colors.textPrimary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            BaiSegmentedTabBar(
                items = MindMapTab.entries.map { BaiSegmentedItem(it, it.label) },
                selected = activeTab,
                onSelect = { activeTab = it },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )

            when (activeTab) {
                MindMapTab.MAP -> {
                    val flatNodes = remember(activeDoc.root) {
                        val list = mutableListOf<Pair<Int, MindMapNode>>()
                        fun walk(n: MindMapNode, depth: Int) {
                            list += depth to n
                            n.children.forEach { walk(it, depth + 1) }
                        }
                        walk(activeDoc.root, 0)
                        list
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(flatNodes, key = { it.second.id }) { (depth, node) ->
                            val isSelected = node.id == selectedNodeId
                            BaiSurfaceCard(
                                variant = if (isSelected) BaiCardVariant.TACTICAL else BaiCardVariant.SUBTLE,
                                modifier = Modifier
                                    .padding(start = (depth * 14).dp)
                                    .clickable { selectedNodeId = node.id }
                            ) {
                                Text(
                                    text = node.label,
                                    color = if (depth == 0) colors.accentPrimary else colors.textPrimary,
                                    fontSize = if (depth == 0) 14.sp else 12.sp,
                                    fontWeight = if (depth <= 1) FontWeight.Bold else FontWeight.Medium
                                )
                                if (node.note.isNotBlank()) {
                                    Text(node.note, color = colors.textMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    val selectedNode = findNode(activeDoc.root, selectedNodeId) ?: activeDoc.root
                    Surface(
                        color = colors.surfaceElevated,
                        border = BorderStroke(BaiTokens.BorderHairline, colors.accentPrimary.copy(alpha = 0.30f)),
                        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 200.dp)
                                    .verticalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = selectedNode.label,
                                        color = colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (selectedNode.note.isNotBlank()) {
                                        Text(
                                            text = selectedNode.note,
                                            color = colors.accentPrimary,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                Text(
                                    text = "${flatNodes.size} nodes",
                                    color = colors.textMuted,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = newChildLabel,
                                    onValueChange = { newChildLabel = it },
                                    placeholder = { Text("Add child node to selected…", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        val nextRoot = addChildToNode(activeDoc.root, selectedNodeId, newChildLabel.trim())
                                        updateActiveRoot(nextRoot)
                                        newChildLabel = ""
                                    },
                                    enabled = newChildLabel.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = "Add Node")
                                }
                            }
                        }
                    }
                }

                MindMapTab.OUTLINER -> {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Indented Markdown Outline (2 spaces per level, optional :: note)",
                            color = colors.textMuted,
                            fontSize = 11.sp
                        )
                        OutlinedTextField(
                            value = outlineDraft,
                            onValueChange = { outlineDraft = it },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            textStyle = androidx.compose.ui.text.TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val parsedRoot = MindMapOutlineCodec.fromMarkdownOutline(outlineDraft, activeDoc.title)
                                    updateActiveRoot(parsedRoot)
                                    Toast.makeText(context, "Synced Outline -> MindMap", Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary)
                            ) {
                                Text("Save & Sync Map", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(outlineDraft))
                                    Toast.makeText(context, "Copied Markdown outline", Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text("Copy MD", fontSize = 12.sp)
                            }
                        }
                    }
                }

                MindMapTab.MANAGER -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            BaiSurfaceCard(variant = BaiCardVariant.GLASS) {
                                Text("Create New MindMap / Outline", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = newMapTitle,
                                    onValueChange = { newMapTitle = it },
                                    placeholder = { Text("Map title (e.g., NFC Audit Plan)…", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TacticalTopic.entries.forEach { t ->
                                        FilterChip(
                                            selected = newMapTopic == t,
                                            onClick = { newMapTopic = t },
                                            label = { Text(t.shortLabel, fontSize = 11.sp) }
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        val created = store.createNew(newMapTitle, newMapTopic)
                                        activeDocId = created.id
                                        newMapTitle = ""
                                        activeTab = MindMapTab.MAP
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary)
                                ) {
                                    Text("Create Map", fontSize = 12.sp)
                                }
                            }
                        }
                        items(docs, key = { it.id }) { doc ->
                            BaiSurfaceCard(
                                variant = if (doc.id == activeDoc.id) BaiCardVariant.TACTICAL else BaiCardVariant.SUBTLE,
                                modifier = Modifier.clickable {
                                    activeDocId = doc.id
                                    activeTab = MindMapTab.MAP
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(doc.title, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        BaiStatusPill(label = doc.topic.shortLabel, color = colors.accentSecondary)
                                    }
                                    IconButton(onClick = { store.deleteDocument(doc.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = colors.danger)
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
