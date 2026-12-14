package com.bai.studio.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.bai.studio.data.CoachActionCard
import com.bai.studio.data.CoachContextSnapshot
import com.bai.studio.data.CoachDomain
import com.bai.studio.data.CoachMessage
import com.bai.studio.data.CoachMode
import com.bai.studio.data.CoachPlaybookAtlas
import com.bai.studio.ui.VoiceConversationController
import com.bai.studio.ui.designsystem.BaiCardVariant
import com.bai.studio.ui.designsystem.BaiSegmentedItem
import com.bai.studio.ui.designsystem.BaiSegmentedTabBar
import com.bai.studio.ui.designsystem.BaiStatusPill
import com.bai.studio.ui.designsystem.BaiSurfaceCard
import com.bai.studio.ui.designsystem.BaiTokens
import com.bai.studio.ui.theme.LocalBaiColors
import com.bai.studio.ui.viewmodel.IntelligentCoachViewModel

private enum class CoachSheetTab(val label: String) {
    CHAT("Chat"),
    PLAYBOOK("RF Matrix"),
    FIELDCRAFT("Fieldcraft (6)"),
    SAVED("History & Saved")
}

@Composable
fun IntelligentCoachSheet(
    coachViewModel: IntelligentCoachViewModel,
    activeRouteTitle: String,
    onApplyAction: (CoachActionCard) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalBaiColors.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    val state by coachViewModel.persistedState.collectAsState()
    val domain by coachViewModel.domain.collectAsState()
    val mode by coachViewModel.mode.collectAsState()
    val isBusy by coachViewModel.isBusy.collectAsState()
    val isSpeaking by coachViewModel.isSpeaking.collectAsState()
    val liveCtx by coachViewModel.liveContext.collectAsState()

    val contextSnapshot = remember(liveCtx, activeRouteTitle) {
        liveCtx.copy(activeRouteTitle = activeRouteTitle)
    }

    var activeTab by rememberSaveable { mutableStateOf(CoachSheetTab.CHAT) }
    var draft by remember { mutableStateOf("") }
    val chatListState = rememberLazyListState()

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text, isBusy) {
        if (activeTab != CoachSheetTab.CHAT && isBusy) {
            activeTab = CoachSheetTab.CHAT
        }
        val targetIndex = when {
            isBusy -> state.messages.size
            state.messages.isNotEmpty() -> state.messages.lastIndex
            else -> 0
        }
        if (state.messages.isNotEmpty() || isBusy) {
            chatListState.animateScrollToItem(targetIndex)
        }
    }

    // Hands-free "/voice" conversation loop
    val voiceScope = rememberCoroutineScope()
    val latestState by rememberUpdatedState(state)
    val latestRouteTitle by rememberUpdatedState(activeRouteTitle)
    val voice = remember(coachViewModel) {
        VoiceConversationController(
            context = context,
            scope = voiceScope,
            ask = { coachViewModel.sendMessage(it, latestRouteTitle) },
            speak = { coachViewModel.speak(it) },
            stopSpeaking = { coachViewModel.stopSpeaking() },
            isBusy = coachViewModel.isBusy,
            isSpeaking = coachViewModel.isSpeaking,
            lastReply = {
                latestState.messages.lastOrNull { !it.isUser && !it.isOfflineFallback }?.text
            }
        )
    }
    val voiceState by voice.state.collectAsState()
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voice.start()
        } else {
            Toast.makeText(context, "Microphone permission required for /voice", Toast.LENGTH_SHORT).show()
        }
    }
    DisposableEffect(voice) { onDispose { voice.release() } }

    fun ensureMicPermission(): Boolean {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        return hasMic
    }

    fun submitText(text: String) {
        if (voice.handleCommand(text) { ensureMicPermission() }) {
            draft = ""
            return
        }
        coachViewModel.sendMessage(text, activeRouteTitle)
        draft = ""
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .imePadding(),
        color = colors.bg
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface.copy(alpha = 0.92f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Tactical Coach",
                            color = colors.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        BaiStatusPill(
                            label = "5 Pillars · 6 Modes",
                            color = colors.accentPrimary
                        )
                    }
                    Text(
                        text = "Link: ${contextSnapshot.activeTransport} · AI: ${contextSnapshot.activeProvider} · Drills: ${state.drillsCompleted}",
                        color = colors.textMuted,
                        fontSize = 11.sp
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            if (voiceState.active) {
                                voice.stop("Voice conversation ended")
                            } else if (ensureMicPermission()) {
                                voice.start()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (voiceState.active) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (voiceState.active) "Stop /voice" else "Start /voice",
                            tint = if (voiceState.active) colors.danger else colors.accentPrimary
                        )
                    }
                    if (isSpeaking) {
                        IconButton(onClick = { coachViewModel.stopSpeaking() }) {
                            Icon(Icons.Default.VolumeOff, contentDescription = "Stop TTS", tint = colors.danger)
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close Coach", tint = colors.textSecondary)
                    }
                }
            }

            // Tab Bar
            BaiSegmentedTabBar(
                items = CoachSheetTab.entries.map { BaiSegmentedItem(it, it.label) },
                selected = activeTab,
                onSelect = { activeTab = it },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )

            when (activeTab) {
                CoachSheetTab.CHAT -> {
                    // Domain & Mode Selectors
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CoachDomain.entries.forEach { d ->
                            FilterChip(
                                selected = domain == d,
                                onClick = { coachViewModel.setDomain(d) },
                                label = { Text(d.shortLabel, fontSize = 11.sp) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CoachMode.entries.forEach { m ->
                            FilterChip(
                                selected = mode == m,
                                onClick = { coachViewModel.setMode(m) },
                                label = { Text(m.label, fontSize = 11.sp) }
                            )
                        }
                    }

                    // Quick Prompt Chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val quickPrompts = listOf(
                            "Decode 433.92 MHz .sub",
                            "Wi-Fi & BLE recon workflow",
                            "BadUSB DuckyScript safety",
                            "PN532 NFC triage steps",
                            "Run RF drill"
                        )
                        quickPrompts.forEach { qp ->
                            Surface(
                                shape = RoundedCornerShape(BaiTokens.RadiusPill),
                                color = colors.surfaceElevated,
                                border = BorderStroke(BaiTokens.BorderHairline, colors.border),
                                modifier = Modifier.clickable { submitText(qp) }
                            ) {
                                Text(
                                    text = qp,
                                    color = colors.accentSecondary,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    // Conversation Stream
                    LazyColumn(
                        state = chatListState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.messages.isEmpty()) {
                            item {
                                BaiSurfaceCard(variant = BaiCardVariant.TACTICAL) {
                                    Text(
                                        text = "BAI-Studio Tactical Coach Ready",
                                        color = colors.accentPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Mode: ${mode.label} — ${mode.subtitle}.\nType a question, tap a quick chip, or type /voice for hands-free speech.",
                                        color = colors.textSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }

                        items(state.messages, key = { it.id }) { msg ->
                            CoachMessageCard(
                                msg = msg,
                                onTogglePin = { coachViewModel.togglePin(msg.id) },
                                onSpeak = { coachViewModel.speak(msg.text) },
                                onCopy = {
                                    clipboard.setText(AnnotatedString(msg.text))
                                    Toast.makeText(context, "Copied Coach reply", Toast.LENGTH_SHORT).show()
                                },
                                onApplyAction = onApplyAction
                            )
                        }

                        if (isBusy) {
                            item {
                                BaiSurfaceCard(variant = BaiCardVariant.SUBTLE) {
                                    Text(
                                        text = "Coach (${mode.label}) is thinking…",
                                        color = colors.accentPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    // Voice Status Line
                    if (voiceState.active || voiceState.note != null) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .clickable { voice.stop("Voice conversation ended") },
                            shape = RoundedCornerShape(BaiTokens.RadiusSm),
                            color = colors.accentPrimary.copy(alpha = 0.12f),
                            border = BorderStroke(BaiTokens.BorderHairline, colors.accentPrimary.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = "${voiceState.note ?: "Voice active"} (tap to stop)",
                                color = colors.accentPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }

                    // Input Bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface.copy(alpha = 0.94f))
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = {
                                Text(
                                    "Ask Coach or type /voice (${mode.label})…",
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier.weight(1f),
                            maxLines = 4
                        )
                        FilledIconButton(
                            onClick = { submitText(draft) },
                            enabled = !isBusy && draft.isNotBlank(),
                            modifier = Modifier.size(44.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = colors.accentPrimary
                            )
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                        }
                    }
                }

                CoachSheetTab.PLAYBOOK -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            BaiSurfaceCard(variant = BaiCardVariant.TACTICAL) {
                                Text(
                                    text = "LilyGO T-Embed CC1101 · Subsystem Matrix",
                                    color = colors.accentPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Tap any subsystem to ask the Coach for a tactical walkthrough.",
                                    color = colors.textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        items(CoachPlaybookAtlas.rfQuickMatrix) { (title, guide) ->
                            BaiSurfaceCard(
                                modifier = Modifier.clickable {
                                    activeTab = CoachSheetTab.CHAT
                                    coachViewModel.sendMessage("Walk me through $title: $guide", activeRouteTitle)
                                }
                            ) {
                                Text(title, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(4.dp))
                                Text(guide, color = colors.textSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                }

                CoachSheetTab.FIELDCRAFT -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(CoachPlaybookAtlas.playbooks, key = { it.id }) { card ->
                            BaiSurfaceCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        card.title,
                                        color = colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    BaiStatusPill(label = card.category, color = colors.accentSecondary)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(card.summary, color = colors.textSecondary, fontSize = 12.sp)
                                Spacer(Modifier.height(6.dp))
                                card.checklist.forEach { step ->
                                    Text(
                                        text = "• $step",
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                CoachSheetTab.SAVED -> {
                    val pinned = state.messages.filter { it.pinned }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Pinned (${pinned.size}) · Total (${state.messages.size})",
                                    color = colors.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                OutlinedButton(onClick = { coachViewModel.clearHistory() }) {
                                    Text("Clear Unpinned", fontSize = 11.sp)
                                }
                            }
                        }
                        if (pinned.isEmpty()) {
                            item {
                                BaiSurfaceCard {
                                    Text(
                                        text = "No pinned Coach notes yet. Tap the bookmark icon on any reply in Chat to keep it here.",
                                        color = colors.textMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        } else {
                            items(pinned, key = { it.id }) { msg ->
                                CoachMessageCard(
                                    msg = msg,
                                    onTogglePin = { coachViewModel.togglePin(msg.id) },
                                    onSpeak = { coachViewModel.speak(msg.text) },
                                    onCopy = {
                                        clipboard.setText(AnnotatedString(msg.text))
                                        Toast.makeText(context, "Copied pinned note", Toast.LENGTH_SHORT).show()
                                    },
                                    onApplyAction = onApplyAction
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoachMessageCard(
    msg: CoachMessage,
    onTogglePin: () -> Unit,
    onSpeak: () -> Unit,
    onCopy: () -> Unit,
    onApplyAction: (CoachActionCard) -> Unit
) {
    val colors = LocalBaiColors.current
    val accent = if (msg.isUser) colors.accentSecondary else colors.accentPrimary
    val textState = rememberResizableTextState(msg.id)

    BaiSurfaceCard(
        variant = if (msg.isUser) BaiCardVariant.SUBTLE else BaiCardVariant.GLASS
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BaiStatusPill(
                    label = if (msg.isUser) "YOU" else "COACH · ${msg.mode.label.uppercase()}",
                    color = accent
                )
                if (msg.isOfflineFallback) {
                    BaiStatusPill(label = "OFFLINE", color = colors.warning)
                }
            }
            Row {
                TextAnswerResizeAndFullscreenIcons(
                    state = textState,
                    tint = colors.textSecondary,
                    iconSize = 15.dp,
                    buttonSize = 28.dp
                )
                IconButton(onClick = onCopy, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
                if (!msg.isUser) {
                    IconButton(onClick = onSpeak, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.VolumeUp,
                            contentDescription = "Speak",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(onClick = onTogglePin, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = if (msg.pinned) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            contentDescription = "Pin",
                            tint = if (msg.pinned) colors.accentPrimary else colors.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        ResizableTextAnswerBox(
            text = msg.text,
            title = if (msg.isUser) "Your Question" else "Coach · ${msg.mode.label}",
            state = textState,
            textColor = colors.textPrimary,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            fontFamily = if (!msg.isUser && msg.text.contains("`")) FontFamily.Monospace else FontFamily.Default,
            handleTint = colors.textSecondary.copy(alpha = 0.35f),
            onSpeak = if (!msg.isUser) { { onSpeak() } } else null
        )

        if (msg.actions.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                msg.actions.forEach { action ->
                    Surface(
                        shape = RoundedCornerShape(BaiTokens.RadiusSm),
                        color = colors.accentPrimary.copy(alpha = 0.12f),
                        border = BorderStroke(BaiTokens.BorderHairline, colors.accentPrimary.copy(alpha = 0.40f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onApplyAction(action) }
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text(
                                text = action.title,
                                color = colors.accentPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = action.summary,
                                color = colors.textSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
