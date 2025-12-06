package com.musicplayer.presentation.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.musicplayer.data.repository.MusicRepository
import com.musicplayer.domain.model.Track
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val musicRepository: MusicRepository
) : ViewModel() {

    private val _tracks = MutableStateFlow<List<Track>>(emptyList())
    val tracks: StateFlow<List<Track>> = _tracks.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    companion object {
        private const val TAG = "LibraryViewModel"
        private const val PREFS_NAME = "local_folders"
        private const val KEY_FOLDER_URIS = "folder_uris"
    }

    init {
        loadTracks()
    }

    private fun loadTracks() {
        viewModelScope.launch {
            musicRepository.getAllTracks().collect { trackList ->
                Log.d(TAG, "Loaded ${trackList.size} tracks from database")
                _tracks.value = trackList
            }
        }
    }
    
    /**
     * Get saved local folder URIs
     */
    private fun getSavedLocalFolders(): List<Uri> {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val urisString = prefs.getString(KEY_FOLDER_URIS, "") ?: ""
            
            if (urisString.isNotBlank()) {
                urisString.split("|").mapNotNull { uriString ->
                    try {
                        Uri.parse(uriString)
                    } catch (e: Exception) {
                        null
                    }
                }
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get saved folders: ${e.message}")
            emptyList()
        }
    }

    fun scanLibrary(progressCallback: ((Int, String) -> Unit)? = null) {
        Log.d(TAG, "Starting library scan")
        viewModelScope.launch {
            try {
                _isLoading.value = true
                _errorMessage.value = null
                
                var totalTracks = 0
                var hadSuccess = false
                var lastError: String? = null
                
                // Try SMB scan first
                val smbResult = musicRepository.scanLibrary { count, status ->
                    Log.d(TAG, "SMB scan progress: $count - $status")
                    progressCallback?.invoke(count, status)
                }
                
                smbResult.onSuccess { count ->
                    Log.d(TAG, "SMB scan completed: $count tracks")
                    totalTracks += count
                    hadSuccess = true
                }.onFailure { error ->
                    Log.w(TAG, "SMB scan failed: ${error.message}")
                    lastError = error.message
                }
                
                // Also scan local folders if any
                val localFolders = getSavedLocalFolders()
                if (localFolders.isNotEmpty()) {
                    Log.d(TAG, "Scanning ${localFolders.size} local folders")
                    progressCallback?.invoke(totalTracks, "Scanning local folders...")
                    
                    val localResult = musicRepository.scanLocalFolders(localFolders) { count, status ->
                        Log.d(TAG, "Local scan progress: $count - $status")
                        progressCallback?.invoke(totalTracks + count, status)
                    }
                    
                    localResult.onSuccess { count ->
                        Log.d(TAG, "Local scan completed: $count tracks")
                        totalTracks += count
                        hadSuccess = true
                    }.onFailure { error ->
                        Log.w(TAG, "Local scan failed: ${error.message}")
                        if (lastError == null) lastError = error.message
                    }
                }
                
                if (hadSuccess) {
                    _errorMessage.value = "Scan complete! Found $totalTracks tracks"
                } else {
                    _errorMessage.value = "Scan failed: ${lastError ?: "Unknown error"}"
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "Scan exception: ${e.message}", e)
                _errorMessage.value = "Error: ${e.message}"
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun refreshTrack(trackId: String) {
        viewModelScope.launch {
            musicRepository.refreshTrack(trackId)
        }
    }

    fun searchTracks(query: String) {
        viewModelScope.launch {
            musicRepository.searchTracks(query).collect { results ->
                _tracks.value = results
            }
        }
    }
}
