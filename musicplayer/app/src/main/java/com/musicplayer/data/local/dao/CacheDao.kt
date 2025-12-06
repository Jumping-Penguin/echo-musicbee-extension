package com.musicplayer.data.local.dao

import androidx.room.*
import com.musicplayer.data.local.entity.CacheEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CacheDao {

    @Query("SELECT * FROM cache WHERE trackId = :trackId")
    suspend fun getCacheByTrackId(trackId: String): CacheEntity?

    @Query("SELECT * FROM cache WHERE isPinned = 1")
    fun getPinnedCache(): Flow<List<CacheEntity>>

    @Query("SELECT * FROM cache ORDER BY lastAccessed ASC")
    suspend fun getAllCacheOrderedByAccess(): List<CacheEntity>

    @Query("SELECT SUM(fileSize) FROM cache")
    suspend fun getTotalCacheSize(): Long?

    @Query("SELECT SUM(fileSize) FROM cache WHERE isPinned = 1")
    suspend fun getPinnedCacheSize(): Long?

    @Query("SELECT COUNT(*) FROM cache")
    suspend fun getCacheCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCache(cache: CacheEntity)

    @Update
    suspend fun updateCache(cache: CacheEntity)

    @Delete
    suspend fun deleteCache(cache: CacheEntity)

    @Query("DELETE FROM cache WHERE trackId = :trackId")
    suspend fun deleteCacheByTrackId(trackId: String)

    @Query("DELETE FROM cache WHERE isPinned = 0")
    suspend fun deleteUnpinnedCache()

    @Query("DELETE FROM cache")
    suspend fun deleteAllCache()
}

