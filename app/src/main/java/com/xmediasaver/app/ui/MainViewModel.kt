package com.xmediasaver.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xmediasaver.app.XMediaApp
import com.xmediasaver.app.data.AppSettings
import com.xmediasaver.app.data.DownloadEngine
import com.xmediasaver.app.data.DownloadState
import com.xmediasaver.app.data.DownloadStatus
import com.xmediasaver.app.data.DownloadTaskItem
import com.xmediasaver.app.data.MediaItem
import com.xmediasaver.app.data.MediaKind
import com.xmediasaver.app.data.ScanMode
import com.xmediasaver.app.data.ScanState
import com.xmediasaver.app.data.SettingsStore
import com.xmediasaver.app.data.XApiClient
import com.xmediasaver.app.data.XUrlParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as XMediaApp
    private val settingsStore = SettingsStore(application)
    private val apiClient = XApiClient(app.httpClient, settingsStore)
    private val downloadEngine = DownloadEngine(application, app.httpClient)

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _scanState = MutableStateFlow(ScanState())
    val scanState: StateFlow<ScanState> = _scanState.asStateFlow()

    private val _downloadState = MutableStateFlow(DownloadState())
    val downloadState: StateFlow<DownloadState> = _downloadState.asStateFlow()

    private val _settings = MutableStateFlow(settingsStore.snapshot())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _selectedFiles = MutableStateFlow<Set<String>>(emptySet())
    val selectedFiles: StateFlow<Set<String>> = _selectedFiles.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _cookieStatusMessage = MutableStateFlow<String?>(null)
    val cookieStatusMessage: StateFlow<String?> = _cookieStatusMessage.asStateFlow()

    private val _verifyingCookie = MutableStateFlow(false)
    val verifyingCookie: StateFlow<Boolean> = _verifyingCookie.asStateFlow()

    private var scanJob: Job? = null
    private var downloadJob: Job? = null

    fun setUrlInput(value: String) {
        _urlInput.value = value
    }

    fun handleSharedText(shared: String) {
        val extracted = XUrlParser.extractFromSharedText(shared)
        if (extracted.isNotBlank()) {
            _urlInput.value = extracted
            _statusBanner.value = "Link loaded from Share."
        }
    }

    fun setScanMode(mode: ScanMode) {
        _scanState.update { it.copy(mode = mode) }
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun toggleSelection(fileName: String) {
        _selectedFiles.update { current ->
            if (fileName in current) current - fileName else current + fileName
        }
    }

    fun selectAllVisible(items: List<MediaItem>) {
        _selectedFiles.value = items.map { it.fileName }.toSet()
    }

    fun clearSelection() {
        _selectedFiles.value = emptySet()
    }

    fun startScan() {
        val parsed = XUrlParser.parse(_urlInput.value)
        if (parsed == null) {
            _scanState.update {
                it.copy(error = "Enter a valid x.com profile, @handle, or post link.")
            }
            return
        }
        if (!settingsStore.authToken.isNotBlank()) {
            _scanState.update {
                it.copy(error = "Save your login cookie (auth_token) in Settings first.")
            }
            return
        }
        if (_scanState.value.running || _downloadState.value.running) {
            _statusBanner.value = "Wait for the current task to finish or tap Stop."
            return
        }

        val mode = _scanState.value.mode
        _selectedFiles.value = emptySet()
        _scanState.value = ScanState(
            running = true,
            targetUser = parsed.username,
            mode = mode,
            note = "Starting scan…"
        )

        scanJob = viewModelScope.launch {
            try {
                apiClient.scanTarget(
                    target = parsed,
                    mode = mode,
                    ownPostsOnly = settingsStore.ownPostsOnly,
                    maxPages = settingsStore.maxPages,
                    onProgress = { note, skippedDelta ->
                        _scanState.update { state ->
                            state.copy(
                                note = note,
                                skipped = state.skipped + skippedDelta
                            )
                        }
                    },
                    onItemFound = { item ->
                        _scanState.update { state ->
                            state.copy(items = state.items + item)
                        }
                    }
                )
                _scanState.update { state ->
                    state.copy(
                        running = false,
                        finished = true,
                        note = "",
                        error = if (state.items.isEmpty()) {
                            "No media found. Check the link, mode filter, or cookie."
                        } else ""
                    )
                }
            } catch (_: CancellationException) {
                _scanState.update { state ->
                    state.copy(running = false, note = "Scan stopped.")
                }
            } catch (e: Exception) {
                _scanState.update { state ->
                    state.copy(
                        running = false,
                        note = "",
                        error = e.message ?: "Scan failed."
                    )
                }
            }
        }
    }

    fun stopAll() {
        scanJob?.cancel()
        downloadJob?.cancel()
        _scanState.update { it.copy(running = false, note = "Stopped.") }
        _downloadState.update { it.copy(running = false) }
        _statusBanner.value = "Stopped."
    }

    fun downloadByKind(kind: MediaKind) {
        val items = _scanState.value.items.filter { it.kind == kind }
        startDownload(items)
    }

    fun downloadSelected() {
        val selected = _selectedFiles.value
        val items = _scanState.value.items.filter { it.fileName in selected }
        startDownload(items)
        _selectedFiles.value = emptySet()
    }

    fun downloadSingle(item: MediaItem) {
        startDownload(listOf(item))
    }

    fun retryFailed() {
        val failedItems = _downloadState.value.tasks
            .filter { it.status == DownloadStatus.FAILED }
            .map { it.media }
        if (failedItems.isNotEmpty()) {
            startDownload(failedItems)
        }
    }

    private fun startDownload(items: List<MediaItem>) {
        if (items.isEmpty()) {
            _statusBanner.value = "No matching media to download."
            return
        }
        if (_downloadState.value.running) {
            _statusBanner.value = "A download is already running."
            return
        }

        val owner = _scanState.value.targetUser.ifBlank {
            items.firstOrNull()?.owner ?: "x"
        }
        val initialTasks = items.map { DownloadTaskItem(media = it) }
        val folderLabel = "Downloads/XMedia/$owner"

        _downloadState.value = DownloadState(
            running = true,
            folder = folderLabel,
            total = items.size,
            tasks = initialTasks,
            completedHistory = _downloadState.value.completedHistory
        )
        _statusBanner.value = "Downloading ${items.size} file${if (items.size == 1) "" else "s"}…"

        downloadJob = viewModelScope.launch {
            try {
                downloadEngine.downloadBatch(
                    items = items,
                    ownerFolder = owner,
                    workers = settingsStore.workers,
                    skipExisting = settingsStore.skipExisting,
                    onTaskUpdated = { index, updatedTask ->
                        _downloadState.update { current ->
                            val newTasks = current.tasks.toMutableList()
                            if (index in newTasks.indices) {
                                newTasks[index] = updatedTask
                            }
                            val done = newTasks.count { it.status == DownloadStatus.COMPLETED }
                            val skipped = newTasks.count { it.status == DownloadStatus.SKIPPED }
                            val failed = newTasks.count { it.status == DownloadStatus.FAILED }
                            current.copy(
                                done = done,
                                skipped = skipped,
                                failed = failed,
                                tasks = newTasks
                            )
                        }
                    }
                )
                _downloadState.update { current ->
                    val summary = "$owner • ${current.done} saved" +
                        (if (current.skipped > 0) ", ${current.skipped} skipped" else "") +
                        (if (current.failed > 0) ", ${current.failed} failed" else "")
                    current.copy(
                        running = false,
                        completedHistory = (listOf(summary) + current.completedHistory).take(15)
                    )
                }
                val finalState = _downloadState.value
                _statusBanner.value =
                    "Finished: ${finalState.done} saved, ${finalState.skipped} skipped, ${finalState.failed} failed."
            } catch (_: CancellationException) {
                _downloadState.update { it.copy(running = false) }
            } catch (e: Exception) {
                _downloadState.update { it.copy(running = false) }
                _statusBanner.value = e.message ?: "Download error."
            }
        }
    }

    // Settings actions
    fun saveAuthToken(token: String) {
        val clean = token.trim()
        if (!settingsStore.isValidAuthToken(clean)) {
            _cookieStatusMessage.value =
                "That doesn't look like an auth_token value (expected 20–100 hex characters)."
            return
        }
        settingsStore.authToken = clean
        settingsStore.cachedCt0 = ""
        _settings.value = settingsStore.snapshot()
        _cookieStatusMessage.value = "auth_token saved securely."
    }

    fun verifyAuthToken() {
        viewModelScope.launch {
            _verifyingCookie.value = true
            _cookieStatusMessage.value = "Testing connection to x.com…"
            val result = apiClient.verifyCookie()
            _verifyingCookie.value = false
            _cookieStatusMessage.value = result.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Verification failed." }
            )
        }
    }

    fun clearAuthToken() {
        settingsStore.clearAuth()
        _settings.value = settingsStore.snapshot()
        _cookieStatusMessage.value = "Cookie cleared."
    }

    fun saveCt0Override(value: String) {
        settingsStore.ct0Override = value
        _settings.value = settingsStore.snapshot()
    }

    fun setWorkers(value: Int) {
        settingsStore.workers = value
        _settings.value = settingsStore.snapshot()
    }

    fun setMaxPages(value: Int) {
        settingsStore.maxPages = value
        _settings.value = settingsStore.snapshot()
    }

    fun setOwnPostsOnly(value: Boolean) {
        settingsStore.ownPostsOnly = value
        _settings.value = settingsStore.snapshot()
    }

    fun setSkipExisting(value: Boolean) {
        settingsStore.skipExisting = value
        _settings.value = settingsStore.snapshot()
    }
}
