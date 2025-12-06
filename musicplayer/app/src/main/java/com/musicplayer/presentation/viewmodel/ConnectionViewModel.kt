package com.musicplayer.presentation.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.musicplayer.data.local.LocalFileScanner
import com.musicplayer.data.local.SettingsRepository
import com.musicplayer.data.remote.SmbClient
import com.musicplayer.data.remote.SmbConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LocalFolder(
    val uri: Uri,
    val displayName: String,
    val trackCount: Int = 0
)

data class ConnectionUiState(
    val serverAddress: String = "",
    val shareName: String = "",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val isLoading: Boolean = false,
    val isConnected: Boolean = false,
    val errorMessage: String? = null,
    val testResult: TestResult? = null,
    val availableShares: List<String> = emptyList(),
    val showSharePicker: Boolean = false,
    // Local folder support
    val localFolders: List<LocalFolder> = emptyList(),
    val isLocalMode: Boolean = false,
    val isScanningLocal: Boolean = false,
    val localScanProgress: String = ""
)

enum class TestResult {
    SUCCESS,
    FAILED
}

enum class SourceMode {
    SMB,
    LOCAL,
    BOTH
}

@HiltViewModel
class ConnectionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val smbClient: SmbClient,
    private val localFileScanner: LocalFileScanner
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConnectionUiState())
    val uiState: StateFlow<ConnectionUiState> = _uiState.asStateFlow()
    
    companion object {
        private const val TAG = "ConnectionViewModel"
        private const val PREFS_NAME = "local_folders"
        private const val KEY_FOLDER_URIS = "folder_uris"
    }

    init {
        loadSavedConfig()
        loadSavedLocalFolders()
    }

    private fun loadSavedConfig() {
        viewModelScope.launch {
            val config = settingsRepository.getSmbConfig()
            if (config != null) {
                _uiState.value = _uiState.value.copy(
                    serverAddress = config.serverAddress,
                    shareName = config.shareName,
                    username = config.username,
                    password = config.password,
                    domain = config.domain
                )
                
                // Check if we're still connected
                val connected = smbClient.isConnected()
                _uiState.value = _uiState.value.copy(isConnected = connected)
            }
        }
    }
    
    private fun loadSavedLocalFolders() {
        viewModelScope.launch {
            try {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val urisString = prefs.getString(KEY_FOLDER_URIS, "") ?: ""
                
                if (urisString.isNotBlank()) {
                    val folders = urisString.split("|").mapNotNull { uriString ->
                        try {
                            val uri = Uri.parse(uriString)
                            val displayName = getDisplayNameFromUri(uri)
                            LocalFolder(uri = uri, displayName = displayName)
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to parse saved folder URI: $uriString")
                            null
                        }
                    }
                    
                    if (folders.isNotEmpty()) {
                        _uiState.value = _uiState.value.copy(
                            localFolders = folders,
                            isLocalMode = true
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load saved folders: ${e.message}")
            }
        }
    }
    
    private fun saveLocalFolders() {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val urisString = _uiState.value.localFolders.joinToString("|") { it.uri.toString() }
            prefs.edit().putString(KEY_FOLDER_URIS, urisString).apply()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save folders: ${e.message}")
        }
    }
    
    /**
     * Add a local folder from SAF folder picker
     */
    fun addLocalFolder(uri: Uri) {
        viewModelScope.launch {
            try {
                // Take persistent permission
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
                
                val displayName = getDisplayNameFromUri(uri)
                val folder = LocalFolder(uri = uri, displayName = displayName)
                
                // Check if already added
                if (_uiState.value.localFolders.any { it.uri == uri }) {
                    _uiState.value = _uiState.value.copy(
                        errorMessage = "Folder already added"
                    )
                    return@launch
                }
                
                val updatedFolders = _uiState.value.localFolders + folder
                _uiState.value = _uiState.value.copy(
                    localFolders = updatedFolders,
                    isLocalMode = true,
                    errorMessage = null
                )
                
                saveLocalFolders()
                
                Log.d(TAG, "Added local folder: $displayName")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to add folder: ${e.message}")
                _uiState.value = _uiState.value.copy(
                    errorMessage = "Failed to add folder: ${e.message}"
                )
            }
        }
    }
    
    /**
     * Remove a local folder
     */
    fun removeLocalFolder(folder: LocalFolder) {
        val updatedFolders = _uiState.value.localFolders.filter { it.uri != folder.uri }
        _uiState.value = _uiState.value.copy(
            localFolders = updatedFolders,
            isLocalMode = updatedFolders.isNotEmpty()
        )
        saveLocalFolders()
    }
    
    /**
     * Scan all local folders for music files
     */
    fun scanLocalFolders(progressCallback: ((Int, String) -> Unit)? = null) {
        viewModelScope.launch {
            try {
                _uiState.value = _uiState.value.copy(
                    isScanningLocal = true,
                    localScanProgress = "Starting scan..."
                )
                
                var totalTracks = 0
                val updatedFolders = mutableListOf<LocalFolder>()
                
                for (folder in _uiState.value.localFolders) {
                    _uiState.value = _uiState.value.copy(
                        localScanProgress = "Scanning ${folder.displayName}..."
                    )
                    
                    val result = localFileScanner.scanSafDirectory(folder.uri) { count, status ->
                        progressCallback?.invoke(count, status)
                        _uiState.value = _uiState.value.copy(
                            localScanProgress = "$status ($count files)"
                        )
                    }
                    
                    result.onSuccess { scanResult ->
                        updatedFolders.add(folder.copy(trackCount = scanResult.musicFiles.size))
                        totalTracks += scanResult.musicFiles.size
                    }.onFailure { error ->
                        Log.w(TAG, "Failed to scan ${folder.displayName}: ${error.message}")
                        updatedFolders.add(folder)
                    }
                }
                
                _uiState.value = _uiState.value.copy(
                    isScanningLocal = false,
                    localFolders = updatedFolders,
                    localScanProgress = "Found $totalTracks tracks"
                )
                
            } catch (e: Exception) {
                Log.e(TAG, "Scan failed: ${e.message}")
                _uiState.value = _uiState.value.copy(
                    isScanningLocal = false,
                    errorMessage = "Scan failed: ${e.message}"
                )
            }
        }
    }
    
    private fun getDisplayNameFromUri(uri: Uri): String {
        return try {
            // Get the last segment of the URI path
            val path = uri.lastPathSegment ?: uri.path ?: "Unknown"
            // Clean up common prefixes
            path.replace("primary:", "")
                .replace("tree/", "")
                .substringAfterLast('/')
                .substringAfterLast(':')
                .ifBlank { "Music Folder" }
        } catch (e: Exception) {
            "Music Folder"
        }
    }

    fun updateServerAddress(address: String) {
        _uiState.value = _uiState.value.copy(
            serverAddress = address,
            testResult = null,
            errorMessage = null
        )
    }

    fun updateShareName(name: String) {
        _uiState.value = _uiState.value.copy(
            shareName = name,
            testResult = null,
            errorMessage = null
        )
    }

    fun updateUsername(username: String) {
        _uiState.value = _uiState.value.copy(
            username = username,
            testResult = null,
            errorMessage = null
        )
    }

    fun updatePassword(password: String) {
        _uiState.value = _uiState.value.copy(
            password = password,
            testResult = null,
            errorMessage = null
        )
    }

    fun updateDomain(domain: String) {
        _uiState.value = _uiState.value.copy(
            domain = domain,
            testResult = null,
            errorMessage = null
        )
    }

    fun testConnection() {
        val state = _uiState.value
        if (state.serverAddress.isBlank()) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Please enter server address"
            )
            return
        }
        
        if (state.username.isBlank()) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Please enter username"
            )
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                errorMessage = null,
                testResult = null,
                availableShares = emptyList()
            )

            // First test connection
            val config = SmbConfig(
                serverAddress = state.serverAddress.trim(),
                shareName = "IPC$", // Special share for testing
                username = state.username.trim(),
                password = state.password,
                domain = state.domain.trim()
            )
            
            val testResult = smbClient.testConnection(config)
            
            if (testResult.isSuccess) {
                // Connection works! Now list available shares
                smbClient.listShares(
                    serverAddress = state.serverAddress.trim(),
                    username = state.username.trim(),
                    password = state.password,
                    domain = state.domain.trim()
                ).onSuccess { shares ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        testResult = TestResult.SUCCESS,
                        availableShares = shares,
                        showSharePicker = shares.isNotEmpty(),
                        errorMessage = if (shares.isEmpty()) "No shares found on server" else null
                    )
                }.onFailure { error ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        testResult = TestResult.FAILED,
                        errorMessage = "Connected but couldn't list shares: ${error.message}"
                    )
                }
            } else {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    testResult = TestResult.FAILED,
                    errorMessage = testResult.exceptionOrNull()?.message ?: "Connection failed"
                )
            }
        }
    }
    
    fun selectShare(shareName: String) {
        _uiState.value = _uiState.value.copy(
            shareName = shareName,
            showSharePicker = false
        )
    }

    fun saveAndConnect() {
        val state = _uiState.value
        if (state.serverAddress.isBlank() || state.shareName.isBlank()) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Please test connection and select a share first"
            )
            return
        }
        
        val config = getCurrentConfig()

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                errorMessage = null
            )

            // Save configuration
            settingsRepository.saveSmbConfig(config)

            // Connect
            smbClient.connect(config)
                .onSuccess {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isConnected = true,
                        errorMessage = null
                    )
                }
                .onFailure { error ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isConnected = false,
                        errorMessage = error.message ?: "Connection failed"
                    )
                }
        }
    }

    fun disconnect() {
        smbClient.disconnect()
        _uiState.value = _uiState.value.copy(
            isConnected = false
        )
    }
    
    /**
     * Check if we have any source configured (SMB or local)
     */
    fun hasConfiguredSource(): Boolean {
        val state = _uiState.value
        return state.isConnected || state.localFolders.isNotEmpty()
    }
    
    /**
     * Proceed with local folders only (skip SMB)
     */
    fun proceedWithLocalOnly() {
        if (_uiState.value.localFolders.isNotEmpty()) {
            _uiState.value = _uiState.value.copy(
                isLocalMode = true
            )
        }
    }

    private fun getCurrentConfig(): SmbConfig {
        val state = _uiState.value
        return SmbConfig(
            serverAddress = state.serverAddress.trim(),
            shareName = state.shareName.trim(),
            username = state.username.trim(),
            password = state.password,
            domain = state.domain.trim()
        )
    }
}
