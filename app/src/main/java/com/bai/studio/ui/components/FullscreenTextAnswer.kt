package com.bai.studio.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bai.studio.ui.theme.BaiPrimary
import kotlin.math.roundToInt

/**
 * Fullscreen reader dialog for any text answer, AI response, or generated output.
 * Supports text selection, font-size resizing (- / +), monospace toggle, copy, and optional TTS.
 */
@Composable
fun FullscreenTextAnswerDialog(
    title: String = "Text Answer",
    text: String,
    initialMonospace: Boolean = false,
    onSpeak: ((String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var fontSizeSp by remember { mutableFloatStateOf(if (initialMonospace) 13f else 15f) }
    var isMonospace by remember(initialMonospace) { mutableStateOf(initialMonospace) }
    var horizontalScrollEnabled by remember(initialMonospace) { mutableStateOf(initialMonospace) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top toolbar
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 6.dp)
                        )

                        // Font size decrease
                        IconButton(
                            onClick = { fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(10f) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.TextDecrease,
                                contentDescription = "Decrease text size",
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Text(
                            text = "${fontSizeSp.roundToInt()}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Font size increase
                        IconButton(
                            onClick = { fontSizeSp = (fontSizeSp + 2f).coerceAtMost(28f) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.TextIncrease,
                                contentDescription = "Increase text size",
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        // Monospace toggle
                        IconButton(
                            onClick = {
                                isMonospace = !isMonospace
                                horizontalScrollEnabled = isMonospace
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Code,
                                contentDescription = "Toggle monospace",
                                modifier = Modifier.size(18.dp),
                                tint = if (isMonospace) BaiPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Optional TTS
                        if (onSpeak != null) {
                            IconButton(
                                onClick = { onSpeak(text) },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Speak",
                                    modifier = Modifier.size(18.dp),
                                    tint = BaiPrimary
                                )
                            }
                        }

                        // Copy
                        IconButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText(title, text))
                                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copy",
                                modifier = Modifier.size(18.dp),
                                tint = BaiPrimary
                            )
                        }

                        // Exit fullscreen
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloseFullscreen,
                                contentDescription = "Exit fullscreen",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                HorizontalDivider()

                // Scrollable selectable content
                val vScroll = rememberScrollState()
                val hScroll = rememberScrollState()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(vScroll)
                        .then(if (horizontalScrollEnabled) Modifier.horizontalScroll(hScroll) else Modifier)
                        .padding(16.dp)
                ) {
                    SelectionContainer {
                        Text(
                            text = text,
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.45f).sp,
                            fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            }
        }
    }
}

/**
 * State holder for inline resizable + fullscreenable text answers.
 */
@Stable
class ResizableTextState(
    initialHeightDp: Float? = null,
    initialFontScale: Float = 1f
) {
    var customHeightDp by mutableStateOf(initialHeightDp)
    var fontScale by mutableFloatStateOf(initialFontScale)
    var resizeBarVisible by mutableStateOf(false)
    var isWidthExpanded by mutableStateOf(false)
    var showFullscreen by mutableStateOf(false)

    fun reset() {
        customHeightDp = null
        fontScale = 1f
        isWidthExpanded = false
    }
}

@Composable
fun rememberResizableTextState(
    key: Any? = Unit,
    initialHeightDp: Float? = null,
    initialFontScale: Float = 1f
): ResizableTextState {
    return remember(key) {
        ResizableTextState(initialHeightDp = initialHeightDp, initialFontScale = initialFontScale)
    }
}

/**
 * Inline resizable text answer container with:
 * - Selectable text (SelectionContainer)
 * - Vertical drag-to-resize handle (drag up/down to resize height; double-tap to reset)
 * - Font-size scaling controls when resize mode is active
 * - Built-in FullscreenTextAnswerDialog trigger
 */
@Composable
fun ResizableTextAnswerBox(
    text: String,
    title: String = "Text Answer",
    modifier: Modifier = Modifier,
    state: ResizableTextState = rememberResizableTextState(text),
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    fontFamily: FontFamily = FontFamily.Default,
    initialMonospaceFullscreen: Boolean = (fontFamily == FontFamily.Monospace),
    minHeightDp: Float = 72f,
    maxHeightDp: Float = 560f,
    alwaysShowDragHandle: Boolean = false,
    horizontalScrollable: Boolean = false,
    handleTint: Color = textColor.copy(alpha = 0.35f),
    onSpeak: ((String) -> Unit)? = null
) {
    val density = LocalDensity.current
    var measuredHeightDp by remember { mutableFloatStateOf(160f) }
    val isMultiline = remember(text) { text.contains('\n') || text.length > 100 }
    val showHandle = alwaysShowDragHandle || state.resizeBarVisible || state.customHeightDp != null || isMultiline

    val baseFontSize = if (textStyle.fontSize.value.isNaN()) 14f else textStyle.fontSize.value
    val scaledFontSize = (baseFontSize * state.fontScale).coerceIn(10f, 26f).sp

    Column(modifier = modifier) {
        if (state.resizeBarVisible) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    onClick = { state.fontScale = (state.fontScale - 0.12f).coerceAtLeast(0.75f) },
                    shape = RoundedCornerShape(6.dp),
                    color = textColor.copy(alpha = 0.08f)
                ) {
                    Text(
                        "A-",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Surface(
                    onClick = { state.fontScale = (state.fontScale + 0.12f).coerceAtMost(1.75f) },
                    shape = RoundedCornerShape(6.dp),
                    color = textColor.copy(alpha = 0.08f)
                ) {
                    Text(
                        "A+",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Surface(
                    onClick = { state.isWidthExpanded = !state.isWidthExpanded },
                    shape = RoundedCornerShape(6.dp),
                    color = if (state.isWidthExpanded) BaiPrimary.copy(alpha = 0.2f) else textColor.copy(alpha = 0.08f),
                    border = if (state.isWidthExpanded) BorderStroke(0.5.dp, BaiPrimary.copy(alpha = 0.5f)) else null
                ) {
                    Text(
                        if (state.isWidthExpanded) "Normal W" else "Wide",
                        fontSize = 10.sp,
                        color = if (state.isWidthExpanded) BaiPrimary else textColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (state.customHeightDp != null || state.fontScale != 1f || state.isWidthExpanded) {
                    Surface(
                        onClick = { state.reset() },
                        shape = RoundedCornerShape(6.dp),
                        color = textColor.copy(alpha = 0.08f)
                    ) {
                        Text(
                            "Reset",
                            fontSize = 10.sp,
                            color = textColor.copy(alpha = 0.8f),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        val heightMod = if (state.customHeightDp != null) {
            Modifier
                .height(state.customHeightDp!!.dp)
                .verticalScroll(rememberScrollState())
        } else {
            Modifier
        }

        val hScrollMod = if (horizontalScrollable) {
            Modifier.horizontalScroll(rememberScrollState())
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { size ->
                    if (state.customHeightDp == null && size.height > 0) {
                        measuredHeightDp = with(density) { size.height.toDp().value }
                    }
                }
                .then(heightMod)
                .then(hScrollMod)
        ) {
            SelectionContainer {
                Text(
                    text = text,
                    color = textColor,
                    style = textStyle.copy(
                        fontSize = scaledFontSize,
                        fontFamily = fontFamily
                    )
                )
            }
        }

        if (showHandle) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(18.dp)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = { state.customHeightDp = null }
                            )
                        }
                        .pointerInput(minHeightDp, maxHeightDp) {
                            detectVerticalDragGestures { change, dragAmount ->
                                change.consume()
                                val deltaDp = with(density) { dragAmount.toDp().value }
                                val current = state.customHeightDp ?: measuredHeightDp
                                state.customHeightDp = (current + deltaDp).coerceIn(minHeightDp, maxHeightDp)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(handleTint)
                    )
                }
                if (isMultiline && !state.resizeBarVisible) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = { state.fontScale = (state.fontScale - 0.12f).coerceAtLeast(0.75f) },
                            shape = RoundedCornerShape(5.dp),
                            color = textColor.copy(alpha = 0.08f)
                        ) {
                            Text(
                                "A-",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = textColor.copy(alpha = 0.85f),
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                        Surface(
                            onClick = { state.fontScale = (state.fontScale + 0.12f).coerceAtMost(1.75f) },
                            shape = RoundedCornerShape(5.dp),
                            color = textColor.copy(alpha = 0.08f)
                        ) {
                            Text(
                                "A+",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = textColor.copy(alpha = 0.85f),
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (state.showFullscreen) {
        FullscreenTextAnswerDialog(
            title = title,
            text = text,
            initialMonospace = initialMonospaceFullscreen,
            onSpeak = onSpeak,
            onDismiss = { state.showFullscreen = false }
        )
    }
}

/**
 * Compact Resize + Fullscreen icon buttons for message/card action rows.
 */
@Composable
fun TextAnswerResizeAndFullscreenIcons(
    state: ResizableTextState,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
    iconSize: Dp = 15.dp,
    buttonSize: Dp = 28.dp
) {
    IconButton(
        onClick = { state.resizeBarVisible = !state.resizeBarVisible },
        modifier = Modifier.size(buttonSize)
    ) {
        Icon(
            imageVector = Icons.Default.UnfoldMore,
            contentDescription = "Resize text answer",
            modifier = Modifier.size(iconSize),
            tint = if (state.resizeBarVisible || state.customHeightDp != null) BaiPrimary else tint
        )
    }
    IconButton(
        onClick = { state.showFullscreen = true },
        modifier = Modifier.size(buttonSize)
    ) {
        Icon(
            imageVector = Icons.Default.OpenInFull,
            contentDescription = "Fullscreen text answer",
            modifier = Modifier.size(iconSize),
            tint = tint
        )
    }
}
