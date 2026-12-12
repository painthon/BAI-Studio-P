package com.bai.studio.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bai.studio.ble.ActiveTransport
import com.bai.studio.ble.BruceCommandLog
import com.bai.studio.ui.theme.BaiAccent
import com.bai.studio.ui.theme.BaiPrimary
import com.bai.studio.ui.theme.RiskHigh

@Composable
internal fun BruceAttackHeader(
    title: String,
    subtitle: String,
    activeTransport: ActiveTransport,
    isBusy: Boolean,
    statusBanner: String?,
    errorBanner: String?,
    onDismissBanner: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        val (badgeLabel, badgeColor) = when (activeTransport) {
            ActiveTransport.HYBRID -> "HYBRID" to BaiAccent
            ActiveTransport.WIFI -> "WI-FI" to BaiAccent
            ActiveTransport.USB -> "USB" to BaiAccent
            ActiveTransport.BLE -> "BLE" to BaiPrimary
            ActiveTransport.NONE -> "OFFLINE" to RiskHigh
        }
        Surface(
            color = badgeColor.copy(alpha = 0.18f),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.6f))
        ) {
            Text(
                text = badgeLabel,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = badgeColor
            )
        }
    }

    if (isBusy) {
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            color = BaiPrimary
        )
    }

    statusBanner?.let { msg ->
        BruceBanner(text = msg, isError = false, onDismiss = onDismissBanner)
    }
    errorBanner?.let { err ->
        BruceBanner(text = err, isError = true, onDismiss = onDismissBanner)
    }
}

@Composable
private fun BruceBanner(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    val bg = if (isError) RiskHigh.copy(alpha = 0.16f) else BaiAccent.copy(alpha = 0.14f)
    val fg = if (isError) RiskHigh else BaiAccent
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        color = bg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, fg.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = fg
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = fg, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
internal fun BruceSectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            content()
        }
    }
}

@Composable
internal fun BruceLiveLogCard(
    logs: List<BruceCommandLog>,
    onClear: () -> Unit
) {
    BruceSectionCard(
        title = "Live Bruce CLI Output",
        subtitle = "Actual device responses from BLE / Wi-Fi transport"
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onClear) {
                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear Log", fontSize = 12.sp)
            }
        }
        val recent = logs.takeLast(8).reversed()
        if (recent.isEmpty()) {
            Text(
                text = "No commands dispatched yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                recent.forEach { entry ->
                    Surface(
                        color = Color.Black.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                text = "${if (entry.ok) "[OK]" else "[ERR]"} > ${entry.command}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (entry.ok) BaiAccent else RiskHigh
                            )
                            if (entry.output.isNotBlank()) {
                                Text(
                                    text = entry.output.take(300),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
