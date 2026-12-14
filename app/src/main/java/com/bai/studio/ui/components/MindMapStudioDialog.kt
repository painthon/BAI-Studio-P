package com.bai.studio.ui.components

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class MindMapTab(val label: String) {
    MAP("MindMap"),
    OUTLINER("Outliner"),
    MANAGER("Manager")
}

private enum class MindMapLayoutMode(val label: String) {
    TREE("Tree"),
    RADIAL("Radial"),
    ORG("Org")
}

private data class PositionedNode(
    val node: MindMapNode,
    val parentId: String?,
    val depth: Int,
    val centerX: Float,
    val centerY: Float
)

private const val NODE_WIDTH_PX = 280f
private const val NODE_HEIGHT_PX = 96f

private fun countLeaves(node: MindMapNode): Int {
    if (node.children.isEmpty()) return 1
    return node.children.sumOf { countLeaves(it) }
}

private fun layoutMindMap(
    root: MindMapNode,
    mode: MindMapLayoutMode
): List<PositionedNode> {
    val result = mutableListOf<PositionedNode>()
    when (mode) {
        MindMapLayoutMode.TREE -> {
            val levelSpacingX = 360f
            val leafSpacingY = 148f
            fun place(node: MindMapNode, parentId: String?, depth: Int, startY: Float): Float {
                if (node.children.isEmpty()) {
                    result += PositionedNode(node, parentId, depth, depth * levelSpacingX, startY)
                    return startY + leafSpacingY
                }
                var cursorY = startY
                val childYs = mutableListOf<Float>()
                for (child in node.children) {
                    val before = result.size
                    cursorY = place(child, node.id, depth + 1, cursorY)
                    val placedChild = result.getOrNull(before)
                    if (placedChild != null) childYs += placedChild.centerY
                }
                val centerY = if (childYs.isNotEmpty()) (childYs.first() + childYs.last()) / 2f else startY
                result += PositionedNode(node, parentId, depth, depth * levelSpacingX, centerY)
                return cursorY
            }
            place(root, null, 0, 0f)
        }

        MindMapLayoutMode.ORG -> {
            val leafSpacingX = 330f
            val levelSpacingY = 190f
            fun place(node: MindMapNode, parentId: String?, depth: Int, startX: Float): Float {
                if (node.children.isEmpty()) {
                    result += PositionedNode(node, parentId, depth, startX, depth * levelSpacingY)
                    return startX + leafSpacingX
                }
                var cursorX = startX
                val childXs = mutableListOf<Float>()
                for (child in node.children) {
                    val before = result.size
                    cursorX = place(child, node.id, depth + 1, cursorX)
                    val placedChild = result.getOrNull(before)
                    if (placedChild != null) childXs += placedChild.centerX
                }
                val centerX = if (childXs.isNotEmpty()) (childXs.first() + childXs.last()) / 2f else startX
                result += PositionedNode(node, parentId, depth, centerX, depth * levelSpacingY)
                return cursorX
            }
            place(root, null, 0, 0f)
        }

        MindMapLayoutMode.RADIAL -> {
            result += PositionedNode(root, null, 0, 0f, 0f)
            val totalLeaves = max(1, countLeaves(root))
            val radiusStep = 280f
            fun placeChildren(
                parent: MindMapNode,
                depth: Int,
                angleStart: Double,
                angleSpan: Double
            ) {
                if (parent.children.isEmpty()) return
                val parentLeaves = max(1, countLeaves(parent))
                var currentAngle = angleStart
                for (child in parent.children) {
                    val childLeaves = max(1, countLeaves(child))
                    val childSpan = angleSpan * (childLeaves.toDouble() / parentLeaves.toDouble())
                    val midAngle = currentAngle + childSpan / 2.0
                    val radius = depth * radiusStep
                    val x = (radius * cos(midAngle)).toFloat()
                    val y = (radius * sin(midAngle)).toFloat()
                    result += PositionedNode(child, parent.id, depth, x, y)
                    placeChildren(child, depth + 1, currentAngle, childSpan)
                    currentAngle += childSpan
                }
            }
            placeChildren(root, 1, -PI / 2.0, 2.0 * PI)
            // Keep unused totalLeaves referenced cleanly for readability
            if (totalLeaves < 0) result.clear()
        }
    }
    return result
}

private fun findNodeInTree(root: MindMapNode, id: String): MindMapNode? {
    if (root.id == id) return root
    for (c in root.children) {
        findNodeInTree(c, id)?.let { return it }
    }
    return null
}

private fun addChildToTree(root: MindMapNode, targetId: String, childLabel: String): MindMapNode {
    if (root.id == targetId) {
        return root.copy(children = root.children + MindMapNode(label = childLabel))
    }
    return root.copy(children = root.children.map { addChildToTree(it, targetId, childLabel) })
}

private fun updateNodeInTree(
    root: MindMapNode,
    targetId: String,
    newLabel: String,
    newNote: String
): MindMapNode {
    if (root.id == targetId) {
        return root.copy(label = newLabel, note = newNote)
    }
    return root.copy(children = root.children.map { updateNodeInTree(it, targetId, newLabel, newNote) })
}

private fun deleteNodeFromTree(root: MindMapNode, targetId: String): MindMapNode {
    if (root.id == targetId) return root
    return root.copy(
        children = root.children
            .filterNot { it.id == targetId }
            .map { deleteNodeFromTree(it, targetId) }
    )
}

private fun countNodes(root: MindMapNode): Int = 1 + root.children.sumOf { countNodes(it) }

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
    val density = LocalDensity.current

    val docs by store.documents.collectAsState()
    var activeDocId by rememberSaveable { mutableStateOf(docs.firstOrNull()?.id ?: "") }
    val activeDoc: MindMapDocument = docs.firstOrNull { it.id == activeDocId } ?: docs.first()

    var activeTab by remember { mutableStateOf(MindMapTab.MAP) }
    var layoutMode by remember { mutableStateOf(MindMapLayoutMode.TREE) }
    var outlineDraft by remember(activeDoc.id, activeDoc.updatedAtMs) {
        mutableStateOf(MindMapOutlineCodec.toMarkdownOutline(activeDoc.root))
    }
    var newChildLabel by remember { mutableStateOf("") }
    var selectedNodeId by remember(activeDoc.id) { mutableStateOf(activeDoc.root.id) }
    var newMapTitle by remember { mutableStateOf("") }
    var newMapTopic by remember { mutableStateOf(activeDoc.topic) }
    var undoStack by remember(activeDoc.id) { mutableStateOf<List<MindMapNode>>(emptyList()) }
    var redoStack by remember(activeDoc.id) { mutableStateOf<List<MindMapNode>>(emptyList()) }
    var editingNode by remember { mutableStateOf<MindMapNode?>(null) }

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
        if (findNodeInTree(prev, selectedNodeId) == null) selectedNodeId = prev.id
    }

    fun redoRoot() {
        val next = redoStack.lastOrNull() ?: return
        redoStack = redoStack.dropLast(1)
        undoStack = (undoStack + activeDoc.root).takeLast(50)
        store.upsertDocument(activeDoc.copy(root = next))
        if (findNodeInTree(next, selectedNodeId) == null) selectedNodeId = next.id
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
                    val positioned = remember(activeDoc.root, layoutMode) {
                        layoutMindMap(activeDoc.root, layoutMode)
                    }
                    val nodeLookup = remember(positioned) {
                        positioned.associateBy { it.node.id }
                    }
                    val nodeCount = remember(activeDoc.root) { countNodes(activeDoc.root) }

                    var zoom by remember(activeDoc.id, layoutMode) { mutableFloatStateOf(1f) }
                    var panX by remember(activeDoc.id, layoutMode) { mutableFloatStateOf(0f) }
                    var panY by remember(activeDoc.id, layoutMode) { mutableFloatStateOf(0f) }
                    var viewportWidthPx by remember { mutableFloatStateOf(0f) }
                    var viewportHeightPx by remember { mutableFloatStateOf(0f) }

                    fun fitToViewport() {
                        if (positioned.isEmpty() || viewportWidthPx <= 0f || viewportHeightPx <= 0f) return
                        val minX = positioned.minOf { it.centerX - NODE_WIDTH_PX / 2f } - 48f
                        val maxX = positioned.maxOf { it.centerX + NODE_WIDTH_PX / 2f } + 48f
                        val minY = positioned.minOf { it.centerY - NODE_HEIGHT_PX / 2f } - 48f
                        val maxY = positioned.maxOf { it.centerY + NODE_HEIGHT_PX / 2f } + 48f
                        val contentW = max(1f, maxX - minX)
                        val contentH = max(1f, maxY - minY)
                        val fitZoom = minOf(viewportWidthPx / contentW, viewportHeightPx / contentH).coerceIn(0.45f, 1.35f)
                        zoom = fitZoom
                        panX = (viewportWidthPx - contentW * fitZoom) / 2f - minX * fitZoom
                        panY = (viewportHeightPx - contentH * fitZoom) / 2f - minY * fitZoom
                    }

                    LaunchedEffect(activeDoc.id, layoutMode, viewportWidthPx, viewportHeightPx) {
                        if (viewportWidthPx > 0f && viewportHeightPx > 0f) {
                            fitToViewport()
                        }
                    }

                    // Canvas Layout Toolbar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MindMapLayoutMode.entries.forEach { mode ->
                                val selected = layoutMode == mode
                                Surface(
                                    shape = RoundedCornerShape(BaiTokens.RadiusPill),
                                    color = if (selected) colors.accentPrimary.copy(alpha = 0.22f) else colors.surfaceElevated,
                                    border = BorderStroke(
                                        BaiTokens.BorderHairline,
                                        if (selected) colors.accentPrimary else colors.border
                                    ),
                                    modifier = Modifier.clickable { layoutMode = mode }
                                ) {
                                    Text(
                                        text = mode.label,
                                        color = if (selected) colors.accentPrimary else colors.textSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { zoom = (zoom * 0.85f).coerceIn(0.35f, 2.5f) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.ZoomOut, contentDescription = "Zoom Out", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { fitToViewport() },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Fit MindMap", tint = colors.accentPrimary, modifier = Modifier.size(16.dp))
                            }
                            IconButton(
                                onClick = { zoom = (zoom * 1.18f).coerceIn(0.35f, 2.5f) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Default.ZoomIn, contentDescription = "Zoom In", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    // Interactive Pan/Zoom MindMap Canvas
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .background(colors.surfaceElevated.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .clipToBounds()
                            .pointerInput(activeDoc.id, layoutMode) {
                                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                                    val oldZoom = zoom
                                    val newZoom = (oldZoom * gestureZoom).coerceIn(0.35f, 2.5f)
                                    val zoomRatio = newZoom / oldZoom
                                    panX = centroid.x - (centroid.x - panX) * zoomRatio + pan.x
                                    panY = centroid.y - (centroid.y - panY) * zoomRatio + pan.y
                                    zoom = newZoom
                                }
                            }
                    ) {
                        val wPx = with(density) { maxWidth.toPx() }
                        val hPx = with(density) { maxHeight.toPx() }
                        LaunchedEffect(wPx, hPx) {
                            viewportWidthPx = wPx
                            viewportHeightPx = hPx
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    transformOrigin = TransformOrigin(0f, 0f)
                                    translationX = panX
                                    translationY = panY
                                    scaleX = zoom
                                    scaleY = zoom
                                }
                        ) {
                            val edgeDefault = colors.accentSecondary.copy(alpha = 0.45f)
                            val edgeSelected = colors.accentPrimary

                            Canvas(modifier = Modifier.fillMaxSize()) {
                                for (item in positioned) {
                                    val parent = item.parentId?.let { nodeLookup[it] } ?: continue
                                    val isHighlighted = item.node.id == selectedNodeId || parent.node.id == selectedNodeId
                                    val strokeColor = if (isHighlighted) edgeSelected else edgeDefault
                                    val path = Path().apply {
                                        moveTo(parent.centerX, parent.centerY)
                                        when (layoutMode) {
                                            MindMapLayoutMode.TREE -> {
                                                val midX = (parent.centerX + item.centerX) / 2f
                                                cubicTo(midX, parent.centerY, midX, item.centerY, item.centerX, item.centerY)
                                            }
                                            MindMapLayoutMode.ORG -> {
                                                val midY = (parent.centerY + item.centerY) / 2f
                                                cubicTo(parent.centerX, midY, item.centerX, midY, item.centerX, item.centerY)
                                            }
                                            MindMapLayoutMode.RADIAL -> {
                                                lineTo(item.centerX, item.centerY)
                                            }
                                        }
                                    }
                                    drawPath(
                                        path = path,
                                        color = strokeColor,
                                        style = Stroke(
                                            width = if (isHighlighted) 4f else 2.5f,
                                            cap = StrokeCap.Round
                                        )
                                    )
                                }
                            }

                            val cardWidthDp = with(density) { NODE_WIDTH_PX.toDp() }
                            val cardHeightDp = with(density) { NODE_HEIGHT_PX.toDp() }

                            positioned.forEach { item ->
                                val isSelected = item.node.id == selectedNodeId
                                val isRoot = item.depth == 0
                                val borderColor = when {
                                    isSelected -> colors.accentPrimary
                                    isRoot -> colors.accentSecondary
                                    else -> colors.border
                                }
                                val bgColor = when {
                                    isSelected -> colors.accentPrimary.copy(alpha = 0.18f)
                                    isRoot -> colors.surfaceElevated
                                    else -> colors.bg.copy(alpha = 0.94f)
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = bgColor,
                                    border = BorderStroke(if (isSelected) 1.5.dp else BaiTokens.BorderHairline, borderColor),
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                (item.centerX - NODE_WIDTH_PX / 2f).roundToInt(),
                                                (item.centerY - NODE_HEIGHT_PX / 2f).roundToInt()
                                            )
                                        }
                                        .widthIn(min = cardWidthDp, max = cardWidthDp)
                                        .heightIn(min = cardHeightDp)
                                        .clickable {
                                            if (selectedNodeId == item.node.id) {
                                                editingNode = item.node
                                            } else {
                                                selectedNodeId = item.node.id
                                            }
                                        }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = item.node.label,
                                            color = if (isRoot) colors.accentPrimary else colors.textPrimary,
                                            fontSize = if (isRoot) 12.sp else 11.sp,
                                            fontWeight = if (item.depth <= 1) FontWeight.Bold else FontWeight.Medium
                                        )
                                        if (item.node.note.isNotBlank()) {
                                            Text(
                                                text = item.node.note,
                                                color = colors.textMuted,
                                                fontSize = 9.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bottom MindMapNodeDock (never clips selected node label)
                    val selectedNode = findNodeInTree(activeDoc.root, selectedNodeId) ?: activeDoc.root
                    val isRootSelected = selectedNode.id == activeDoc.root.id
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
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = "$nodeCount nodes",
                                        color = colors.textMuted,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Row {
                                        IconButton(
                                            onClick = { editingNode = selectedNode },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit Node", tint = colors.accentSecondary, modifier = Modifier.size(16.dp))
                                        }
                                        IconButton(
                                            onClick = {
                                                if (!isRootSelected) {
                                                    val nextRoot = deleteNodeFromTree(activeDoc.root, selectedNode.id)
                                                    updateActiveRoot(nextRoot)
                                                    selectedNodeId = nextRoot.id
                                                }
                                            },
                                            enabled = !isRootSelected,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Delete Node",
                                                tint = if (!isRootSelected) colors.danger else colors.textMuted.copy(alpha = 0.35f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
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
                                        val nextRoot = addChildToTree(activeDoc.root, selectedNode.id, newChildLabel.trim())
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
                                    selectedNodeId = parsedRoot.id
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

    editingNode?.let { target ->
        var editLabel by remember(target.id) { mutableStateOf(target.label) }
        var editNote by remember(target.id) { mutableStateOf(target.note) }
        AlertDialog(
            onDismissRequest = { editingNode = null },
            title = { Text("Edit Node") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editLabel,
                        onValueChange = { editLabel = it },
                        label = { Text("Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editNote,
                        onValueChange = { editNote = it },
                        label = { Text("Note (optional)") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = editLabel.trim()
                        if (trimmed.isNotEmpty()) {
                            updateActiveRoot(updateNodeInTree(activeDoc.root, target.id, trimmed, editNote.trim()))
                        }
                        editingNode = null
                    },
                    enabled = editLabel.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNode = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
