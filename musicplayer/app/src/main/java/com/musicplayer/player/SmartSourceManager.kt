package com.musicplayer.player

import android.content.Context
import android.net.Uri
import android.util.Log
import com.musicplayer.data.remote.SmbClient
import com.musicplayer.data.repository.CacheManager
import com.musicplayer.domain.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class SourceType {
    CACHE,      // Play from local cache
    LOCAL,      // Play from local device storage
    SMB,        // Stream from SMB
    UNAVAILABLE // None available
}

data class TrackSource(
    val type: SourceType,
    val path: String,
    val uri: Uri? = null  // For local files accessed via ContentResolver
)

/**
 * Intelligently selects the best source for playing a track:
 * 1. If cached locally -> use cache
 * 2. If local file -> use local storage
 * 3. If SMB available -> stream from SMB
 * 4. Otherwise -> unavailable
 */
@Singleton
class SmartSourceManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cacheManager: CacheManager,
    private val smbClient: SmbClient
) {

    companion object {
        private const val TAG = "SmartSourceManager"
    }

    /**
     * Determine the best source for a track
     */
    suspend fun getTrackSource(track: Track): TrackSource {
        Log.d(TAG, "Getting source for track: ${track.title}, path: ${track.path}")
        
        // Priority 1: Check if cached locally
        val cachedPath = cacheManager.getCachedFilePath(track.id)
        if (cachedPath != null) {
            Log.d(TAG, "Found cached source: $cachedPath")
            
            // Update last accessed time for cache management
            cacheManager.updateLastAccessed(track.id)
            
            return TrackSource(
                type = SourceType.CACHE,
                path = cachedPath,
                uri = Uri.fromFile(File(cachedPath))
            )
        }

        // Priority 2: Check if this is a local file
        val isLocal = isLocalPath(track.path)
        Log.d(TAG, "Is local path: $isLocal")
        
        if (isLocal) {
            val localSource = getLocalSource(track)
            if (localSource != null) {
                Log.d(TAG, "Using local source")
                return localSource
            }
        }

        // Priority 3: Check if SMB is available (for SMB paths)
        val smbConnected = smbClient.isConnected()
        Log.d(TAG, "SMB connected: $smbConnected")
        
        if (!isLocal && smbConnected) {
            Log.d(TAG, "Using SMB stream, path: ${track.path}")
            return TrackSource(
                type = SourceType.SMB,
                path = track.path
            )
        }

        // None available
        Log.w(TAG, "Track unavailable! isLocal=$isLocal, smbConnected=$smbConnected")
        return TrackSource(
            type = SourceType.UNAVAILABLE,
            path = ""
        )
    }
    
    /**
     * Check if a path refers to a local file
     */
    fun isLocalPath(path: String): Boolean {
        return path.startsWith("/") ||           // Absolute file path
               path.startsWith("file://") ||     // File URI
               path.startsWith("content://")     // Content URI (SAF)
    }
    
    /**
     * Get source info for a local file
     */
    private fun getLocalSource(track: Track): TrackSource? {
        return try {
            val path = track.path
            
            when {
                // Content URI (SAF)
                path.startsWith("content://") -> {
                    val uri = Uri.parse(path)
                    // Verify the file is accessible
                    context.contentResolver.openInputStream(uri)?.close()
                    TrackSource(
                        type = SourceType.LOCAL,
                        path = path,
                        uri = uri
                    )
                }
                
                // File URI
                path.startsWith("file://") -> {
                    val uri = Uri.parse(path)
                    val file = File(uri.path ?: return null)
                    if (file.exists() && file.canRead()) {
                        TrackSource(
                            type = SourceType.LOCAL,
                            path = file.absolutePath,
                            uri = uri
                        )
                    } else null
                }
                
                // Absolute file path
                path.startsWith("/") -> {
                    val file = File(path)
                    if (file.exists() && file.canRead()) {
                        TrackSource(
                            type = SourceType.LOCAL,
                            path = path,
                            uri = Uri.fromFile(file)
                        )
                    } else null
                }
                
                else -> null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to access local file: ${track.path}", e)
            null
        }
    }

    /**
     * Check if a track is available for playback
     */
    suspend fun isTrackAvailable(track: Track): Boolean {
        return getTrackSource(track).type != SourceType.UNAVAILABLE
    }

    /**
     * Get available tracks from a list
     */
    suspend fun filterAvailableTracks(tracks: List<Track>): List<Track> {
        return tracks.filter { isTrackAvailable(it) }
    }

    /**
     * Check if SMB is currently reachable
     */
    suspend fun isSmbAvailable(): Boolean {
        return smbClient.isConnected()
    }

    /**
     * Check if device is in offline mode (no SMB)
     */
    suspend fun isOfflineMode(): Boolean {
        return !isSmbAvailable()
    }
    
    /**
     * Get the playback URI for a track source
     */
    fun getPlaybackUri(source: TrackSource): Uri? {
        return when (source.type) {
            SourceType.CACHE -> source.uri ?: Uri.fromFile(File(source.path))
            SourceType.LOCAL -> source.uri ?: Uri.parse(source.path)
            SourceType.SMB -> Uri.parse("smb://${source.path}")
            SourceType.UNAVAILABLE -> null
        }
    }
}
