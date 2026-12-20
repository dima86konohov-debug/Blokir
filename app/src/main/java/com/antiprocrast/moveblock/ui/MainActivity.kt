package com.antiprocrast.moveblock.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.antiprocrast.moveblock.data.AppSettings
import com.antiprocrast.moveblock.data.InstalledAppsRepository
import com.antiprocrast.moveblock.data.SettingsDataStore
import com.antiprocrast.moveblock.permissions.PermissionHelper
import com.antiprocrast.moveblock.service.AppMonitorService
import com.antiprocrast.moveblock.ui.screens.AppsScreen
import com.antiprocrast.moveblock.ui.screens.LogsScreen
import com.antiprocrast.moveblock.ui.screens.PermissionsScreen
import com.antiprocrast.moveblock.ui.theme.MbBackground
import com.antiprocrast.moveblock.ui.theme.MbSurface
import com.antiprocrast.moveblock.ui.theme.MoveBlockTheme

private enum class MainTab(val title: String) {
    APPS("Приложения"),
    PERMISSIONS("Разрешения"),
    LOGS("Логи")
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val settingsStore = SettingsDataStore(this)
        val appsRepository = InstalledAppsRepository(this)

        setContent {
            MoveBlockTheme {
                MoveBlockMainScaffold(
                    settingsStore = settingsStore,
                    appsRepository = appsRepository
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveBlockMainScaffold(
    settingsStore: SettingsDataStore,
    appsRepository: InstalledAppsRepository
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle(initialValue = AppSettings())
    var permissions by remember { mutableStateOf(PermissionHelper.snapshot(context)) }
    var currentTab by remember {
        mutableStateOf(
            if (permissions.requiredForBlockingGranted) MainTab.APPS else MainTab.PERMISSIONS
        )
    }

    // Обновляем статус разрешений при каждом возвращении в приложение
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissions = PermissionHelper.snapshot(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Автосинхронизация фонового сервиса с настройкой и разрешениями
    LaunchedEffect(settings.blockingEnabled, permissions.requiredForBlockingGranted) {
        if (settings.blockingEnabled && permissions.requiredForBlockingGranted) {
            if (!AppMonitorService.isRunning) {
                AppMonitorService.start(context)
            }
        } else if (!settings.blockingEnabled && AppMonitorService.isRunning) {
            AppMonitorService.stop(context)
        }
    }

    Scaffold(
        containerColor = MbBackground,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (currentTab) {
                            MainTab.APPS -> "MoveBlock"
                            MainTab.PERMISSIONS -> "Разрешения"
                            MainTab.LOGS -> "Логи и диагностика"
                        },
                        fontWeight = FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MbBackground
                )
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MbSurface) {
                NavigationBarItem(
                    selected = currentTab == MainTab.APPS,
                    onClick = { currentTab = MainTab.APPS },
                    icon = { Icon(Icons.Rounded.Apps, contentDescription = null) },
                    label = { Text(MainTab.APPS.title) }
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.PERMISSIONS,
                    onClick = { currentTab = MainTab.PERMISSIONS },
                    icon = { Icon(Icons.Rounded.Security, contentDescription = null) },
                    label = { Text(MainTab.PERMISSIONS.title) }
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.LOGS,
                    onClick = { currentTab = MainTab.LOGS },
                    icon = { Icon(Icons.Rounded.Terminal, contentDescription = null) },
                    label = { Text(MainTab.LOGS.title) }
                )
            }
        }
    ) { innerPadding ->
        when (currentTab) {
            MainTab.APPS -> AppsScreen(
                settings = settings,
                permissions = permissions,
                settingsStore = settingsStore,
                appsRepository = appsRepository,
                onOpenPermissions = { currentTab = MainTab.PERMISSIONS },
                onTestExercise = {
                    val intent = Intent(context, LockActivity::class.java).apply {
                        putExtra(LockActivity.EXTRA_TEST_MODE, true)
                    }
                    context.startActivity(intent)
                },
                modifier = Modifier.padding(innerPadding)
            )

            MainTab.PERMISSIONS -> PermissionsScreen(
                onSnapshotChanged = { updated -> permissions = updated },
                onContinueToApps = { currentTab = MainTab.APPS },
                modifier = Modifier.padding(innerPadding)
            )

            MainTab.LOGS -> LogsScreen(
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}
