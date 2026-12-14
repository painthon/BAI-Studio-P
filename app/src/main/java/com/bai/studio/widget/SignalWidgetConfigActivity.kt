package com.bai.studio.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.bai.studio.data.SettingsStore
import com.bai.studio.security.BiometricAuthManager
import com.bai.studio.ui.screen.BiometricLockScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.domain.model.SignalType
import com.bai.studio.ui.theme.BaiStudioTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class SignalWidgetConfigActivity : FragmentActivity() {

    @Inject
    lateinit var fileSystem: DeviceFileSystem

    @Inject
    lateinit var biometricAuthManager: BiometricAuthManager

    @Inject
    lateinit var settingsStore: SettingsStore

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var isUnlocked by mutableStateOf(false)
    private var isBiometricLockEnabled = true
    private var authError by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        setResult(RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        val widgetInfo = if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
        } else {
            null
        }
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID ||
            widgetInfo?.provider?.packageName != packageName
        ) {
            finish()
            return
        }

        lifecycleScope.launch {
            val lockEnabled = settingsStore.biometricLockEnabled.first()
            isBiometricLockEnabled = lockEnabled
            if (!lockEnabled) {
                isUnlocked = true
            } else {
                triggerBiometricAuth()
            }
        }

        setContent {
            BaiStudioTheme(darkTheme = true) {
                if (isUnlocked) {
                    WidgetConfigScreen(
                        loadSignals = { loadDeviceSignals() },
                        onSave = { signals ->
                            saveWidgetConfiguration(signals)
                            finishWithResult()
                        },
                        onCancel = { finish() }
                    )
                } else {
                    BiometricLockScreen(
                        errorMessage = authError,
                        isEnrollmentRequired = !biometricAuthManager.isBiometricAvailable(),
                        onUnlockClicked = { triggerBiometricAuth() },
                        onAutoPrompt = { triggerBiometricAuth() },
                        onExitClicked = { finish() }
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (isBiometricLockEnabled && !isChangingConfigurations) {
            isUnlocked = false
        }
    }

    private fun triggerBiometricAuth() {
        biometricAuthManager.authenticate(
            activity = this,
            title = "Unlock Widget Configuration",
            subtitle = "Authentication Required",
            description = "Verify identity to configure BAI-Studio signal shortcuts",
            onSuccess = {
                authError = null
                isUnlocked = true
            },
            onError = { _, errString ->
                authError = errString.toString()
            },
            onFailed = {
                authError = "Biometric not recognized. Please try again."
            }
        )
    }

    private suspend fun loadDeviceSignals(): Pair<List<SignalGroup>, Boolean> = withContext(Dispatchers.IO) {
        val sources = listOf(
            Triple("Sub-GHz", "subghz", SignalType.SUBGHZ.scanDirectories to ".sub"),
            Triple("Infrared", "ir", SignalType.INFRARED.scanDirectories to ".ir"),
            Triple("NFC", "nfc", SignalType.NFC.scanDirectories to ".nfc"),
            Triple("RFID", "rfid", SignalType.RFID.scanDirectories to ".rfid"),
            Triple("iButton", "ibutton", SignalType.IBUTTON.scanDirectories to ".ibtn"),
            Triple("BadUSB", "badusb", listOf("/sdcard/badusb") to ".txt")
        )

        var anyLiveSuccess = false
        val loadedGroups = sources.mapNotNull { (label, type, dirsAndExt) ->
            val (dirs, ext) = dirsAndExt
            val seenPaths = LinkedHashSet<String>()
            val signals = mutableListOf<WidgetSignal>()
            for (dir in dirs) {
                val listing = fileSystem.listDirectory(dir)
                if (listing.isSuccess) {
                    anyLiveSuccess = true
                    listing.getOrNull().orEmpty()
                        .filter { !it.isDirectory && it.name.endsWith(ext, ignoreCase = true) }
                        .forEach { entry ->
                            if (seenPaths.add(entry.path)) {
                                signals.add(
                                    WidgetSignal(
                                        id = entry.path,
                                        name = entry.name,
                                        type = type
                                    )
                                )
                            }
                        }
                }
            }
            if (signals.isEmpty()) null else SignalGroup(label, type, signals.sortedBy { it.name.lowercase() })
        }

        if (loadedGroups.isNotEmpty()) {
            loadedGroups to false
        } else {
            FALLBACK_PRESET_GROUPS to !anyLiveSuccess
        }
    }

    companion object {
        private val FALLBACK_PRESET_GROUPS = listOf(
            SignalGroup("Sub-GHz Presets", "subghz", listOf(
                WidgetSignal("/sdcard/subghz/garage.sub", "Garage Door (/sdcard/subghz/garage.sub)", "subghz"),
                WidgetSignal("/sdcard/subghz/gate.sub", "Gate Open (/sdcard/subghz/gate.sub)", "subghz"),
                WidgetSignal("/sdcard/subghz/car.sub", "Car Remote (/sdcard/subghz/car.sub)", "subghz")
            )),
            SignalGroup("Infrared Presets", "ir", listOf(
                WidgetSignal("/sdcard/infrared/tv.ir", "TV Power (/sdcard/infrared/tv.ir)", "ir"),
                WidgetSignal("/sdcard/infrared/ac.ir", "AC Toggle (/sdcard/infrared/ac.ir)", "ir")
            )),
            SignalGroup("NFC / RFID Presets", "nfc", listOf(
                WidgetSignal("/sdcard/nfc/badge.nfc", "Access Badge (/sdcard/nfc/badge.nfc)", "nfc"),
                WidgetSignal("/sdcard/rfid/fob.rfid", "Key Fob (/sdcard/rfid/fob.rfid)", "rfid")
            ))
        )
    }

    private fun saveWidgetConfiguration(signals: List<WidgetSignal?>) {
        val prefs = getSharedPreferences("widget_$appWidgetId", MODE_PRIVATE)
        prefs.edit().apply {
            signals.forEachIndexed { index, signal ->
                if (signal != null) {
                    putString("signal_${index}_id", signal.id)
                    putString("signal_${index}_name", signal.name)
                    putString("signal_${index}_type", signal.type)
                } else {
                    remove("signal_${index}_id")
                    remove("signal_${index}_name")
                    remove("signal_${index}_type")
                }
            }
            apply()
        }
    }

    private fun finishWithResult() {
        val appWidgetManager = AppWidgetManager.getInstance(this)
        SignalWidget.updateAppWidget(this, appWidgetManager, appWidgetId)

        val resultValue = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        setResult(RESULT_OK, resultValue)
        finish()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetConfigScreen(
    loadSignals: suspend () -> Pair<List<SignalGroup>, Boolean>,
    onSave: (List<WidgetSignal?>) -> Unit,
    onCancel: () -> Unit
) {
    var selectedSignals by remember { mutableStateOf(listOf<WidgetSignal?>(null, null, null, null)) }
    var selectedSlot by remember { mutableStateOf<Int?>(null) }
    var availableSignals by remember { mutableStateOf<List<SignalGroup>>(emptyList()) }
    var isUsingOfflinePresets by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val (groups, offline) = loadSignals()
        availableSignals = groups
        isUsingOfflinePresets = offline
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0D0D0D),
                        Color(0xFF1A1A2E)
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            // Header
            TopAppBar(
                title = {
                    Text(
                        "Configure Widget",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { onSave(selectedSignals) },
                        enabled = selectedSignals.any { it != null }
                    ) {
                        Text("Save", color = Color(0xFFFF6B00))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                )
            )

            // Signal Slots
            Text(
                text = if (isUsingOfflinePresets) {
                    "Device offline — select a preset or reconnect to load /sdcard signals"
                } else {
                    "Tap a slot to assign a signal"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (isUsingOfflinePresets) Color(0xFFFFB74D) else Color.Gray,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                repeat(4) { index ->
                    SignalSlot(
                        signal = selectedSignals[index],
                        isSelected = selectedSlot == index,
                        slotNumber = index + 1,
                        onClick = { selectedSlot = index },
                        onClear = {
                            selectedSignals = selectedSignals.toMutableList().apply {
                                set(index, null)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Divider(color = Color(0xFF333333), modifier = Modifier.padding(vertical = 8.dp))

            // Signal List
            if (selectedSlot != null) {
                Text(
                    text = "Select a signal for Slot ${selectedSlot!! + 1}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableSignals.forEach { group ->
                        item {
                            Text(
                                text = group.name,
                                style = MaterialTheme.typography.labelLarge,
                                color = Color(0xFFFF6B00),
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                        items(group.signals) { signal ->
                            SignalItem(
                                signal = signal,
                                isSelected = selectedSignals.contains(signal),
                                onClick = {
                                    selectedSlot?.let { slot ->
                                        selectedSignals = selectedSignals.toMutableList().apply {
                                            set(slot, signal)
                                        }
                                        selectedSlot = null
                                    }
                                }
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.TouchApp,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = Color(0xFF444444)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Tap a slot above to configure",
                            color = Color.Gray
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SignalSlot(
    signal: WidgetSignal?,
    isSelected: Boolean,
    slotNumber: Int,
    onClick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .aspectRatio(1f)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) Color(0xFF2A2A4E) else Color(0xFF1E1E2E)
        ),
        border = if (isSelected) {
            androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFFF6B00))
        } else null,
        shape = RoundedCornerShape(12.dp)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (signal != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(8.dp)
                ) {
                    Text(
                        text = signal.name.substringBefore(" "),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = signal.name.substringAfter(" "),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
                IconButton(
                    onClick = onClear,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(24.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Clear",
                        modifier = Modifier.size(14.dp),
                        tint = Color.Gray
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = "Add",
                        tint = Color(0xFF555555),
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "Slot $slotNumber",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF555555)
                    )
                }
            }
        }
    }
}

@Composable
fun SignalItem(
    signal: WidgetSignal,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) Color(0xFF2A3A2E) else Color(0xFF1E1E2E)
        ),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = signal.name,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            if (isSelected) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = "Selected",
                    tint = Color(0xFF00C853),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

data class SignalGroup(
    val name: String,
    val type: String,
    val signals: List<WidgetSignal>
)
