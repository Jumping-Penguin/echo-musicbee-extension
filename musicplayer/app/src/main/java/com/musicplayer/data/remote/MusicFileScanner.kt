package com.musicplayer.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class ScanResult(
    val totalFiles: Int,
    val musicFiles: List<SmbFileInfo>,
    val errors: List<String> = emptyList()
)

@Singleton
class MusicFileScanner @Inject constructor(
    private val smbClient: SmbClient
) {
    private companion object {
        const val TAG = "MusicFileScanner"
        val MUSIC_EXTENSIONS = setOf("mp3", "flac", "m4a", "ogg", "opus", "wav", "wv", "ape")
    }

    suspend fun scanLibrary(
        progressCallback: ((Int, String) -> Unit)? = null
    ): Result<ScanResult> = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Starting library scan")
            val musicFiles = mutableListOf<SmbFileInfo>()
            val errors = mutableListOf<String>()
            var totalFiles = 0

            scanDirectoryRecursive(
                path = "",
                musicFiles = musicFiles,
                errors = errors,
                totalFiles = { totalFiles++ },
                progressCallback = progressCallback
            )

            Log.d(TAG, "Scan complete: found ${musicFiles.size} music files out of $totalFiles total files")
            Result.success(
                ScanResult(
                    totalFiles = totalFiles,
                    musicFiles = musicFiles,
                    errors = errors
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Library scan failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun scanDirectoryRecursive(
        path: String,
        musicFiles: MutableList<SmbFileInfo>,
        errors: MutableList<String>,
        totalFiles: () -> Unit,
        progressCallback: ((Int, String) -> Unit)?
    ) {
        try {
            val result = smbClient.listDirectory(path)
            
            result.onSuccess { files ->
                for (file in files) {
                    try {
                        if (file.isDirectory) {
                            // Recursively scan subdirectories
                            progressCallback?.invoke(musicFiles.size, "Scanning ${file.name}...")
                            scanDirectoryRecursive(
                                path = file.path,
                                musicFiles = musicFiles,
                                errors = errors,
                                totalFiles = totalFiles,
                                progressCallback = progressCallback
                            )
                        } else {
                            totalFiles()
                            if (file.isMusicFile()) {
                                musicFiles.add(file)
                                progressCallback?.invoke(musicFiles.size, "Found: ${file.name}")
                                Log.d(TAG, "Found music file: ${file.path}")
                            }
                        }
                    } catch (e: Exception) {
                        val errorMsg = "Error scanning ${file.path}: ${e.message}"
                        Log.w(TAG, errorMsg)
                        errors.add(errorMsg)
                    }
                }
            }.onFailure { error ->
                val errorMsg = "Failed to list directory $path: ${error.message}"
                Log.w(TAG, errorMsg)
                errors.add(errorMsg)
            }
        } catch (e: Exception) {
            val errorMsg = "Exception scanning $path: ${e.message}"
            Log.w(TAG, errorMsg)
            errors.add(errorMsg)
        }
    }

    suspend fun findMusicFilesInPath(
        path: String
    ): Result<List<SmbFileInfo>> = withContext(Dispatchers.IO) {
        try {
            val result = smbClient.listDirectory(path)
            
            result.mapCatching { files ->
                files.filter { it.isMusicFile() }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to find music files in $path: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun browsePath(
        path: String
    ): Result<List<SmbFileInfo>> = withContext(Dispatchers.IO) {
        try {
            smbClient.listDirectory(path)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to browse $path: ${e.message}", e)
            Result.failure(e)
        }
    }
}

