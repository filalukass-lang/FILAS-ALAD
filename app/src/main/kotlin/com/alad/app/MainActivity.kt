package com.alad.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.alad.app.core.locale.AppLanguageManager
import com.alad.app.core.diagnostics.VoxoLatencyDiagnostics
import com.alad.app.core.service.AudioDubbingForegroundService
import com.alad.app.offline.OfflineModelStore
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.presentation.main.MainScreen
import com.alad.app.presentation.main.MainViewModel
import com.alad.app.presentation.main.MainViewModelFactory
import com.alad.app.presentation.diagnostics.DiagnosticsScreen
import com.alad.app.presentation.settings.SettingsScreen
import com.alad.app.presentation.settings.SettingsViewModel
import com.alad.app.presentation.settings.SettingsViewModelFactory

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageManager.wrap(newBase))
    }

    private lateinit var mainViewModel: MainViewModel
    private val offlineModelStore by lazy { OfflineModelStore(applicationContext) }
    private var offlineModelStatus by mutableStateOf("Kontroluji offline modely…")
    private var pendingDiagnosticsReport: String? = null

    private val diagnosticsDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val report = pendingDiagnosticsReport
        pendingDiagnosticsReport = null
        if (uri != null && !report.isNullOrBlank()) {
            lifecycleScope.launch(Dispatchers.IO) {
                val result = runCatching {
                    val output = contentResolver.openOutputStream(uri)
                        ?: error("Soubor se nepodařilo otevřít pro zápis.")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(report) }
                }
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    val message = if (result.isSuccess) {
                        "Diagnostika byla uložena."
                    } else {
                        "Uložení diagnostiky selhalo: " + result.exceptionOrNull()?.message
                    }
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    
    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startDubbingService(result.resultCode, result.data!!)
            mainViewModel.updateStatus("Connected")
        } else {
            Toast.makeText(this, getString(R.string.screen_capture_permission_denied), Toast.LENGTH_SHORT).show()
            mainViewModel.updateStatus("Disconnected")
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val audioGranted = permissions[Manifest.permission.RECORD_AUDIO] == true
        if (audioGranted) {
            launchScreenCapture()
        } else {
            Toast.makeText(this, getString(R.string.audio_permission_required), Toast.LENGTH_SHORT).show()
            mainViewModel.updateStatus("Disconnected")
        }
    }

    private fun refreshOfflineModelStatus(message: String? = null) {
        if (message != null) {
            offlineModelStatus = message
            return
        }
        lifecycleScope.launch {
            val sourceLanguage = runCatching {
                UserPreferencesRepository(applicationContext).sourceLangFlow.first()
            }.getOrDefault("en")
            val report = kotlinx.coroutines.withContext(Dispatchers.IO) {
                offlineModelStore.statusReport(sourceLanguage)
            }
            offlineModelStatus = report
        }
    }

    private val translationModelPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) lifecycleScope.launch {
            refreshOfflineModelStatus("Importuji a ověřuji VoxNexus MT…")
            runCatching { offlineModelStore.importTranslationModel(uri) }
                .onSuccess { Toast.makeText(this@MainActivity, getString(R.string.offline_translation_imported), Toast.LENGTH_LONG).show() }
                .onFailure { Toast.makeText(this@MainActivity, getString(R.string.offline_translation_import_failed, it.message.orEmpty()), Toast.LENGTH_LONG).show() }
            refreshOfflineModelStatus()
        }
    }

    private val voxNexusAsrPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) lifecycleScope.launch {
            refreshOfflineModelStatus("Importuji a ověřuji čtyři soubory English Zipformer ASR…")
            runCatching { offlineModelStore.importVoxNexusEnglishAsr(uris) }
                .onSuccess { Toast.makeText(this@MainActivity, getString(R.string.offline_asr_imported), Toast.LENGTH_LONG).show() }
                .onFailure { Toast.makeText(this@MainActivity, getString(R.string.offline_asr_import_failed, it.message.orEmpty()), Toast.LENGTH_LONG).show() }
            refreshOfflineModelStatus()
        }
    }

    private val whisperRussianAsrPicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) lifecycleScope.launch {
            refreshOfflineModelStatus("Importuji a ověřuji tři soubory Whisper Base…")
            runCatching { offlineModelStore.importWhisperRussianAsr(uris) }
                .onSuccess { Toast.makeText(this@MainActivity, getString(R.string.offline_asr_imported), Toast.LENGTH_LONG).show() }
                .onFailure { Toast.makeText(this@MainActivity, getString(R.string.offline_asr_import_failed, it.message.orEmpty()), Toast.LENGTH_LONG).show() }
            refreshOfflineModelStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        val repository = UserPreferencesRepository(applicationContext)
        refreshOfflineModelStatus()
        
        setContent {
            com.alad.app.ui.theme.ALADTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    var currentScreen by rememberSaveable { mutableStateOf("MAIN") }
                    
                    when (currentScreen) {
                        "MAIN" -> {
                            mainViewModel = viewModel(
                                factory = MainViewModelFactory(repository)
                            )
                            MainScreen(
                                viewModel = mainViewModel,
                                offlineModelStatus = offlineModelStatus,
                                onNavigateToSettings = { currentScreen = "SETTINGS" },
                                onConnectClicked = { checkPermissionsAndConnect() },
                                onDisconnectClicked = { stopDubbingService() },
                                onImportTranslationModel = { translationModelPicker.launch(arrayOf("*/*")) },
                                onImportVoxNexusEnglishAsr = { voxNexusAsrPicker.launch(arrayOf("*/*")) },
                                onImportWhisperRussianAsr = { whisperRussianAsrPicker.launch(arrayOf("*/*")) }
                            )
                        }
                        "SETTINGS" -> {
                            val settingsViewModel: SettingsViewModel = viewModel(
                                factory = SettingsViewModelFactory(repository)
                            )
                            SettingsScreen(
                                viewModel = settingsViewModel,
                                onBack = { currentScreen = "MAIN" },
                                onDiagnosticsClick = { currentScreen = "DIAGNOSTICS" }
                            )
                        }
                        "DIAGNOSTICS" -> {
                            DiagnosticsScreen(
                                onBack = { currentScreen = "SETTINGS" },
                                onStart = { VoxoLatencyDiagnostics.start(applicationContext) },
                                onStop = { VoxoLatencyDiagnostics.stop() },
                                onExport = { exportLatencyDiagnostics() }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun exportLatencyDiagnostics() {
        lifecycleScope.launch {
            VoxoLatencyDiagnostics.stop()
            val report = VoxoLatencyDiagnostics.readCompletedReport()
            if (report.isNullOrBlank()) {
                Toast.makeText(
                    this@MainActivity,
                    "Diagnostický soubor není k dispozici. Nejdřív spusť měření.",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            pendingDiagnosticsReport = report
            diagnosticsDocumentLauncher.launch("VOXO-diagnostika-" + System.currentTimeMillis() + ".csv")
        }
    }

    private fun checkPermissionsAndConnect() {
        lifecycleScope.launch {
            val repository = UserPreferencesRepository(applicationContext)
            val offlineEnabled = repository.offlineSubtitlesEnabledFlow.first()
            val apiKey = try {
                if (offlineEnabled) "" else repository.apiKeyFlow.first()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.api_key_read_error),
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            if (!offlineEnabled && apiKey.isBlank()) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.api_key_required),
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            val permissionsToRequest = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }

            val missingPermissions = permissionsToRequest.filter {
                ContextCompat.checkSelfPermission(this@MainActivity, it) != PackageManager.PERMISSION_GRANTED
            }

            if (missingPermissions.isEmpty()) {
                launchScreenCapture()
            } else {
                permissionLauncher.launch(missingPermissions.toTypedArray())
            }
        }
    }

    private fun launchScreenCapture() {
        val mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
    }

    private fun startDubbingService(resultCode: Int, data: Intent) {
        val intent = Intent(this, AudioDubbingForegroundService::class.java).apply {
            action = AudioDubbingForegroundService.ACTION_START
            putExtra(AudioDubbingForegroundService.EXTRA_RESULT_CODE, resultCode)
            putExtra(AudioDubbingForegroundService.EXTRA_RESULT_DATA, data)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopDubbingService() {
        val intent = Intent(this, AudioDubbingForegroundService::class.java).apply {
            action = AudioDubbingForegroundService.ACTION_STOP
        }
        startService(intent) // stopService or passing ACTION_STOP is fine
        mainViewModel.updateStatus("Disconnected")
    }
}
