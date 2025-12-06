package com.musicplayer.domain.model

data class Track(
    val id: String,
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val duration: Long,
    val bitrate: Int,
    val sampleRate: Int,
    val format: String,
    val year: Int?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val genre: String?,
    val artworkHash: String?,
    val hasEmbeddedLyrics: Boolean,
    val lastModified: Long,
    val fileSize: Long
)

