package com.musicplayer.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.musicplayer.data.local.dao.*
import com.musicplayer.data.local.entity.*

@Database(
    entities = [
        TrackEntity::class,
        AlbumEntity::class,
        ArtistEntity::class,
        CacheEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class MusicDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun albumDao(): AlbumDao
    abstract fun artistDao(): ArtistDao
    abstract fun cacheDao(): CacheDao
}

