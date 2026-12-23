package com.xmediasaver.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.xmediasaver.app.ui.MainViewModel
import com.xmediasaver.app.ui.screens.DownloadsScreen
import com.xmediasaver.app.ui.screens.ScannerScreen
import com.xmediasaver.app.ui.screens.SettingsScreen
import com.xmediasaver.app.ui.theme.XMediaSaverTheme

private enum class AppTab(val label: String, val icon: ImageVector) {
    SCAN("Scan", Icons.Rounded.Search),
    DOWNLOADS("Downloads", Icons.Rounded.Download),
    SETTINGS("Settings", Icons.Rounded.Settings)
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleSendIntent(intent)

        setContent {
            XMediaSaverTheme {
                XMediaSaverApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSendIntent(intent)
    }

    private fun handleSendIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                viewModel.handleSharedText(sharedText)
            }
        }
    }
}

@Composable
private fun XMediaSaverApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    var currentTab by remember { mutableStateOf(AppTab.SCAN) }
    val snackbarHostState = remember { SnackbarHostState() }

    val urlInput by viewModel.urlInput.collectAsState()
    val scanState by viewModel.scanState.collectAsState()
    val downloadState by viewModel.downloadState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val selectedFiles by viewModel.selectedFiles.collectAsState()
    val statusBanner by viewModel.statusBanner.collectAsState()
    val cookieStatus by viewModel.cookieStatusMessage.collectAsState()
    val verifyingCookie by viewModel.verifyingCookie.collectAsState()

    // Request legacy external storage permission on Android 8–9 only
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    LaunchedEffect(statusBanner) {
        val message = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearBanner()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            if (tab == AppTab.DOWNLOADS && downloadState.running) {
                                BadgedBox(badge = { Badge { Text("${downloadState.total}") } }) {
                                    Icon(tab.icon, contentDescription = tab.label)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = tab.label)
                            }
                        },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentTab) {
                AppTab.SCAN -> ScannerScreen(
                    urlInput = urlInput,
                    scanState = scanState,
                    hasAuthToken = settings.hasAuthToken,
                    selectedFiles = selectedFiles,
                    onUrlChange = viewModel::setUrlInput,
                    onModeChange = viewModel::setScanMode,
                    onScanClick = viewModel::startScan,
                    onStopClick = viewModel::stopAll,
                    onDownloadKind = viewModel::downloadByKind,
                    onDownloadSingle = viewModel::downloadSingle,
                    onDownloadSelected = viewModel::downloadSelected,
                    onToggleSelect = viewModel::toggleSelection,
                    onSelectAll = viewModel::selectAllVisible,
                    onClearSelection = viewModel::clearSelection,
                    onOpenSettings = { currentTab = AppTab.SETTINGS },
                    onOpenDownloads = { currentTab = AppTab.DOWNLOADS }
                )

                AppTab.DOWNLOADS -> DownloadsScreen(
                    state = downloadState,
                    onStop = viewModel::stopAll,
                    onRetryFailed = viewModel::retryFailed
                )

                AppTab.SETTINGS -> SettingsScreen(
                    settings = settings,
                    cookieStatusMessage = cookieStatus,
                    verifyingCookie = verifyingCookie,
                    onSaveAuthToken = viewModel::saveAuthToken,
                    onVerifyAuthToken = viewModel::verifyAuthToken,
                    onClearAuthToken = viewModel::clearAuthToken,
                    onSaveCt0Override = viewModel::saveCt0Override,
                    onWorkersChange = viewModel::setWorkers,
                    onMaxPagesChange = viewModel::setMaxPages,
                    onOwnPostsOnlyChange = viewModel::setOwnPostsOnly,
                    onSkipExistingChange = viewModel::setSkipExisting
                )
            }
        }
    }
}
