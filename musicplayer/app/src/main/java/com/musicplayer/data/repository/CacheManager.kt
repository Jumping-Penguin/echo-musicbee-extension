package com.musicplayer.data.repository

import android.content.Context
import android.util.Log
import com.musicplayer.data.local.dao.CacheDao
import com.musicplayer.data.local.entity.CacheEntity
import com.musicplayer.data.remote.SmbClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CacheManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cacheDao: CacheDao,
    private val smbClient: SmbClient
) {

    private val cacheDir: File by lazy {
        File(context.getExternalFilesDir(null), "music").apply {
            if (!exists()) mkdirs()
        }
    }

    companion object {
        private const val TAG = "CacheManager"
        private const val DEFAULT_MAX_CACHE_SIZE = 10L * 1024 * 1024 * 1024 // 10 GB
    }

    /**
     * Check if a track is cached locally
     */
    suspend fun isCached(trackId: String): Boolean {
        return cacheDao.getCacheByTrackId(trackId) != null
    }

    /**
     * Get local file path for cached track
     */
    suspend fun getCachedFilePath(trackId: String): String? {
        return cacheDao.getCacheByTrackId(trackId)?.localPath
    }

    /**
     * Download and cache a track from SMB
     */
    suspend fun cacheTrack(
        trackId: String,
        remotePath: String,
        isPinned: Boolean = false,
        progressCallback: ((Long, Long) -> Unit)? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Caching track: $trackId from $remotePath")

            // Check if already cached
            val existing = cacheDao.getCacheByTrackId(trackId)
            if (existing != null) {
                Log.d(TAG, "Track already cached: ${existing.localPath}")
                return@withContext Result.success(existing.localPath)
            }

            // Get file info
            val fileInfoResult = smbClient.getFileInfo(remotePath)
            if (fileInfoResult.isFailure) {
                return@withContext Result.failure(
                    fileInfoResult.exceptionOrNull() ?: Exception("Failed to get file info")
                )
            }
            val fileInfo = fileInfoResult.getOrThrow()

            // Check cache size limit
            val currentSize = cacheDao.getTotalCacheSize() ?: 0
            if (currentSize + fileInfo.size > DEFAULT_MAX_CACHE_SIZE) {
                // Need to cleanup
                cleanupCache(fileInfo.size)
            }

            // Create local file path
            val fileName = "${trackId}.${fileInfo.extension}"
            val localFile = File(cacheDir, fileName)

            // Download from SMB
            val inputStreamResult = smbClient.openInputStream(remotePath)
            if (inputStreamResult.isFailure) {
                return@withContext Result.failure(
                    inputStreamResult.exceptionOrNull() ?: Exception("Failed to open stream")
                )
            }

            var totalBytesRead = 0L
            inputStreamResult.getOrThrow().use { input ->
                FileOutputStream(localFile).use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        totalBytesRead += bytesRead
                        progressCallback?.invoke(totalBytesRead, fileInfo.size)
                    }
                }
            }

            // Save to database
            val cacheEntity = CacheEntity(
                trackId = trackId,
                localPath = localFile.absolutePath,
                fileSize = fileInfo.size,
                isPinned = isPinned,
                lastAccessed = System.currentTimeMillis(),
                downloadDate = System.currentTimeMillis()
            )
            cacheDao.insertCache(cacheEntity)

            Log.d(TAG, "Successfully cached track to: ${localFile.absolutePath}")
            Result.success(localFile.absolutePath)

        } catch (e: Exception) {
            Log.e(TAG, "Failed to cache track", e)
            Result.failure(e)
        }
    }

    /**
     * Pin a track (mark as should not be auto-deleted)
     */
    suspend fun pinTrack(trackId: String) {
        val cache = cacheDao.getCacheByTrackId(trackId) ?: return
        cacheDao.updateCache(cache.copy(isPinned = true))
    }

    /**
     * Unpin a track
     */
    suspend fun unpinTrack(trackId: String) {
        val cache = cacheDao.getCacheByTrackId(trackId) ?: return
        cacheDao.updateCache(cache.copy(isPinned = false))
    }

    /**
     * Update last accessed time
     */
    suspend fun updateLastAccessed(trackId: String) {
        val cache = cacheDao.getCacheByTrackId(trackId) ?: return
        cacheDao.updateCache(cache.copy(lastAccessed = System.currentTimeMillis()))
    }

    /**
     * Delete cached file
     */
    suspend fun deleteCachedTrack(trackId: String): Boolean {
        return try {
            val cache = cacheDao.getCacheByTrackId(trackId) ?: return false
            
            // Delete file
            val file = File(cache.localPath)
            val deleted = file.delete()
            
            // Remove from database
            if (deleted) {
                cacheDao.deleteCacheByTrackId(trackId)
            }
            
            deleted
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete cached track", e)
            false
        }
    }

    /**
     * Clean up cache to make space
     */
    private suspend fun cleanupCache(spaceNeeded: Long) {
        Log.d(TAG, "Cleaning up cache, need $spaceNeeded bytes")

        val allCache = cacheDao.getAllCacheOrderedByAccess()
        var freedSpace = 0L

        for (cache in allCache) {
            if (cache.isPinned) continue // Never delete pinned tracks

            val file = File(cache.localPath)
            if (file.exists()) {
                val size = file.length()
                if (file.delete()) {
                    cacheDao.deleteCacheByTrackId(cache.trackId)
                    freedSpace += size
                    Log.d(TAG, "Deleted cache: ${cache.trackId}, freed $size bytes")
                }
            }

            if (freedSpace >= spaceNeeded) {
                break
            }
        }

        Log.d(TAG, "Cache cleanup complete, freed $freedSpace bytes")
    }

    /**
     * Get cache statistics
     */
    suspend fun getCacheStats(): CacheStats {
        val totalSize = cacheDao.getTotalCacheSize() ?: 0
        val pinnedSize = cacheDao.getPinnedCacheSize() ?: 0
        val count = cacheDao.getCacheCount()

        return CacheStats(
            totalSize = totalSize,
            pinnedSize = pinnedSize,
            unpinnedSize = totalSize - pinnedSize,
            trackCount = count,
            maxSize = DEFAULT_MAX_CACHE_SIZE
        )
    }

    /**
     * Clear all unpinned cache
     */
    suspend fun clearUnpinnedCache() {
        val allCache = cacheDao.getAllCacheOrderedByAccess()
        
        for (cache in allCache) {
            if (!cache.isPinned) {
                val file = File(cache.localPath)
                if (file.exists()) {
                    file.delete()
                }
            }
        }

        cacheDao.deleteUnpinnedCache()
    }

    /**
     * Clear all cache including pinned
     */
    suspend fun clearAllCache() {
        // Delete all files
        cacheDir.listFiles()?.forEach { it.delete() }
        
        // Clear database
        cacheDao.deleteAllCache()
    }
}

data class CacheStats(
    val totalSize: Long,
    val pinnedSize: Long,
    val unpinnedSize: Long,
    val trackCount: Int,
    val maxSize: Long
) {
    val usagePercentage: Int get() = ((totalSize.toFloat() / maxSize) * 100).toInt()
}

