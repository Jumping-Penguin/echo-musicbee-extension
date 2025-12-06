package com.musicplayer.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.musicplayer.domain.model.Track

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["path"], unique = true),
        Index(value = ["album"]),
        Index(value = ["artist"]),
        Index(value = ["albumArtist"])
    ]
)
data class TrackEntity(
    @PrimaryKey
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
) {
    fun toDomain(): Track = Track(
        id = id,
        path = path,
        title = title,
        artist = artist,
        album = album,
        albumArtist = albumArtist,
        duration = duration,
        bitrate = bitrate,
        sampleRate = sampleRate,
        format = format,
        year = year,
        trackNumber = trackNumber,
        discNumber = discNumber,
        genre = genre,
        artworkHash = artworkHash,
        hasEmbeddedLyrics = hasEmbeddedLyrics,
        lastModified = lastModified,
        fileSize = fileSize
    )

    companion object {
        fun fromDomain(track: Track): TrackEntity = TrackEntity(
            id = track.id,
            path = track.path,
            title = track.title,
            artist = track.artist,
            album = track.album,
            albumArtist = track.albumArtist,
            duration = track.duration,
            bitrate = track.bitrate,
            sampleRate = track.sampleRate,
            format = track.format,
            year = track.year,
            trackNumber = track.trackNumber,
            discNumber = track.discNumber,
            genre = track.genre,
            artworkHash = track.artworkHash,
            hasEmbeddedLyrics = track.hasEmbeddedLyrics,
            lastModified = track.lastModified,
            fileSize = track.fileSize
        )
    }
}

