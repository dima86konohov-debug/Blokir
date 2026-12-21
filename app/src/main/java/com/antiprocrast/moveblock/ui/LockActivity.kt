package com.antiprocrast.moveblock.ui

import android.content.Context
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
import com.antiprocrast.moveblock.data.GuardedActionType
import com.antiprocrast.moveblock.data.InstalledAppsRepository
import com.antiprocrast.moveblock.data.PendingAction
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
    private var isConfirmModeState by mutableStateOf(false)
    private var pendingConfirmAction by mutableStateOf<PendingAction?>(null)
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
                    isConfirmMode = isConfirmModeState,
                    confirmDescription = pendingConfirmAction?.description,
                    onUnlocked = { completedMode ->
                        lifecycleScope.launch {
                            when {
                                isConfirmModeState -> {
                                    val action = pendingConfirmAction
                                    if (action != null) {
                                        settingsStore.applyGuardedAction(action)
                                        AppLogger.i(
                                            TAG,
                                            "Подтверждено заданием ${completedMode.name}: ${action.description}"
                                        )
                                    }
                                }

                                isTestModeState -> {
                                    AppLogger.i(TAG, "Тест режима ${completedMode.name} успешно пройден")
                                }

                                blockedPackageState.isNotBlank() -> {
                                    settingsStore.grantTemporaryUnlock(
                                        packageName = blockedPackageState,
                                        durationMinutes = settings.unlockDurationMinutes
                                    )
                                    AppLogger.i(
                                        TAG,
                                        "Выполнено ${completedMode.name} — разблокировано '$blockedPackageState'"
                                    )
                                }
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
        currentBlockedPackage = if (isTestModeState || isConfirmModeState) null else blockedPackageState
    }

    override fun onPause() {
        isVisible = false
        super.onPause()
    }

    override fun onDestroy() {
        if (!isTestModeState && !isConfirmModeState && currentBlockedPackage == blockedPackageState) {
            currentBlockedPackage = null
        }
        isVisible = false
        super.onDestroy()
    }

    private fun readIntent(intent: Intent?) {
        val isTest = intent?.getBooleanExtra(EXTRA_TEST_MODE, false) ?: false
        val isConfirm = intent?.getBooleanExtra(EXTRA_CONFIRM_MODE, false) ?: false
        val pkg = intent?.getStringExtra(AppMonitorService.EXTRA_BLOCKED_PACKAGE).orEmpty()

        isTestModeState = isTest
        isConfirmModeState = isConfirm

        if (isConfirm) {
            val type = GuardedActionType.fromName(intent?.getStringExtra(EXTRA_ACTION_TYPE))
            val strVal = intent?.getStringExtra(EXTRA_ACTION_STR).orEmpty()
            val intVal = intent?.getIntExtra(EXTRA_ACTION_INT, 0) ?: 0
            val desc = intent?.getStringExtra(EXTRA_ACTION_DESC).orEmpty()
            pendingConfirmAction = type?.let {
                PendingAction(
                    type = it,
                    strValue = strVal,
                    intValue = intVal,
                    description = desc
                )
            }
            blockedPackageState = ""
            blockedLabelState = desc.ifBlank { "Изменение настроек" }
            blockedIconState = null
            currentBlockedPackage = null
        } else {
            pendingConfirmAction = null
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
    }

    private fun navigateToHome() {
        if (isTestModeState || isConfirmModeState) {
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
        const val EXTRA_CONFIRM_MODE = "extra_confirm_mode"
        const val EXTRA_ACTION_TYPE = "extra_action_type"
        const val EXTRA_ACTION_STR = "extra_action_str"
        const val EXTRA_ACTION_INT = "extra_action_int"
        const val EXTRA_ACTION_DESC = "extra_action_desc"

        @Volatile
        var isVisible: Boolean = false
            private set

        @Volatile
        var currentBlockedPackage: String? = null
            private set

        fun launchForConfirm(context: Context, action: PendingAction) {
            val intent = Intent(context, LockActivity::class.java).apply {
                putExtra(EXTRA_CONFIRM_MODE, true)
                putExtra(EXTRA_ACTION_TYPE, action.type.name)
                putExtra(EXTRA_ACTION_STR, action.strValue)
                putExtra(EXTRA_ACTION_INT, action.intValue)
                putExtra(EXTRA_ACTION_DESC, action.description)
            }
            context.startActivity(intent)
        }
    }
}
