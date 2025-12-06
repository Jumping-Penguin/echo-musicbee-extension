package com.musicplayer.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "albums",
    indices = [
        Index(value = ["name", "artist"], unique = true)
    ]
)
data class AlbumEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val artist: String,
    val year: Int?,
    val trackCount: Int,
    val artworkHash: String?
)

