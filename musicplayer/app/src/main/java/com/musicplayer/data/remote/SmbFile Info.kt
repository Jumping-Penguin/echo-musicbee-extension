package com.musicplayer.data.remote

data class SmbFileInfo(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val extension: String = ""
) {
    fun isMusicFile(): Boolean {
        val musicExtensions = setOf("mp3", "flac", "m4a", "ogg", "opus", "wav", "wv", "ape")
        return !isDirectory && extension.lowercase() in musicExtensions
    }
}

