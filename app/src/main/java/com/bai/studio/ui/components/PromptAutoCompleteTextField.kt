package com.bai.studio.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bai.studio.data.PromptHistoryEntry
import com.bai.studio.data.PromptHistoryMatcher
import com.bai.studio.data.PromptSlashCommandParser

@Composable
fun PromptAutoCompleteTextField(
    value: String,
    onValueChange: (String) -> Unit,
    historyEntries: List<PromptHistoryEntry>,
    onRemoveHistoryEntry: ((String) -> Unit)? = null,
    extraBuiltIns: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    minLines: Int = 1,
    maxLines: Int = 4,
    showSuggestionsBelow: Boolean = false,
    maxSuggestions: Int = 5,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    shape: Shape = OutlinedTextFieldDefaults.shape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
    onAppendSuggestion: ((String) -> Unit)? = null,
    onExpandClick: (() -> Unit)? = null,
    showSlashHints: Boolean = false,
    onSlashHintSelected: ((String) -> Unit)? = null
) {
    var isFocused by remember { mutableStateOf(false) }

    val slashHints by remember(value, showSlashHints) {
        derivedStateOf {
            if (showSlashHints) PromptSlashCommandParser.matchingHints(value) else emptyList()
        }
    }

    val suggestions by remember(value, historyEntries, extraBuiltIns) {
        derivedStateOf {
            PromptHistoryMatcher.getSuggestions(
                entries = historyEntries,
                query = value,
                extraBuiltIns = extraBuiltIns,
                limit = maxSuggestions
            )
        }
    }
    val historySet = remember(historyEntries) { historyEntries.map { it.text }.toSet() }

    val composedTrailing: (@Composable () -> Unit)? = if (trailingIcon != null || onExpandClick != null) {
        {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onExpandClick != null) {
                    IconButton(onClick = onExpandClick) {
                        Icon(
                            imageVector = Icons.Default.Fullscreen,
                            contentDescription = "Expand Editor",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                trailingIcon?.invoke()
            }
        }
    } else null

    Column(modifier = modifier) {
        if (!showSuggestionsBelow) {
            if (slashHints.isNotEmpty()) {
                PromptSlashHintStrip(
                    hints = slashHints,
                    onPick = { syntax ->
                        if (onSlashHintSelected != null) onSlashHintSelected(syntax)
                        else onValueChange(syntax)
                    }
                )
            } else {
                PromptSuggestionStrip(
                    visible = isFocused && suggestions.isNotEmpty(),
                    suggestions = suggestions,
                    historySet = historySet,
                    canAppend = value.isNotBlank() && onAppendSuggestion != null,
                    onSelect = onValueChange,
                    onAppend = onAppendSuggestion,
                    onRemove = onRemoveHistoryEntry
                )
            }
        }

        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            placeholder = placeholder,
            trailingIcon = composedTrailing,
            enabled = enabled,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            shape = shape,
            colors = colors,
            minLines = minLines,
            maxLines = maxLines,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { isFocused = it.isFocused }
        )

        if (showSuggestionsBelow) {
            if (slashHints.isNotEmpty()) {
                PromptSlashHintStrip(
                    hints = slashHints,
                    onPick = { syntax ->
                        if (onSlashHintSelected != null) onSlashHintSelected(syntax)
                        else onValueChange(syntax)
                    }
                )
            } else {
                PromptSuggestionStrip(
                    visible = isFocused && suggestions.isNotEmpty(),
                    suggestions = suggestions,
                    historySet = historySet,
                    canAppend = value.isNotBlank() && onAppendSuggestion != null,
                    onSelect = onValueChange,
                    onAppend = onAppendSuggestion,
                    onRemove = onRemoveHistoryEntry
                )
            }
        }
    }
}

@Composable
private fun PromptSuggestionStrip(
    visible: Boolean,
    suggestions: List<String>,
    historySet: Set<String>,
    canAppend: Boolean,
    onSelect: (String) -> Unit,
    onAppend: ((String) -> Unit)?,
    onRemove: ((String) -> Unit)?
) {
    AnimatedVisibility(visible = visible) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            suggestions.forEach { item ->
                val isHistory = item in historySet
                Row(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .border(
                            width = 1.dp,
                            color = if (isHistory) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(8.dp)
                        )
                        .clickable { onSelect(item) }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isHistory) Icons.Default.History else Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = if (isHistory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = item,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 240.dp)
                    )
                    if (canAppend && onAppend != null) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Append",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(15.dp)
                                .clickable { onAppend(item) }
                        )
                    }
                    if (isHistory && onRemove != null) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remove",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(13.dp)
                                .clickable { onRemove(item) }
                        )
                    }
                }
            }
        }
    }
}
