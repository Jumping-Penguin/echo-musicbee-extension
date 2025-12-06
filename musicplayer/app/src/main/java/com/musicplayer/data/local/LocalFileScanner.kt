package com.musicplayer.data.local

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Info about a local music file
 */
data class LocalFileInfo(
    val name: String,
    val path: String,           // Full path or URI string
    val uri: Uri?,              // Content URI (for SAF files)
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val extension: String
) {
    fun isMusicFile(): Boolean {
        return extension.lowercase() in MUSIC_EXTENSIONS
    }
    
    companion object {
        val MUSIC_EXTENSIONS = setOf("mp3", "flac", "m4a", "ogg", "opus", "wav", "wv", "ape", "aac")
    }
}

/**
 * Result of a local scan operation
 */
data class LocalScanResult(
    val totalFiles: Int,
    val musicFiles: List<LocalFileInfo>,
    val errors: List<String> = emptyList()
)

/**
 * Scans local device storage for music files.
 * Supports both direct file paths and SAF (Storage Access Framework) URIs.
 */
@Singleton
class LocalFileScanner @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "LocalFileScanner"
        val MUSIC_EXTENSIONS = setOf("mp3", "flac", "m4a", "ogg", "opus", "wav", "wv", "ape", "aac")
    }
    
    /**
     * Scan a directory tree selected via SAF (Storage Access Framework)
     * @param treeUri The URI returned from Intent.ACTION_OPEN_DOCUMENT_TREE
     */
    suspend fun scanSafDirectory(
        treeUri: Uri,
        progressCallback: ((Int, String) -> Unit)? = null
    ): Result<LocalScanResult> = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Starting SAF scan for: $treeUri")
            val musicFiles = mutableListOf<LocalFileInfo>()
            val errors = mutableListOf<String>()
            var totalFiles = 0
            
            val documentFile = DocumentFile.fromTreeUri(context, treeUri)
            if (documentFile == null || !documentFile.exists()) {
                return@withContext Result.failure(Exception("Cannot access directory"))
            }
            
            scanDocumentFileRecursive(
                documentFile = documentFile,
                musicFiles = musicFiles,
                errors = errors,
                totalFiles = { totalFiles++ },
                progressCallback = progressCallback
            )
            
            Log.d(TAG, "SAF scan complete: found ${musicFiles.size} music files out of $totalFiles total")
            Result.success(
                LocalScanResult(
                    totalFiles = totalFiles,
                    musicFiles = musicFiles,
                    errors = errors
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "SAF scan failed: ${e.message}", e)
            Result.failure(e)
        }
    }
    
    /**
     * Recursively scan a DocumentFile directory
     */
    private fun scanDocumentFileRecursive(
        documentFile: DocumentFile,
        musicFiles: MutableList<LocalFileInfo>,
        errors: MutableList<String>,
        totalFiles: () -> Unit,
        progressCallback: ((Int, String) -> Unit)?
    ) {
        try {
            val files = documentFile.listFiles()
            
            for (file in files) {
                try {
                    if (file.isDirectory) {
                        progressCallback?.invoke(musicFiles.size, "Scanning ${file.name}...")
                        scanDocumentFileRecursive(
                            documentFile = file,
                            musicFiles = musicFiles,
                            errors = errors,
                            totalFiles = totalFiles,
                            progressCallback = progressCallback
                        )
                    } else {
                        totalFiles()
                        val name = file.name ?: continue
                        val extension = name.substringAfterLast('.', "").lowercase()
                        
                        if (extension in MUSIC_EXTENSIONS) {
                            val fileInfo = LocalFileInfo(
                                name = name,
                                path = file.uri.toString(),
                                uri = file.uri,
                                isDirectory = false,
                                size = file.length(),
                                lastModified = file.lastModified(),
                                extension = extension
                            )
                            musicFiles.add(fileInfo)
                            progressCallback?.invoke(musicFiles.size, "Found: $name")
                            Log.d(TAG, "Found music file: ${file.uri}")
                        }
                    }
                } catch (e: Exception) {
                    val errorMsg = "Error scanning ${file.name}: ${e.message}"
                    Log.w(TAG, errorMsg)
                    errors.add(errorMsg)
                }
            }
        } catch (e: Exception) {
            val errorMsg = "Exception scanning directory: ${e.message}"
            Log.w(TAG, errorMsg)
            errors.add(errorMsg)
        }
    }
    
    /**
     * Scan a regular file system directory (for paths with direct access)
     */
    suspend fun scanDirectory(
        directoryPath: String,
        progressCallback: ((Int, String) -> Unit)? = null
    ): Result<LocalScanResult> = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Starting directory scan for: $directoryPath")
            val musicFiles = mutableListOf<LocalFileInfo>()
            val errors = mutableListOf<String>()
            var totalFiles = 0
            
            val directory = File(directoryPath)
            if (!directory.exists() || !directory.isDirectory) {
                return@withContext Result.failure(Exception("Directory does not exist: $directoryPath"))
            }
            
            scanFileRecursive(
                directory = directory,
                musicFiles = musicFiles,
                errors = errors,
                totalFiles = { totalFiles++ },
                progressCallback = progressCallback
            )
            
            Log.d(TAG, "Directory scan complete: found ${musicFiles.size} music files out of $totalFiles total")
            Result.success(
                LocalScanResult(
                    totalFiles = totalFiles,
                    musicFiles = musicFiles,
                    errors = errors
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Directory scan failed: ${e.message}", e)
            Result.failure(e)
        }
    }
    
    /**
     * Recursively scan a File directory
     */
    private fun scanFileRecursive(
        directory: File,
        musicFiles: MutableList<LocalFileInfo>,
        errors: MutableList<String>,
        totalFiles: () -> Unit,
        progressCallback: ((Int, String) -> Unit)?
    ) {
        try {
            val files = directory.listFiles() ?: return
            
            for (file in files) {
                try {
                    if (file.isDirectory) {
                        progressCallback?.invoke(musicFiles.size, "Scanning ${file.name}...")
                        scanFileRecursive(
                            directory = file,
                            musicFiles = musicFiles,
                            errors = errors,
                            totalFiles = totalFiles,
                            progressCallback = progressCallback
                        )
                    } else {
                        totalFiles()
                        val name = file.name
                        val extension = name.substringAfterLast('.', "").lowercase()
                        
                        if (extension in MUSIC_EXTENSIONS) {
                            val fileInfo = LocalFileInfo(
                                name = name,
                                path = file.absolutePath,
                                uri = Uri.fromFile(file),
                                isDirectory = false,
                                size = file.length(),
                                lastModified = file.lastModified(),
                                extension = extension
                            )
                            musicFiles.add(fileInfo)
                            progressCallback?.invoke(musicFiles.size, "Found: $name")
                            Log.d(TAG, "Found music file: ${file.absolutePath}")
                        }
                    }
                } catch (e: Exception) {
                    val errorMsg = "Error scanning ${file.name}: ${e.message}"
                    Log.w(TAG, errorMsg)
                    errors.add(errorMsg)
                }
            }
        } catch (e: Exception) {
            val errorMsg = "Exception scanning ${directory.absolutePath}: ${e.message}"
            Log.w(TAG, errorMsg)
            errors.add(errorMsg)
        }
    }
    
    /**
     * Get file info for a local file from its URI
     */
    fun getFileInfo(uri: Uri): LocalFileInfo? {
        return try {
            val documentFile = DocumentFile.fromSingleUri(context, uri) ?: return null
            val name = documentFile.name ?: return null
            
            LocalFileInfo(
                name = name,
                path = uri.toString(),
                uri = uri,
                isDirectory = documentFile.isDirectory,
                size = documentFile.length(),
                lastModified = documentFile.lastModified(),
                extension = name.substringAfterLast('.', "").lowercase()
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get file info for $uri: ${e.message}")
            null
        }
    }
    
    /**
     * Open input stream for a local file URI
     */
    fun openInputStream(uri: Uri) = context.contentResolver.openInputStream(uri)
}

