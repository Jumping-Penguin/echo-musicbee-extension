package com.musicplayer.data.repository

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.musicplayer.data.local.LocalFileScanner
import com.musicplayer.data.local.SettingsRepository
import com.musicplayer.data.local.dao.AlbumDao
import com.musicplayer.data.local.dao.ArtistDao
import com.musicplayer.data.local.dao.TrackDao
import com.musicplayer.data.local.entity.AlbumEntity
import com.musicplayer.data.local.entity.ArtistEntity
import com.musicplayer.data.local.entity.TrackEntity
import com.musicplayer.data.remote.MusicFileScanner
import com.musicplayer.data.remote.SmbClient
import com.musicplayer.domain.model.Track
import com.musicplayer.utils.MetadataExtractor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MusicRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackDao: TrackDao,
    private val albumDao: AlbumDao,
    private val artistDao: ArtistDao,
    private val musicFileScanner: MusicFileScanner,
    private val localFileScanner: LocalFileScanner,
    private val metadataExtractor: MetadataExtractor,
    private val smbClient: SmbClient,
    private val settingsRepository: SettingsRepository
) {

    private companion object {
        const val TAG = "MusicRepository"
    }

    // Tracks
    fun getAllTracks(): Flow<List<Track>> {
        return trackDao.getAllTracks().map { entities ->
            entities.map { it.toDomain() }
        }
    }

    suspend fun getTrackById(id: String): Track? {
        return trackDao.getTrackById(id)?.toDomain()
    }

    fun getTracksByAlbum(album: String): Flow<List<Track>> {
        return trackDao.getTracksByAlbum(album).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    fun getTracksByArtist(artist: String): Flow<List<Track>> {
        return trackDao.getTracksByArtist(artist).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    fun searchTracks(query: String, limit: Int = 50): Flow<List<Track>> {
        return trackDao.searchTracks(query, limit).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    suspend fun getTrackCount(): Int {
        return trackDao.getTrackCount()
    }

    // Scanning
    suspend fun scanLibrary(
        progressCallback: ((Int, String) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Starting library scan")
            
            // Ensure we're connected with saved credentials
            val config = settingsRepository.getSmbConfig()
            if (config == null) {
                Log.e(TAG, "No saved SMB configuration found")
                return@withContext Result.failure(Exception("No SMB configuration found. Please connect first."))
            }
            
            Log.d(TAG, "Connecting to ${config.serverAddress}/${config.shareName} as ${config.username}")
            
            // Always disconnect and reconnect to ensure proper authentication
            smbClient.disconnect()
            
            val connectResult = smbClient.connect(config)
            if (connectResult.isFailure) {
                Log.e(TAG, "Failed to connect: ${connectResult.exceptionOrNull()?.message}")
                return@withContext Result.failure(
                    connectResult.exceptionOrNull() ?: Exception("Connection failed")
                )
            }
            Log.d(TAG, "Connected successfully")

            // Scan SMB share for music files
            val scanResult = musicFileScanner.scanLibrary(progressCallback)
            if (scanResult.isFailure) {
                val error = scanResult.exceptionOrNull()
                Log.e(TAG, "Scan failed: ${error?.message}", error)
                return@withContext Result.failure(
                    scanResult.exceptionOrNull() ?: Exception("Scan failed")
                )
            }

            val result = scanResult.getOrThrow()
            val musicFiles = result.musicFiles
            Log.d(TAG, "Found ${musicFiles.size} music files out of ${result.totalFiles} total files")
            
            if (result.errors.isNotEmpty()) {
                Log.w(TAG, "Scan had ${result.errors.size} errors:")
                result.errors.take(5).forEach { Log.w(TAG, "  - $it") }
            }

            var processedCount = 0
            val totalFiles = musicFiles.size
            
            Log.d(TAG, "Processing metadata for $totalFiles files in parallel...")

            // Process files in parallel (chunks of 20 at a time)
            musicFiles.chunked(20).forEach { chunk ->
                val jobs = chunk.map { fileInfo ->
                    async {
                        try {
                            // Download first 2MB to get accurate metadata (artwork, duration, etc.)
                            val metadataResult = metadataExtractor.extractMetadata(fileInfo.path, quickScan = false)
                            if (metadataResult.isSuccess) {
                                metadataResult.getOrThrow()
                            } else {
                                Log.w(TAG, "Failed to extract metadata for ${fileInfo.path}")
                                null
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Error processing ${fileInfo.path}: ${e.message}")
                            null
                        }
                    }
                }
                
                // Wait for chunk to complete
                val tracks = jobs.awaitAll().filterNotNull()
                
                // Batch insert into database
                for (track in tracks) {
                    try {
                        // Store track
                        trackDao.insertTrack(TrackEntity.fromDomain(track))

                        // Store album
                        val albumId = generateId("${track.album}${track.albumArtist}")
                        albumDao.insertAlbum(
                            AlbumEntity(
                                id = albumId,
                                name = track.album,
                                artist = track.albumArtist,
                                year = track.year,
                                trackCount = 0, // Will be updated later
                                artworkHash = track.artworkHash
                            )
                        )

                        // Store artists (both track artist and album artist)
                        val artistIds = setOf(track.artist, track.albumArtist)
                        for (artistName in artistIds) {
                            val artistId = generateId(artistName)
                            artistDao.insertArtist(
                                ArtistEntity(
                                    id = artistId,
                                    name = artistName,
                                    albumCount = 0, // Will be updated later
                                    trackCount = 0
                                )
                            )
                        }

                        processedCount++
                        progressCallback?.invoke(processedCount, "Processed $processedCount/$totalFiles files...")
                    } catch (e: Exception) {
                        Log.w(TAG, "Error storing track: ${e.message}")
                    }
                }
                
                Log.d(TAG, "Progress: $processedCount/$totalFiles files processed")
            }

            // Update counts for albums and artists
            updateAlbumCounts()
            updateArtistCounts()

            Log.d(TAG, "Scan complete: processed $processedCount tracks")
            Result.success(processedCount)

        } catch (e: Exception) {
            Log.e(TAG, "Library scan failed: ${e.message}", e)
            Result.failure(e)
        }
    }
    
    /**
     * Scan local folders for music files
     */
    suspend fun scanLocalFolders(
        folderUris: List<Uri>,
        progressCallback: ((Int, String) -> Unit)? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Starting local folder scan for ${folderUris.size} folders")
            
            var totalProcessed = 0
            
            for (folderUri in folderUris) {
                progressCallback?.invoke(totalProcessed, "Scanning folder...")
                
                val scanResult = localFileScanner.scanSafDirectory(folderUri) { count, status ->
                    progressCallback?.invoke(totalProcessed + count, status)
                }
                
                if (scanResult.isFailure) {
                    Log.w(TAG, "Failed to scan folder $folderUri: ${scanResult.exceptionOrNull()?.message}")
                    continue
                }
                
                val result = scanResult.getOrThrow()
                val musicFiles = result.musicFiles
                Log.d(TAG, "Found ${musicFiles.size} music files in folder")
                
                // Process each file
                for (fileInfo in musicFiles) {
                    try {
                        progressCallback?.invoke(totalProcessed, "Processing: ${fileInfo.name}")
                        
                        // Extract metadata from local file
                        val track = extractLocalFileMetadata(fileInfo)
                        if (track != null) {
                            // Store in database
                            trackDao.insertTrack(TrackEntity.fromDomain(track))
                            
                            // Store album
                            val albumId = generateId("${track.album}${track.albumArtist}")
                            albumDao.insertAlbum(
                                AlbumEntity(
                                    id = albumId,
                                    name = track.album,
                                    artist = track.albumArtist,
                                    year = track.year,
                                    trackCount = 0,
                                    artworkHash = track.artworkHash
                                )
                            )
                            
                            // Store artists
                            val artistIds = setOf(track.artist, track.albumArtist)
                            for (artistName in artistIds) {
                                val artistId = generateId(artistName)
                                artistDao.insertArtist(
                                    ArtistEntity(
                                        id = artistId,
                                        name = artistName,
                                        albumCount = 0,
                                        trackCount = 0
                                    )
                                )
                            }
                            
                            totalProcessed++
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Error processing ${fileInfo.name}: ${e.message}")
                    }
                }
            }
            
            Log.d(TAG, "Local scan complete: processed $totalProcessed tracks")
            Result.success(totalProcessed)
            
        } catch (e: Exception) {
            Log.e(TAG, "Local folder scan failed: ${e.message}", e)
            Result.failure(e)
        }
    }
    
    /**
     * Extract metadata from a local file
     */
    private suspend fun extractLocalFileMetadata(fileInfo: com.musicplayer.data.local.LocalFileInfo): Track? {
        return try {
            val uri = fileInfo.uri ?: return null
            
            // For local files, we can use JAudioTagger directly
            // First, copy to temp file if needed (for content:// URIs)
            val tempFile = if (uri.scheme == "content") {
                val temp = File(context.cacheDir, "temp_scan_${System.currentTimeMillis()}.${fileInfo.extension}")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                temp
            } else {
                File(uri.path ?: return null)
            }
            
            try {
                val audioFile = org.jaudiotagger.audio.AudioFileIO.read(tempFile)
                val tag = audioFile.tag
                val header = audioFile.audioHeader
                
                val title = tag?.getFirst(org.jaudiotagger.tag.FieldKey.TITLE)?.takeIf { it.isNotBlank() }
                    ?: fileInfo.name.substringBeforeLast('.')
                val artist = tag?.getFirst(org.jaudiotagger.tag.FieldKey.ARTIST)?.takeIf { it.isNotBlank() }
                    ?: "Unknown Artist"
                val album = tag?.getFirst(org.jaudiotagger.tag.FieldKey.ALBUM)?.takeIf { it.isNotBlank() }
                    ?: "Unknown Album"
                val albumArtist = tag?.getFirst(org.jaudiotagger.tag.FieldKey.ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
                    ?: artist
                val year = tag?.getFirst(org.jaudiotagger.tag.FieldKey.YEAR)?.toIntOrNull()
                val trackNumber = tag?.getFirst(org.jaudiotagger.tag.FieldKey.TRACK)?.split("/")?.firstOrNull()?.toIntOrNull()
                val discNumber = tag?.getFirst(org.jaudiotagger.tag.FieldKey.DISC_NO)?.split("/")?.firstOrNull()?.toIntOrNull()
                val genre = tag?.getFirst(org.jaudiotagger.tag.FieldKey.GENRE)
                val hasLyrics = tag?.getFirst(org.jaudiotagger.tag.FieldKey.LYRICS)?.isNotBlank() == true
                
                val durationMs = (header.trackLength * 1000).toLong()
                val bitrate = header.bitRateAsNumber.toInt()
                val sampleRate = header.sampleRateAsNumber
                
                // Extract artwork from embedded tags or external cover files
                val artworkHash = extractArtworkForLocalFile(tempFile, uri)
                
                Track(
                    id = generateId(fileInfo.path),
                    path = fileInfo.path, // Store the content:// URI as path
                    title = title,
                    artist = artist,
                    album = album,
                    albumArtist = albumArtist,
                    duration = durationMs,
                    bitrate = bitrate,
                    sampleRate = sampleRate,
                    format = fileInfo.extension,
                    year = year,
                    trackNumber = trackNumber,
                    discNumber = discNumber,
                    genre = genre,
                    artworkHash = artworkHash,
                    hasEmbeddedLyrics = hasLyrics,
                    lastModified = fileInfo.lastModified,
                    fileSize = fileInfo.size
                )
            } finally {
                // Clean up temp file if we created one
                if (uri.scheme == "content") {
                    tempFile.delete()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract metadata from ${fileInfo.name}: ${e.message}")
            null
        }
    }

    private suspend fun updateAlbumCounts() {
        val albums = albumDao.getAllAlbums()
        // This would require collecting the flow and updating each album
        // Simplified for now
    }

    private suspend fun updateArtistCounts() {
        val artists = artistDao.getAllArtists()
        // This would require collecting the flow and updating each artist
        // Simplified for now
    }

    suspend fun refreshTrack(trackId: String): Result<Track> = withContext(Dispatchers.IO) {
        try {
            val track = trackDao.getTrackById(trackId)
                ?: return@withContext Result.failure(Exception("Track not found"))

            val metadataResult = metadataExtractor.extractMetadata(track.path)
            if (metadataResult.isSuccess) {
                val updatedTrack = metadataResult.getOrThrow()
                trackDao.updateTrack(TrackEntity.fromDomain(updatedTrack))
                Result.success(updatedTrack)
            } else {
                Result.failure(metadataResult.exceptionOrNull() ?: Exception("Metadata extraction failed"))
            }

        } catch (e: Exception) {
            Log.e(TAG, "Failed to refresh track: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun clearLibrary() = withContext(Dispatchers.IO) {
        trackDao.deleteAllTracks()
        albumDao.deleteAllAlbums()
        artistDao.deleteAllArtists()
    }

    /**
     * Extract artwork from local file (embedded or external cover files)
     */
    private suspend fun extractArtworkForLocalFile(audioFile: File, fileUri: Uri): String? {
        return try {
            // First, try to extract embedded artwork using JAudioTagger
            val audioFileObj = org.jaudiotagger.audio.AudioFileIO.read(audioFile)
            val tag = audioFileObj.tag
            
            // Use MediaMetadataRetriever for embedded artwork (most reliable)
            try {
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(audioFile.absolutePath)
                val embeddedPicture = retriever.embeddedPicture
                if (embeddedPicture != null) {
                    Log.d(TAG, "Found embedded artwork via MediaMetadataRetriever: ${embeddedPicture.size} bytes")
                    retriever.release()
                    return saveArtwork(embeddedPicture)
                }
                retriever.release()
            } catch (e: Exception) {
                Log.d(TAG, "MediaMetadataRetriever failed: ${e.message}")
            }
            
            // Also try JAudioTagger as fallback
            if (tag != null) {
                try {
                    val artworkList = tag.getArtworkList()
                    if (artworkList.isNotEmpty()) {
                        val artwork = artworkList[0]
                        // Try to get binary data using reflection (JAudioTagger API varies)
                        val artworkBytes = try {
                            val binaryDataField = artwork.javaClass.getDeclaredField("binaryData")
                            binaryDataField.isAccessible = true
                            binaryDataField.get(artwork) as? ByteArray
                        } catch (e: Exception) {
                            try {
                                val binaryDataMethod = artwork.javaClass.getMethod("getBinaryData")
                                binaryDataMethod.invoke(artwork) as? ByteArray
                            } catch (e2: Exception) {
                                null
                            }
                        }
                        
                        if (artworkBytes != null && artworkBytes.isNotEmpty()) {
                            Log.d(TAG, "Found embedded artwork via JAudioTagger: ${artworkBytes.size} bytes")
                            return saveArtwork(artworkBytes)
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "JAudioTagger artwork extraction failed: ${e.message}")
                }
            }
            
            // If no embedded artwork, check for external cover files
            val audioDir = audioFile.parentFile
            if (audioDir != null && audioDir.exists()) {
                // Common cover file names
                val coverFileNames = listOf(
                    "cover.jpg", "cover.jpeg", "cover.png",
                    "folder.jpg", "folder.jpeg", "folder.png",
                    "album.jpg", "album.jpeg", "album.png",
                    "artwork.jpg", "artwork.jpeg", "artwork.png",
                    "front.jpg", "front.jpeg", "front.png"
                )
                
                for (coverName in coverFileNames) {
                    val coverFile = File(audioDir, coverName)
                    if (coverFile.exists() && coverFile.isFile) {
                        Log.d(TAG, "Found external cover file: ${coverFile.absolutePath}")
                        val coverBytes = coverFile.readBytes()
                        return saveArtwork(coverBytes)
                    }
                }
            }
            
            // Also check parent directory for content:// URIs
            if (fileUri.scheme == "content") {
                try {
                    val filePath = fileUri.path ?: return null
                    val parentPath = filePath.substringBeforeLast('/')
                    if (parentPath.isNotBlank()) {
                        // Try to find cover files in parent directory
                        // Note: This is limited for content:// URIs, but we try
                        val context = this.context
                        val coverNames = listOf("cover.jpg", "folder.jpg", "album.jpg")
                        for (coverName in coverNames) {
                            try {
                                val parentUri = Uri.parse(fileUri.toString().substringBeforeLast('/') + "/$coverName")
                                context.contentResolver.openInputStream(parentUri)?.use { input ->
                                    val coverBytes = input.readBytes()
                                    if (coverBytes.isNotEmpty()) {
                                        Log.d(TAG, "Found cover file via content URI: $parentUri")
                                        return saveArtwork(coverBytes)
                                    }
                                }
                            } catch (e: Exception) {
                                // Continue trying other names
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.d(TAG, "Could not check parent directory for cover: ${e.message}")
                }
            }
            
            null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract artwork: ${e.message}")
            null
        }
    }
    
    /**
     * Save artwork bytes to cache and return hash
     */
    private fun saveArtwork(artworkBytes: ByteArray): String {
        val hash = generateHash(artworkBytes)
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
        return hash
    }

    private fun generateId(input: String): String {
        val digest = MessageDigest.getInstance("MD5")
        val hashBytes = digest.digest(input.toByteArray())
        return hashBytes.joinToString("") { "%02x".format(it) }
    }
    
    private fun generateHash(data: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5")
        val hashBytes = digest.digest(data)
        return hashBytes.joinToString("") { "%02x".format(it) }
    }
}

