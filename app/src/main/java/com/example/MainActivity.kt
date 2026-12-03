package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.configureAppCheck
import com.example.ui.MainViewModel
import com.example.ui.screens.GamePickerScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TranslationMemoryScreen
import com.example.ui.theme.GameTranslatorTheme
import kotlinx.coroutines.launch

private const val ROUTE_HOME = "home"
private const val ROUTE_GAMES = "games"
private const val ROUTE_MEMORY = "memory"
private const val ROUTE_SETTINGS = "settings"

private data class NavDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val destinations = listOf(
    NavDestination(ROUTE_HOME, "Translator", Icons.Rounded.Translate, Icons.Outlined.Translate),
    NavDestination(ROUTE_GAMES, "Games", Icons.Rounded.SportsEsports, Icons.Outlined.SportsEsports),
    NavDestination(ROUTE_MEMORY, "Memory", Icons.Rounded.Storage, Icons.Outlined.Storage),
    NavDestination(ROUTE_SETTINGS, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Mandatory Step 1: Configure Firebase App Check with launch intent before UI/ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            GameTranslatorTheme(darkTheme = true) {
                GameTranslatorApp()
            }
        }
    }
}

@Composable
fun GameTranslatorApp(viewModel: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val metrics by viewModel.sessionMetrics.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val isLoadingApps by viewModel.isLoadingApps.collectAsStateWithLifecycle()
    val memoryEntries by viewModel.memoryEntries.collectAsStateWithLifecycle()
    val totalCachedCount by viewModel.totalCachedCount.collectAsStateWithLifecycle()
    val selectedGameCachedCount by viewModel.selectedGameCachedCount.collectAsStateWithLifecycle()
    val liveTestState by viewModel.liveTestState.collectAsStateWithLifecycle()

    var hasOverlayPermission by remember { mutableStateOf(viewModel.hasOverlayPermission()) }
    var hasNotificationPermission by remember { mutableStateOf(viewModel.hasNotificationPermission()) }
    var pendingCaptureStart by remember { mutableStateOf(false) }

    // Refresh permission state when returning from system Overlay Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = viewModel.hasOverlayPermission()
                hasNotificationPermission = viewModel.hasNotificationPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK && result.data != null) {
            viewModel.startTranslationService(result.resultCode, result.data, fallbackOnly = false)
        } else {
            uiScope.launch {
                snackbarHostState.showSnackbar("Screen capture cancelled. You can use Quick-Translate Bubble mode anytime.")
            }
        }
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        hasOverlayPermission = viewModel.hasOverlayPermission()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
        if (pendingCaptureStart) {
            pendingCaptureStart = false
            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
        }
    }

    fun requestOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        overlayPermissionLauncher.launch(intent)
    }

    fun launchCaptureFlow(fallbackOnly: Boolean) {
        if (!viewModel.hasOverlayPermission()) {
            requestOverlaySettings()
            uiScope.launch {
                snackbarHostState.showSnackbar("Enable 'Display over other apps' first.")
            }
            return
        }
        if (fallbackOnly) {
            viewModel.startTranslationService(android.app.Activity.RESULT_CANCELED, null, fallbackOnly = true)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !viewModel.hasNotificationPermission()) {
            pendingCaptureStart = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_HOME

    val selectedGameIcon = remember(settings.lastSelectedPackage) {
        viewModel.loadAppIcon(settings.lastSelectedPackage)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpandedWidth = maxWidth >= 700.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!isExpandedWidth) {
                    NavigationBar(windowInsets = WindowInsets.navigationBars) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (currentRoute != dest.route) {
                                        navController.navigate(dest.route) {
                                            popUpTo(ROUTE_HOME) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag("nav_${dest.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isExpandedWidth) {
                    NavigationRail {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    if (currentRoute != dest.route) {
                                        navController.navigate(dest.route) {
                                            popUpTo(ROUTE_HOME) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag("rail_${dest.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_HOME,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_HOME) {
                        HomeScreen(
                            settings = settings,
                            metrics = metrics,
                            selectedGameIcon = selectedGameIcon,
                            selectedGameCachedCount = selectedGameCachedCount,
                            hasOverlayPermission = hasOverlayPermission,
                            liveTestState = liveTestState,
                            onSelectGameClick = {
                                navController.navigate(ROUTE_GAMES) {
                                    launchSingleTop = true
                                }
                            },
                            onRequestOverlayPermission = { requestOverlaySettings() },
                            onStartTranslationClick = { launchCaptureFlow(fallbackOnly = false) },
                            onStartFallbackOnlyClick = { launchCaptureFlow(fallbackOnly = true) },
                            onStopTranslationClick = { viewModel.stopTranslationService() },
                            onTogglePauseClick = { viewModel.toggleOverlayPause() },
                            onToggleVisibilityClick = { viewModel.toggleOverlayVisibility() },
                            onPerformanceModeSelected = { viewModel.setPerformanceMode(it) },
                            onRunTestTranslation = { viewModel.runTestTranslation(it) }
                        )
                    }

                    composable(ROUTE_GAMES) {
                        GamePickerScreen(
                            apps = installedApps,
                            isLoading = isLoadingApps,
                            selectedPackage = settings.lastSelectedPackage,
                            iconLoader = { pkg -> viewModel.loadAppIcon(pkg) },
                            onSelectApp = { app ->
                                viewModel.selectGame(app)
                                navController.popBackStack(ROUTE_HOME, inclusive = false)
                            },
                            onRefresh = { viewModel.refreshInstalledApps() }
                        )
                    }

                    composable(ROUTE_MEMORY) {
                        TranslationMemoryScreen(
                            entries = memoryEntries,
                            totalCount = totalCachedCount,
                            onDeleteEntry = { viewModel.deleteMemoryEntry(it) },
                            onClearAll = { viewModel.clearAllMemory() }
                        )
                    }

                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            settings = settings,
                            deviceRamGb = viewModel.deviceRamGb,
                            hasOverlayPermission = hasOverlayPermission,
                            hasNotificationPermission = hasNotificationPermission,
                            onFontSizeChange = { viewModel.updateFontSize(it) },
                            onOpacityChange = { viewModel.updateBackgroundOpacity(it) },
                            onPositionModeChange = { viewModel.updateOverlayPositionMode(it) },
                            onPerformanceModeChange = { viewModel.setPerformanceMode(it) },
                            onAutoLaunchChange = { viewModel.updateAutoLaunchGame(it) },
                            onAdaptiveThrottlingChange = { viewModel.updateAdaptiveThrottling(it) },
                            onShowOriginalHintChange = { viewModel.updateShowOriginalHint(it) },
                            onLockOverlayChange = { viewModel.updateLockOverlayPosition(it) }
                        )
                    }
                }
            }
        }
    }
}
