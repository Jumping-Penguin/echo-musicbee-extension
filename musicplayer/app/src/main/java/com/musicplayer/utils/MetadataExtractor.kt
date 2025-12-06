package com.musicplayer.utils

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import com.musicplayer.data.remote.SmbClient
import com.musicplayer.domain.model.Track
import com.musicplayer.lyrics.LrcParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodySYLT
import org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MetadataExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val smbClient: SmbClient
) {

    private companion object {
        const val TAG = "MetadataExtractor"
    }

    /**
     * Extract metadata from a music file over SMB
     * For scan mode: uses fast filename-based extraction (no file download)
     * For full mode: downloads file and extracts complete metadata
     */
    suspend fun extractMetadata(path: String, quickScan: Boolean = true): Result<Track> = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Extracting metadata for: $path (quickScan=$quickScan)")

            // Get file info from SMB
            val fileInfoResult = smbClient.getFileInfo(path)
            if (fileInfoResult.isFailure) {
                return@withContext Result.failure(
                    fileInfoResult.exceptionOrNull() ?: Exception("Failed to get file info")
                )
            }
            val fileInfo = fileInfoResult.getOrThrow()

            // Quick scan mode: Use filename-based metadata (FAST!)
            if (quickScan) {
                return@withContext Result.success(extractFromFilename(path, fileInfo))
            }

            // Full scan mode: Download ONLY FIRST 2MB (where tags are) for metadata (FAST!)
            val tempFile = File(context.cacheDir, "temp_${System.currentTimeMillis()}.${fileInfo.extension}")
            
            try {
                // Stream file from SMB to temp location (ONLY FIRST 2MB!)
                val inputStreamResult = smbClient.openInputStream(path)
                if (inputStreamResult.isFailure) {
                    return@withContext Result.failure(
                        inputStreamResult.exceptionOrNull() ?: Exception("Failed to open input stream")
                    )
                }

                inputStreamResult.getOrThrow().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        // Only copy first 5MB (tags + artwork are usually here)
                        val buffer = ByteArray(8192)
                        var totalCopied = 0L
                        val maxBytes = 5 * 1024 * 1024L // 5MB (safer for artwork)
                        
                        var bytesRead = input.read(buffer)
                        while (bytesRead != -1 && totalCopied < maxBytes) {
                            val bytesToWrite = minOf(bytesRead, (maxBytes - totalCopied).toInt())
                            output.write(buffer, 0, bytesToWrite)
                            totalCopied += bytesToWrite
                            bytesRead = input.read(buffer)
                        }
                        
                        Log.d(TAG, "Downloaded ${totalCopied / 1024}KB for metadata extraction")
                    }
                }

                // Extract metadata using MediaMetadataRetriever
                val retriever = MediaMetadataRetriever()
                try {
                    Log.d(TAG, "Setting data source: ${tempFile.absolutePath} (${tempFile.length()} bytes)")
                    retriever.setDataSource(tempFile.absolutePath)

                    val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?: fileInfo.name.substringBeforeLast('.')
                    val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        ?: "Unknown Artist"
                    val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                        ?: "Unknown Album"
                    val albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                        ?: artist
                    val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                    val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                        ?.toIntOrNull() ?: 0
                    val year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                        ?.toIntOrNull()
                    val trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                        ?.split("/")?.firstOrNull()?.toIntOrNull()
                    val discNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
                        ?.split("/")?.firstOrNull()?.toIntOrNull()
                    val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)

                    // Extract embedded artwork and save to disk
                    val artwork = retriever.embeddedPicture
                    if (artwork != null) {
                        Log.d(TAG, "Found embedded artwork: ${artwork.size} bytes")
                    } else {
                        Log.d(TAG, "No embedded artwork found")
                    }
                    
                    val artworkHash = artwork?.let { artworkBytes ->
                        val hash = generateHash(artworkBytes)
                        // Save artwork to cache directory
                        try {
                            val artworkDir = File(context.cacheDir, "artwork")
                            artworkDir.mkdirs()
                            val artworkFile = File(artworkDir, "$hash.jpg")
                            if (!artworkFile.exists()) {
                                FileOutputStream(artworkFile).use { it.write(artworkBytes) }
                                Log.d(TAG, "Saved artwork to: ${artworkFile.absolutePath}")
                            } else {
                                Log.d(TAG, "Artwork already exists: ${artworkFile.absolutePath}")
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to save artwork: ${e.message}", e)
                        }
                        hash
                    }

                    // Try to extract embedded lyrics using JAudioTagger
                    val hasEmbeddedLyrics = extractEmbeddedLyricsFromFile(tempFile) != null

                    val sampleRate = 44100 // MediaMetadataRetriever doesn't provide this easily

                    val track = Track(
                        id = generateHash(path.toByteArray()),
                        path = path,
                        title = title,
                        artist = artist,
                        album = album,
                        albumArtist = albumArtist,
                        duration = duration,
                        bitrate = bitrate,
                        sampleRate = sampleRate,
                        format = fileInfo.extension,
                        year = year,
                        trackNumber = trackNumber,
                        discNumber = discNumber,
                        genre = genre,
                        artworkHash = artworkHash,
                        hasEmbeddedLyrics = hasEmbeddedLyrics,
                        lastModified = fileInfo.lastModified,
                        fileSize = fileInfo.size
                    )

                    Log.d(TAG, "Successfully extracted metadata for: ${track.title}")
                    Result.success(track)

                } finally {
                    retriever.release()
                }

            } finally {
                // Clean up temp file
                tempFile.delete()
            }

        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract metadata: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Fast metadata extraction from filename and path
     * Parses common folder/filename patterns
     */
    private fun extractFromFilename(path: String, fileInfo: com.musicplayer.data.remote.SmbFileInfo): Track {
        val fileName = fileInfo.name.substringBeforeLast('.')
        val pathParts = path.split('/').filter { it.isNotBlank() }
        
        // Try to extract from common patterns:
        // Pattern 1: /Artist/Album/TrackNumber - Title.ext
        // Pattern 2: /Album/TrackNumber Artist - Title.ext
        // Pattern 3: /Artist - Album/TrackNumber Title.ext
        
        var title = fileName
        var artist = "Unknown Artist"
        var album = "Unknown Album"
        var trackNumber: Int? = null
        
        // Remove track number from title if present
        val trackNumPattern = Regex("^(\\d+)[.\\s-]+(.+)")
        trackNumPattern.find(fileName)?.let { match ->
            trackNumber = match.groupValues[1].toIntOrNull()
            title = match.groupValues[2].trim()
        }
        
        // Try to extract artist/album from path
        if (pathParts.size >= 3) {
            // Assume: /root/artist/album/file or /root/album/file
            album = pathParts[pathParts.size - 2] // Parent folder
            if (pathParts.size >= 4) {
                artist = pathParts[pathParts.size - 3] // Grandparent folder
            }
        } else if (pathParts.size == 2) {
            album = pathParts[0] // Root folder
        }
        
        // Try to extract artist from title if pattern like "Artist - Title"
        if (title.contains(" - ")) {
            val parts = title.split(" - ", limit = 2)
            if (parts.size == 2) {
                artist = parts[0].trim()
                title = parts[1].trim()
            }
        }
        
        return Track(
            id = generateHash(path.toByteArray()),
            path = path,
            title = title,
            artist = artist,
            album = album,
            albumArtist = artist,
            duration = 0L, // Unknown in quick scan
            bitrate = 0,
            sampleRate = 44100,
            format = fileInfo.extension,
            year = null,
            trackNumber = trackNumber,
            discNumber = null,
            genre = null,
            artworkHash = null,
            hasEmbeddedLyrics = false,
            lastModified = fileInfo.lastModified,
            fileSize = fileInfo.size
        )
    }

    /**
     * Extract embedded lyrics from audio file using JAudioTagger
     * Supports: MP3 (ID3v2 USLT/SYLT), FLAC/OGG (Vorbis LYRICS), M4A (©lyr)
     */
    private fun extractEmbeddedLyricsFromFile(file: File): String? {
        return try {
            val audioFile = AudioFileIO.read(file)
            val tag = audioFile.tag ?: return null
            
            // Try to get lyrics from standard LYRICS field (works for most formats)
            var lyrics = tag.getFirst(FieldKey.LYRICS)
            if (!lyrics.isNullOrBlank()) {
                Log.d(TAG, "Found lyrics via FieldKey.LYRICS")
                return lyrics
            }
            
            // For MP3 files, try ID3v2 specific frames
            if (tag is AbstractID3v2Tag) {
                // Try USLT (Unsynchronized Lyrics) frame
                val usltFrame = tag.getFrame("USLT")
                if (usltFrame != null) {
                    val frameBody = when (usltFrame) {
                        is AbstractID3v2Frame -> usltFrame.body
                        else -> null
                    }
                    if (frameBody is FrameBodyUSLT) {
                        lyrics = frameBody.lyric
                        if (!lyrics.isNullOrBlank()) {
                            Log.d(TAG, "Found lyrics via USLT frame")
                            return lyrics
                        }
                    }
                }
                
                // Try SYLT (Synchronized Lyrics) frame - convert to LRC format
                val syltFrame = tag.getFrame("SYLT")
                if (syltFrame != null) {
                    val frameBody = when (syltFrame) {
                        is AbstractID3v2Frame -> syltFrame.body
                        else -> null
                    }
                    if (frameBody is FrameBodySYLT) {
                        val syncedLyrics = convertSyltToLrc(frameBody)
                        if (!syncedLyrics.isNullOrBlank()) {
                            Log.d(TAG, "Found lyrics via SYLT frame (converted to LRC)")
                            return syncedLyrics
                        }
                    }
                }
            }
            
            Log.d(TAG, "No embedded lyrics found")
            null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract embedded lyrics: ${e.message}")
            null
        }
    }
    
    /**
     * Convert ID3v2 SYLT (Synchronized Lyrics) to LRC format
     * Note: SYLT frames are rare - most synced lyrics use external LRC files or USLT with LRC format
     */
    private fun convertSyltToLrc(syltBody: FrameBodySYLT): String? {
        return try {
            val lrcBuilder = StringBuilder()
            val lyricsList = syltBody.lyrics ?: return null
            
            var hasItems = false
            for (item in lyricsList) {
                hasItems = true
                // Use reflection-safe access to handle different JAudioTagger versions
                val timeMs = try {
                    val timeMethod = item.javaClass.getMethod("getTime")
                    (timeMethod.invoke(item) as? Long) ?: 0L
                } catch (e: Exception) {
                    0L
                }
                
                val text = try {
                    val textMethod = item.javaClass.getMethod("getText")
                    textMethod.invoke(item) as? String
                } catch (e: Exception) {
                    null
                } ?: continue
                
                // Convert milliseconds to LRC format [mm:ss.xx]
                val minutes = (timeMs / 60000).toInt()
                val seconds = ((timeMs % 60000) / 1000).toInt()
                val centiseconds = ((timeMs % 1000) / 10).toInt()
                
                lrcBuilder.append("[%02d:%02d.%02d]%s\n".format(minutes, seconds, centiseconds, text))
            }
            
            if (!hasItems) return null
            lrcBuilder.toString().takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to convert SYLT to LRC: ${e.message}")
            null
        }
    }
    
    /**
     * Legacy method for backward compatibility - now just returns null
     * Use extractEmbeddedLyricsFromFile() with JAudioTagger instead
     */
    @Deprecated("Use extractEmbeddedLyricsFromFile() with JAudioTagger instead")
    private fun extractEmbeddedLyrics(retriever: MediaMetadataRetriever): String? {
        // MediaMetadataRetriever doesn't support lyrics extraction
        return null
    }

    /**
     * Extract lyrics from file (embedded or external .lrc)
     * Priority: 1. External .lrc file  2. Embedded lyrics (ID3v2/Vorbis/M4A)
     */
    suspend fun extractLyrics(path: String): Result<String?> = withContext(Dispatchers.IO) {
        try {
            // First, try to find external .lrc file
            val lrcPath = path.substringBeforeLast('.') + ".lrc"
            val lrcResult = smbClient.getFileInfo(lrcPath)
            
            if (lrcResult.isSuccess) {
                // External .lrc file exists
                Log.d(TAG, "Found external LRC file: $lrcPath")
                val inputStreamResult = smbClient.openInputStream(lrcPath)
                if (inputStreamResult.isSuccess) {
                    val lrcContent = inputStreamResult.getOrThrow().bufferedReader().use { it.readText() }
                    return@withContext Result.success(lrcContent)
                }
            }

            // Fall back to embedded lyrics using JAudioTagger
            Log.d(TAG, "No external LRC, checking embedded lyrics for: $path")
            val extension = path.substringAfterLast('.', "").lowercase()
            val tempFile = File(context.cacheDir, "temp_lyrics_${System.currentTimeMillis()}.$extension")
            
            try {
                val inputStreamResult = smbClient.openInputStream(path)
                if (inputStreamResult.isFailure) {
                    return@withContext Result.success(null)
                }

                // Download the file for JAudioTagger (needs full file for proper tag parsing)
                inputStreamResult.getOrThrow().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                }

                // Use JAudioTagger to extract embedded lyrics
                val embeddedLyrics = extractEmbeddedLyricsFromFile(tempFile)
                Result.success(embeddedLyrics)

            } finally {
                tempFile.delete()
            }

        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract lyrics: ${e.message}", e)
            Result.success(null) // Don't fail if lyrics aren't found
        }
    }
    
    /**
     * Extract lyrics from a local file (no SMB download needed)
     */
    suspend fun extractLyricsFromLocalFile(filePath: String): Result<String?> = withContext(Dispatchers.IO) {
        try {
            val file = File(filePath)
            if (!file.exists()) {
                return@withContext Result.success(null)
            }
            
            // First, check for external .lrc file
            val lrcFile = File(filePath.substringBeforeLast('.') + ".lrc")
            if (lrcFile.exists()) {
                Log.d(TAG, "Found external LRC file: ${lrcFile.absolutePath}")
                val lrcContent = lrcFile.readText()
                return@withContext Result.success(lrcContent)
            }
            
            // Extract embedded lyrics using JAudioTagger
            val embeddedLyrics = extractEmbeddedLyricsFromFile(file)
            Result.success(embeddedLyrics)
            
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract lyrics from local file: ${e.message}", e)
            Result.success(null)
        }
    }

    /**
     * Generate MD5 hash for data
     */
    private fun generateHash(data: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5")
        val hashBytes = digest.digest(data)
        return hashBytes.joinToString("") { "%02x".format(it) }
    }
}

