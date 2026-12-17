package com.steam.academy.lab01

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.steam.academy.lab01.ui.components.ExpressiveFloatingNavBar
import com.steam.academy.lab01.ui.screen.ControlScreen
import com.steam.academy.lab01.ui.screen.Screen
import com.steam.academy.lab01.ui.screen.SettingsScreen
import com.steam.academy.lab01.ui.screen.TelemetryScreen
import com.steam.academy.lab01.ui.theme.GemeloDigitalTheme
import com.steam.academy.lab01.ui.viewmodel.ControlViewModel
import com.steam.academy.lab01.ui.viewmodel.SettingsViewModel
import com.steam.academy.lab01.ui.viewmodel.ViewModelFactory

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: AppContainer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        appContainer = (application as AMECApplication).container

        setContent {
            val factory = remember { ViewModelFactory(appContainer) }
            val settingsViewModel: SettingsViewModel = viewModel(factory = factory)
            val controlViewModel: ControlViewModel = viewModel(factory = factory)
            val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()

            GemeloDigitalTheme(darkTheme = settingsState.darkTheme) {
                AMECApp(
                    controlViewModel = controlViewModel,
                    settingsViewModel = settingsViewModel,
                    activity = this
                )
            }
        }
    }
}

@Composable
fun AMECApp(
    controlViewModel: ControlViewModel,
    settingsViewModel: SettingsViewModel,
    activity: ComponentActivity
) {
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    // Safety invariant: always cut the move loop & send stop when Activity goes to background
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        controlViewModel.onAppBackgrounded()
    }

    LaunchedEffect(controlViewModel) {
        controlViewModel.snackbarErrorFlow.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    var currentScreen by remember { mutableStateOf<Screen?>(null) }

    LaunchedEffect(settingsState.isLoading) {
        if (!settingsState.isLoading && currentScreen == null) {
            currentScreen = if (settingsState.esp32Validation.isValid) Screen.Control else Screen.Network
        }
    }

    var hasLocalNetworkPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= 37) {
                ContextCompat.checkSelfPermission(
                    activity,
                    "android.permission.ACCESS_LOCAL_NETWORK"
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasLocalNetworkPermission = isGranted
        if (isGranted) {
            controlViewModel.onToggleConnection()
        }
    }

    val onRequestPermission = {
        if (Build.VERSION.SDK_INT >= 37) {
            permissionLauncher.launch("android.permission.ACCESS_LOCAL_NETWORK")
        } else {
            hasLocalNetworkPermission = true
        }
    }

    val activeScreen = currentScreen
    if (activeScreen == null) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            ExpressiveFloatingNavBar(
                currentScreen = activeScreen,
                onSelectScreen = { next ->
                    if (activeScreen == Screen.Control && next != Screen.Control) {
                        controlViewModel.onAppBackgrounded()
                    }
                    currentScreen = next
                }
            )
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = activeScreen,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            label = "mainTabAnim"
        ) { screen ->
            when (screen) {
                Screen.Control -> ControlScreen(
                    viewModel = controlViewModel,
                    hasLocalNetworkPermission = hasLocalNetworkPermission,
                    onRequestLocalNetworkPermission = onRequestPermission,
                    onNavigateToNetwork = { currentScreen = Screen.Network },
                    contentPadding = innerPadding
                )
                Screen.Telemetry -> TelemetryScreen(
                    viewModel = controlViewModel,
                    contentPadding = innerPadding
                )
                Screen.Network -> SettingsScreen(
                    viewModel = settingsViewModel,
                    onSavedAndConnect = { currentScreen = Screen.Control },
                    contentPadding = innerPadding
                )
            }
        }
    }
}
