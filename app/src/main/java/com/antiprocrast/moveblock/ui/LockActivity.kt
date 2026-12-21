package com.antiprocrast.moveblock.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.antiprocrast.moveblock.data.AppSettings
import com.antiprocrast.moveblock.data.InstalledAppsRepository
import com.antiprocrast.moveblock.data.SettingsDataStore
import com.antiprocrast.moveblock.logging.AppLogger
import com.antiprocrast.moveblock.service.AppMonitorService
import com.antiprocrast.moveblock.ui.screens.LockExerciseScreen
import com.antiprocrast.moveblock.ui.theme.MoveBlockTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class LockActivity : ComponentActivity() {

    private lateinit var settingsStore: SettingsDataStore
    private lateinit var appsRepository: InstalledAppsRepository

    private var blockedPackageState by mutableStateOf("")
    private var blockedLabelState by mutableStateOf("")
    private var blockedIconState by mutableStateOf<Drawable?>(null)
    private var isTestModeState by mutableStateOf(false)
    private var settingsState by mutableStateOf<AppSettings?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        settingsStore = SettingsDataStore(this)
        appsRepository = InstalledAppsRepository(this)
        readIntent(intent)

        // Перехват кнопки «Назад» — возврат на рабочий стол, а не в заблокированное приложение
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    navigateToHome()
                }
            }
        )

        lifecycleScope.launch {
            settingsState = settingsStore.settingsFlow.first()
        }

        setContent {
            MoveBlockTheme {
                val settings = settingsState ?: return@MoveBlockTheme
                LockExerciseScreen(
                    blockedAppLabel = blockedLabelState,
                    blockedAppIcon = blockedIconState,
                    initialMode = settings.unlockMode,
                    targetForMode = { mode -> settings.targetFor(mode) },
                    unlockDurationMinutes = settings.unlockDurationMinutes,
                    isTestMode = isTestModeState,
                    onUnlocked = { completedMode ->
                        lifecycleScope.launch {
                            if (isTestModeState) {
                                AppLogger.i(TAG, "Тест режима ${completedMode.name} успешно пройден")
                            } else if (blockedPackageState.isNotBlank()) {
                                settingsStore.grantTemporaryUnlock(
                                    packageName = blockedPackageState,
                                    durationMinutes = settings.unlockDurationMinutes
                                )
                                AppLogger.i(
                                    TAG,
                                    "Выполнено ${completedMode.name} — разблокировано '$blockedPackageState'"
                                )
                            }
                            delay(1_100L)
                            finish()
                        }
                    },
                    onGoHome = {
                        navigateToHome()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
        lifecycleScope.launch {
            settingsState = settingsStore.settingsFlow.first()
        }
    }

    override fun onResume() {
        super.onResume()
        isVisible = true
        currentBlockedPackage = if (isTestModeState) null else blockedPackageState
    }

    override fun onPause() {
        isVisible = false
        super.onPause()
    }

    override fun onDestroy() {
        if (!isTestModeState && currentBlockedPackage == blockedPackageState) {
            currentBlockedPackage = null
        }
        isVisible = false
        super.onDestroy()
    }

    private fun readIntent(intent: Intent?) {
        val isTest = intent?.getBooleanExtra(EXTRA_TEST_MODE, false) ?: false
        val pkg = intent?.getStringExtra(AppMonitorService.EXTRA_BLOCKED_PACKAGE).orEmpty()
        isTestModeState = isTest
        blockedPackageState = pkg
        blockedLabelState = when {
            isTest -> "Проверка упражнения"
            pkg.isNotBlank() -> appsRepository.getAppLabel(pkg)
            else -> "Приложение"
        }
        blockedIconState = if (!isTest && pkg.isNotBlank()) {
            runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
        } else {
            null
        }
        currentBlockedPackage = if (isTest) null else pkg.ifBlank { null }
    }

    private fun navigateToHome() {
        if (isTestModeState) {
            finish()
            return
        }
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { startActivity(homeIntent) }
        finish()
    }

    companion object {
        private const val TAG = "LockActivity"
        const val EXTRA_TEST_MODE = "extra_test_mode"

        @Volatile
        var isVisible: Boolean = false
            private set

        @Volatile
        var currentBlockedPackage: String? = null
            private set
    }
}
