package com.musicplayer.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "cache",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["trackId"], unique = true),
        Index(value = ["isPinned"]),
        Index(value = ["lastAccessed"])
    ]
)
data class CacheEntity(
    @PrimaryKey
    val trackId: String,
    val localPath: String,
    val fileSize: Long,
    val isPinned: Boolean,
    val lastAccessed: Long,
    val downloadDate: Long
)

