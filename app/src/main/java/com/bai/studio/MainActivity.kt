package com.bai.studio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.bai.studio.ble.BleServiceManager
import com.bai.studio.data.CoachActionType
import com.bai.studio.data.CoachMode
import com.bai.studio.data.MindMapManagerStore
import com.bai.studio.data.SettingsStore
import com.bai.studio.data.TacticalTopic
import com.bai.studio.security.BiometricAuthManager
import com.bai.studio.ui.components.BaiAmbientBackdrop
import com.bai.studio.ui.components.BaiCommandPaletteDialog
import com.bai.studio.ui.components.BaiExecutiveFloatingDock
import com.bai.studio.ui.components.BaiExecutiveTopBar
import com.bai.studio.ui.components.BaiNavItem
import com.bai.studio.ui.components.IntelligentCoachSheet
import com.bai.studio.ui.components.MindMapStudioDialog
import com.bai.studio.ui.designsystem.BaiSegmentedItem
import com.bai.studio.ui.designsystem.BaiSegmentedTabBar
import com.bai.studio.ui.screen.*
import com.bai.studio.ui.viewmodel.IntelligentCoachViewModel
import com.bai.studio.ui.theme.BaiBackdropBrush
import com.bai.studio.ui.theme.BaiBackground
import com.bai.studio.ui.theme.BaiReadingScale
import com.bai.studio.ui.theme.BaiStudioTheme
import com.bai.studio.ui.theme.BaiThemePreset
import com.bai.studio.ui.theme.BaiUiMode
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var bleServiceManager: BleServiceManager

    @Inject lateinit var settingsStore: SettingsStore
    @Inject lateinit var biometricAuthManager: BiometricAuthManager
    @Inject lateinit var mindMapStore: MindMapManagerStore

    private var isLocked by mutableStateOf(true)
    private var authErrorMessage by mutableStateOf<String?>(null)
    private var isEnrollmentRequired by mutableStateOf(false)
    private var wasInBackground = true
    private var userLeftApp = false
    private var userDismissedPrompt = false
    private var isPromptActive = false
    private var isRequestingPermissions = false
    private var isBiometricLockEnabled = true
    private var allowScreenshots = false
    private var activeBiometricPrompt: BiometricPrompt? = null

    private val requiredPermissions = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            add(Manifest.permission.BLUETOOTH)
            add(Manifest.permission.BLUETOOTH_ADMIN)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }.toTypedArray()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        isRequestingPermissions = false
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            startBleService()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize window security immediately
        updateWindowSecurity((isBiometricLockEnabled && isLocked) || !allowScreenshots)

        // Observe biometric lock preference
        lifecycleScope.launch {
            settingsStore.biometricLockEnabled.collect { enabled ->
                isBiometricLockEnabled = enabled
                if (!enabled) {
                    isLocked = false
                    userDismissedPrompt = false
                    authErrorMessage = null
                    updateWindowSecurity(!allowScreenshots)
                    checkAndRequestPermissions()
                } else if (isLocked) {
                    updateWindowSecurity(true)
                }
            }
        }

        // Observe screenshot / FLAG_SECURE preference
        lifecycleScope.launch {
            settingsStore.allowScreenshots.collect { allowed ->
                allowScreenshots = allowed
                updateWindowSecurity((isBiometricLockEnabled && isLocked) || !allowed)
            }
        }

        setContent {
            val darkMode by settingsStore.darkMode.collectAsStateWithLifecycle(initialValue = true)
            val themePresetId by settingsStore.themePreset.collectAsStateWithLifecycle(initialValue = "executive_obsidian")
            val uiModeId by settingsStore.uiMode.collectAsStateWithLifecycle(initialValue = "executive_command")
            val readingScaleId by settingsStore.readingScale.collectAsStateWithLifecycle(initialValue = "comfortable")
            val biometricEnabled by settingsStore.biometricLockEnabled.collectAsStateWithLifecycle(initialValue = true)

            val activePreset = remember(themePresetId, darkMode) {
                if (themePresetId.isNotBlank()) BaiThemePreset.fromId(themePresetId)
                else if (darkMode) BaiThemePreset.EXECUTIVE_OBSIDIAN else BaiThemePreset.DAYLIGHT_SLATE
            }
            val activeUiMode = remember(uiModeId) { BaiUiMode.fromId(uiModeId) }
            val activeScale = remember(readingScaleId) { BaiReadingScale.fromId(readingScaleId) }

            BaiStudioTheme(
                darkTheme = !activePreset.isLight,
                preset = activePreset,
                readingScale = activeScale
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val locked = biometricEnabled && isLocked
                    var hasUnlockedOnce by rememberSaveable { mutableStateOf(!locked) }
                    LaunchedEffect(locked) {
                        if (!locked) hasUnlockedOnce = true
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (hasUnlockedOnce) {
                            BaiStudioApp(
                                mindMapStore = mindMapStore,
                                preset = activePreset,
                                uiMode = activeUiMode,
                                onCycleTheme = {
                                    val all = BaiThemePreset.entries
                                    val next = all[(activePreset.ordinal + 1) % all.size]
                                    lifecycleScope.launch {
                                        settingsStore.setThemePreset(next.id)
                                        settingsStore.setDarkMode(!next.isLight)
                                    }
                                }
                            )
                        }
                        if (locked) {
                            Surface(
                                modifier = Modifier.fillMaxSize(),
                                color = MaterialTheme.colorScheme.background
                            ) {
                                BiometricLockScreen(
                                    errorMessage = authErrorMessage,
                                    isEnrollmentRequired = isEnrollmentRequired,
                                    onUnlockClicked = {
                                        showBiometricPrompt(force = true)
                                    },
                                    onAutoPrompt = {
                                        showBiometricPrompt(force = false)
                                    },
                                    onExitClicked = {
                                        finishAffinity()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        userLeftApp = true
    }

    override fun onResume() {
        super.onResume()
        userLeftApp = false
        if (!isBiometricLockEnabled) {
            isLocked = false
            wasInBackground = false
            userDismissedPrompt = false
            updateWindowSecurity(!allowScreenshots)
            return
        }

        if (wasInBackground) {
            wasInBackground = false
            isLocked = true
            userDismissedPrompt = false
            updateWindowSecurity(true)
            triggerBiometricPromptSafely(force = false)
        }
    }

    override fun onPause() {
        super.onPause()
        // Do not cancel activeBiometricPrompt or lock the activity here.
        // On Android, system dialogs (BiometricPrompt itself, permission prompts,
        // and device credential fallback activities) cause onPause().
    }

    override fun onStop() {
        super.onStop()
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isScreenOff = powerManager?.isInteractive == false

        // Only lock when the user actually navigates away or the device sleeps,
        // and NOT when a sub-activity like permission dialog or credential prompt is showing.
        if (!isRequestingPermissions && (userLeftApp || isScreenOff || !isPromptActive)) {
            wasInBackground = true
            userDismissedPrompt = false
            if (isBiometricLockEnabled) {
                isLocked = true
                updateWindowSecurity(true)
            }
            try {
                activeBiometricPrompt?.cancelAuthentication()
            } catch (_: Exception) {}
            activeBiometricPrompt = null
            isPromptActive = false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            activeBiometricPrompt?.cancelAuthentication()
        } catch (_: Exception) {}
        activeBiometricPrompt = null
        isPromptActive = false
    }

    private fun triggerBiometricPromptSafely(force: Boolean = false) {
        if (!isBiometricLockEnabled || !isLocked) return
        if (userDismissedPrompt && !force) return
        if (isPromptActive && !force) return

        window.decorView.post {
            if (!isFinishing && !isDestroyed && isBiometricLockEnabled && isLocked) {
                if (force || (!userDismissedPrompt && !isPromptActive)) {
                    showBiometricPrompt(force = force)
                }
            }
        }
    }

    private fun showBiometricPrompt(force: Boolean = false) {
        if (!isBiometricLockEnabled || !isLocked) return

        if (userDismissedPrompt && !force) return
        if (isPromptActive && !force) return

        if (force) {
            userDismissedPrompt = false
            if (isPromptActive) {
                try {
                    activeBiometricPrompt?.cancelAuthentication()
                } catch (_: Exception) {}
                activeBiometricPrompt = null
                isPromptActive = false
            }
        }

        // If the window/decorView is not yet attached to window (e.g. during immediate launch),
        // post to decorView so that the FragmentManager and window focus are completely ready.
        if (!window.decorView.isAttachedToWindow) {
            triggerBiometricPromptSafely(force = force)
            return
        }

        val canAuth = biometricAuthManager.canAuthenticate()
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            isEnrollmentRequired = (canAuth == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)
            authErrorMessage = when (canAuth) {
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                    "No biometrics or lock screen credentials enrolled on this device. Please enroll credentials in settings."
                BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                    "No biometric hardware detected on this device."
                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                    "Biometric hardware is currently unavailable. Tap to retry."
                else ->
                    "Biometric authentication unavailable (code: $canAuth)."
            }
            userDismissedPrompt = true
            isPromptActive = false
            return
        }

        isEnrollmentRequired = false
        isPromptActive = true
        userDismissedPrompt = false
        authErrorMessage = null

        try {
            activeBiometricPrompt = biometricAuthManager.authenticate(
                activity = this,
                title = "Unlock BAI-Studio",
                subtitle = "Strict Biometric Enclave",
                description = "Verify biometric identity or device credentials to access BAI-Studio",
                onSuccess = {
                    isLocked = false
                    isPromptActive = false
                    userDismissedPrompt = false
                    wasInBackground = false
                    activeBiometricPrompt = null
                    authErrorMessage = null
                    updateWindowSecurity(!allowScreenshots)
                    checkAndRequestPermissions()
                },
                onError = { errorCode, errString ->
                    isPromptActive = false
                    activeBiometricPrompt = null
                    isLocked = true
                    userDismissedPrompt = true
                    authErrorMessage = if (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED) {
                        "Authentication required to proceed."
                    } else {
                        errString.toString()
                    }
                },
                onFailed = {
                    authErrorMessage = "Biometric not recognized. Please try again."
                }
            )
        } catch (e: Exception) {
            isPromptActive = false
            activeBiometricPrompt = null
            userDismissedPrompt = true
            authErrorMessage = "Biometric prompt error: ${e.localizedMessage ?: "Unknown error"}"
        }
    }

    private fun updateWindowSecurity(secure: Boolean) {
        if (secure) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun checkAndRequestPermissions() {
        val missingPermissions = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missingPermissions.isEmpty()) {
            startBleService()
        } else {
            isRequestingPermissions = true
            permissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }

    private fun startBleService() {
        bleServiceManager.ensureServiceStarted()
    }
}

sealed class Screen(
    val route: String,
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    object Chat : Screen("chat", "Chat", Icons.Filled.Forum, Icons.Outlined.Forum)
    object Alchemy : Screen("alchemy", "Studio", Icons.Filled.Terminal, Icons.Outlined.Terminal)
    object Files : Screen("files", "Files", Icons.Filled.Folder, Icons.Outlined.Folder)
    object Audit : Screen("audit", "Audit", Icons.Filled.History, Icons.Outlined.History)
    object Device : Screen("device", "Device", Icons.Filled.Devices, Icons.Outlined.Devices)
    object Settings : Screen("settings", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
    object Docs : Screen("bruce_docs", "Docs", Icons.AutoMirrored.Filled.MenuBook, Icons.AutoMirrored.Outlined.MenuBook)
    object Dojo : Screen("bruce_dojo", "Dojo", Icons.Filled.FitnessCenter, Icons.Outlined.FitnessCenter)
}

val screens = listOf(
    Screen.Chat,
    Screen.Alchemy,
    Screen.Device,
    Screen.Settings
)

private val topLevelRoutes = screens.map { it.route }.toSet()

private val subScreenParents = mapOf(
    Screen.Audit.route to Screen.Chat.route,
    Screen.Files.route to Screen.Device.route,
    Screen.Dojo.route to Screen.Alchemy.route,
    Screen.Docs.route to Screen.Alchemy.route
)

@Composable
fun BaiStudioApp(
    mindMapStore: MindMapManagerStore,
    preset: BaiThemePreset = BaiThemePreset.EXECUTIVE_OBSIDIAN,
    uiMode: BaiUiMode = BaiUiMode.EXECUTIVE_COMMAND,
    onCycleTheme: () -> Unit = {}
) {
    val navController = rememberNavController()
    var showCommandPalette by remember { mutableStateOf(false) }
    var showCoachSheet by remember { mutableStateOf(false) }
    var showMindMapDialog by remember { mutableStateOf(false) }
    var activeDocsTopic by remember { mutableStateOf<TacticalTopic?>(null) }
    var activeDojoTopic by remember { mutableStateOf<TacticalTopic?>(null) }
    val coachViewModel: IntelligentCoachViewModel = hiltViewModel()
    val clipboard = LocalClipboardManager.current
    val toastContext = LocalContext.current

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val currentRoute = currentDestination?.route
    val effectiveRoute = subScreenParents[currentRoute] ?: currentRoute

    val dockItems = remember {
        screens.map {
            BaiNavItem(
                route = it.route,
                title = it.title,
                selectedIcon = it.selectedIcon,
                unselectedIcon = it.unselectedIcon,
                subtitle = when (it) {
                    Screen.Chat -> "AI Assistant & Tactical Chat"
                    Screen.Alchemy -> "Forge, Wireless, Oracle, Arsenal & Payloads"
                    Screen.Device -> "BLE / Wi-Fi Device Link"
                    Screen.Settings -> "AI Providers, Theme & Security"
                    else -> ""
                }
            )
        }
    }
    val paletteItems = remember(dockItems) {
        dockItems + listOf(
            BaiNavItem("coach", "Tactical Coach", Icons.Filled.School, Icons.Outlined.School, "5-Pillar RF, Bruce & Fieldcraft AI Mentor (/voice)"),
            BaiNavItem(Screen.Docs.route, "Docs & Manual", Icons.AutoMirrored.Filled.MenuBook, Icons.AutoMirrored.Outlined.MenuBook, "Searchable App User Guide & Offline Bruce Wiki"),
            BaiNavItem(Screen.Dojo.route, "Bruce Dojo", Icons.Filled.FitnessCenter, Icons.Outlined.FitnessCenter, "20-Tier Offline RF, Wireless & Hardware Dojo"),
            BaiNavItem("mindmap", "MindMap & Outliner", Icons.Filled.AccountTree, Icons.Outlined.AccountTree, "Bidirectional MindMap <-> Markdown Outliner"),
            BaiNavItem(Screen.Files.route, "Files", Icons.Filled.Folder, Icons.Outlined.Folder, "Device SD Card Explorer"),
            BaiNavItem(Screen.Audit.route, "Audit", Icons.Filled.History, Icons.Outlined.History, "Command & Tool Audit Log")
        )
    }
    val activeTitle = paletteItems.find { it.route == currentRoute }?.title ?: "Chat"

    fun navigateTopLevel(route: String) {
        val activeRoute = navController.currentBackStackEntry?.destination?.route
        if (activeRoute == route) return
        navController.navigate(route) {
            if (route in topLevelRoutes) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = activeRoute in topLevelRoutes
            } else {
                launchSingleTop = true
            }
        }
    }

    BaiAmbientBackdrop {
        Scaffold(
            modifier = Modifier.imePadding(),
            containerColor = Color.Transparent,
            topBar = {
                BaiExecutiveTopBar(
                    appTitle = "BAI-StudioP",
                    activeRouteTitle = activeTitle,
                    preset = preset,
                    activeRoute = currentRoute,
                    onOpenCoach = {
                        coachViewModel.focusTopic(TacticalTopic.fromRoute(currentRoute), activeRouteTitle = activeTitle)
                        showCoachSheet = true
                    },
                    onOpenDocs = {
                        activeDocsTopic = TacticalTopic.fromRoute(currentRoute)
                        navigateTopLevel(Screen.Docs.route)
                    },
                    onOpenDojo = {
                        activeDojoTopic = TacticalTopic.fromRoute(currentRoute)
                        navigateTopLevel(Screen.Dojo.route)
                    },
                    onOpenMindMap = { showMindMapDialog = true },
                    onOpenCommandPalette = { showCommandPalette = true },
                    onCycleTheme = onCycleTheme
                )
            },
            bottomBar = {
                if (uiMode == BaiUiMode.EXECUTIVE_COMMAND) {
                    BaiExecutiveFloatingDock(
                        items = dockItems,
                        effectiveRoute = effectiveRoute,
                        onSelect = { navigateTopLevel(it.route) }
                    )
                } else {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                        tonalElevation = 0.dp
                    ) {
                        screens.forEach { screen ->
                            val selected = if (screen.route == effectiveRoute) {
                                true
                            } else {
                                currentDestination?.hierarchy?.any { it.route == screen.route } == true
                            }

                            NavigationBarItem(
                                icon = {
                                    Icon(
                                        if (selected) screen.selectedIcon else screen.unselectedIcon,
                                        contentDescription = screen.title
                                    )
                                },
                                label = { Text(screen.title) },
                                selected = selected,
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                onClick = { navigateTopLevel(screen.route) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = Screen.Chat.route,
                modifier = Modifier.padding(innerPadding)
            ) {
                composable(Screen.Chat.route) {
                    var chatTab by rememberSaveable { mutableStateOf("chat") }
                    val chatTabs = remember {
                        listOf(
                            BaiSegmentedItem("chat", "Chat", Icons.Default.Forum),
                            BaiSegmentedItem("audit", "Audit", Icons.Default.History)
                        )
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            BaiSegmentedTabBar(
                                items = chatTabs,
                                selected = chatTab,
                                onSelect = { chatTab = it }
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            if (chatTab == "audit") {
                                AuditScreen()
                            } else {
                                ChatScreen(
                                    onNavigateToAudit = { chatTab = "audit" }
                                )
                            }
                        }
                    }
                }
                composable(Screen.Alchemy.route) {
                    StudioHostScreen(
                        onNavigateToChat = {
                            navController.navigate(Screen.Chat.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
                composable(Screen.Files.route) {
                    FileBrowserScreen()
                }
                composable(Screen.Audit.route) {
                    AuditScreen()
                }
                composable(Screen.Device.route) {
                    var deviceTab by rememberSaveable { mutableStateOf("link") }
                    val deviceTabs = remember {
                        listOf(
                            BaiSegmentedItem("link", "Link", Icons.Default.Link),
                            BaiSegmentedItem("files", "Files", Icons.Default.Folder)
                        )
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            BaiSegmentedTabBar(
                                items = deviceTabs,
                                selected = deviceTab,
                                onSelect = { deviceTab = it }
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            if (deviceTab == "files") {
                                FileBrowserScreen()
                            } else {
                                DeviceScreen(
                                    onNavigateToFiles = { deviceTab = "files" }
                                )
                            }
                        }
                    }
                }
                composable(Screen.Settings.route) {
                    SettingsScreen()
                }
                composable(Screen.Docs.route) {
                    BruceDocsScreen(
                        initialTopic = activeDocsTopic,
                        onAskCoach = { topic, docTitle ->
                            coachViewModel.focusTopic(
                                topic = topic,
                                preferredMode = CoachMode.TACTICAL,
                                autoPrompt = "Explain and help me apply the Bruce Doc: $docTitle",
                                activeRouteTitle = "Docs: $docTitle"
                            )
                            showCoachSheet = true
                        },
                        onOpenDojo = { topic ->
                            activeDojoTopic = topic
                            navigateTopLevel(Screen.Dojo.route)
                        },
                        onOpenTool = { topic ->
                            if (topic == TacticalTopic.HARDWARE) navigateTopLevel(Screen.Device.route)
                            else navigateTopLevel(Screen.Alchemy.route)
                        }
                    )
                }
                composable(Screen.Dojo.route) {
                    DojoScreen(
                        initialTopic = activeDojoTopic,
                        onOpenDoc = { topic ->
                            activeDocsTopic = topic
                            navigateTopLevel(Screen.Docs.route)
                        },
                        onAskCoach = { topic, prompt ->
                            coachViewModel.focusTopic(
                                topic = topic,
                                preferredMode = CoachMode.SOCRATIC,
                                autoPrompt = prompt,
                                activeRouteTitle = "Dojo: ${topic.shortLabel}"
                            )
                            showCoachSheet = true
                        },
                        onOpenTool = { topic ->
                            if (topic == TacticalTopic.HARDWARE) navigateTopLevel(Screen.Device.route)
                            else navigateTopLevel(Screen.Alchemy.route)
                        }
                    )
                }
            }
        }
        if (showCommandPalette) {
            BaiCommandPaletteDialog(
                items = paletteItems,
                onNavigate = { route ->
                    when (route) {
                        "coach" -> {
                            coachViewModel.focusTopic(TacticalTopic.fromRoute(currentRoute), activeRouteTitle = activeTitle)
                            showCoachSheet = true
                        }
                        "mindmap" -> showMindMapDialog = true
                        else -> navigateTopLevel(route)
                    }
                },
                onDismiss = { showCommandPalette = false }
            )
        }
        if (showMindMapDialog) {
            Dialog(
                onDismissRequest = { showMindMapDialog = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                MindMapStudioDialog(
                    store = mindMapStore,
                    onAskCoach = { topic, prompt ->
                        showMindMapDialog = false
                        coachViewModel.focusTopic(
                            topic = topic,
                            preferredMode = CoachMode.TACTICAL,
                            autoPrompt = prompt,
                            activeRouteTitle = "MindMap: ${topic.shortLabel}"
                        )
                        showCoachSheet = true
                    },
                    onOpenDoc = { topic ->
                        showMindMapDialog = false
                        activeDocsTopic = topic
                        navigateTopLevel(Screen.Docs.route)
                    },
                    onOpenDojo = { topic ->
                        showMindMapDialog = false
                        activeDojoTopic = topic
                        navigateTopLevel(Screen.Dojo.route)
                    },
                    onDismiss = { showMindMapDialog = false }
                )
            }
        }
        if (showCoachSheet) {
            androidx.activity.compose.BackHandler { showCoachSheet = false }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
            ) {
                IntelligentCoachSheet(
                    coachViewModel = coachViewModel,
                    activeRouteTitle = activeTitle,
                    onApplyAction = { action ->
                        showCoachSheet = false
                        when (action.type) {
                            CoachActionType.OPEN_WIRELESS_OPS,
                            CoachActionType.OPEN_ORACLE,
                            CoachActionType.OPEN_ARSENAL,
                            CoachActionType.OPEN_PAYLOAD_LAB -> navigateTopLevel(Screen.Alchemy.route)
                            CoachActionType.OPEN_DEVICE -> navigateTopLevel(Screen.Device.route)
                            CoachActionType.OPEN_DOC -> {
                                activeDocsTopic = action.topic ?: TacticalTopic.SUBGHZ
                                navigateTopLevel(Screen.Docs.route)
                            }
                            CoachActionType.OPEN_DOJO -> {
                                activeDojoTopic = action.topic ?: TacticalTopic.SUBGHZ
                                navigateTopLevel(Screen.Dojo.route)
                            }
                            CoachActionType.OPEN_MINDMAP -> showMindMapDialog = true
                            CoachActionType.SEND_TO_CHAT -> {
                                if (action.payloadText.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(action.payloadText))
                                    Toast.makeText(toastContext, "Prompt copied — paste in Chat", Toast.LENGTH_SHORT).show()
                                }
                                navigateTopLevel(Screen.Chat.route)
                            }
                            CoachActionType.COPY_PAYLOAD -> {
                                if (action.payloadText.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(action.payloadText))
                                    Toast.makeText(toastContext, "Copied payload to clipboard", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    onDismiss = { showCoachSheet = false }
                )
            }
        }
    }
}
