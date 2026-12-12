@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.bai.studio.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.domain.model.AnalysisType
import com.bai.studio.ui.designsystem.BaiSegmentedItem
import com.bai.studio.ui.designsystem.BaiSegmentedTabBar
import com.bai.studio.ui.theme.LocalBaiColors
import com.bai.studio.ui.viewmodel.SpectralOracleViewModel

private enum class StudioTab(
    val title: String,
    val icon: ImageVector
) {
    ALCHEMY("Forge", Icons.Default.AutoAwesome),
    WIRELESS("Wireless", Icons.Default.WifiTethering),
    WIFI_ATTACKS("Wi-Fi Atks", Icons.Default.Wifi),
    BLE_ATTACKS("BLE Atks", Icons.Default.Bluetooth),
    RFID_NFC("RFID/NFC", Icons.Default.Nfc),
    ALL_TOOLS("All Tools", Icons.Default.Apps),
    ORACLE("Oracle", Icons.Default.Visibility),
    ARSENAL("Arsenal", Icons.Default.Sensors),
    PAYLOADS("Payloads", Icons.Default.Code),
    TRACKER("Tracker", Icons.Default.Radar),
    CHALLENGES("Challenges", Icons.Default.EmojiEvents),
    ACTIONS("Buttons", Icons.Default.Bolt)
}

@Composable
fun StudioHostScreen(
    onNavigateToChat: () -> Unit = {}
) {
    var selectedTabName by rememberSaveable { mutableStateOf(StudioTab.ALCHEMY.name) }
    val selectedTab = StudioTab.entries.find { it.name == selectedTabName } ?: StudioTab.ALCHEMY
    val colors = LocalBaiColors.current
    val oracleViewModel: SpectralOracleViewModel = hiltViewModel()
    val tabItems = remember {
        StudioTab.entries.map { BaiSegmentedItem(value = it, label = it.title, icon = it.icon) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
    ) {
        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            BaiSegmentedTabBar(
                items = tabItems,
                selected = selectedTab,
                onSelect = { selectedTabName = it.name }
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            when (selectedTab) {
                StudioTab.ALCHEMY -> AlchemyLabScreen()
                StudioTab.WIRELESS -> WirelessOpsScreen()
                StudioTab.WIFI_ATTACKS -> WifiAttacksScreen()
                StudioTab.BLE_ATTACKS -> BleAttacksScreen()
                StudioTab.RFID_NFC -> RfidOpsScreen()
                StudioTab.ALL_TOOLS -> BruceAllToolsScreen()
                StudioTab.ORACLE -> SpectralOracleScreen()
                StudioTab.ARSENAL -> SignalArsenalScreen()
                StudioTab.PAYLOADS -> PayloadLabScreen(
                    onNavigateBack = { selectedTabName = StudioTab.ALCHEMY.name }
                )
                StudioTab.TRACKER -> DeviceTrackerScreen(
                    onSendToOracle = { device ->
                        oracleViewModel.analyzeTrackedDevice(device, AnalysisType.FULL_ANALYSIS)
                        selectedTabName = StudioTab.ORACLE.name
                    }
                )
                StudioTab.CHALLENGES -> ChallengeIntelScreen()
                StudioTab.ACTIONS -> QuickActionsScreen(onNavigateToChat = onNavigateToChat)
            }
        }
    }
}
