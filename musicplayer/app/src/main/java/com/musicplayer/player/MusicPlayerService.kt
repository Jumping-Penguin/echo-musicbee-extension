package com.musicplayer.player

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import com.musicplayer.MusicPlayerApplication
import com.musicplayer.R
import com.musicplayer.data.local.dao.TrackDao
import com.musicplayer.data.local.entity.TrackEntity
import com.musicplayer.data.remote.SmbClient
import com.musicplayer.domain.model.Track
import com.musicplayer.lyrics.LrcParser
import com.musicplayer.lyrics.LyricLine
import com.musicplayer.lyrics.ParsedLyrics
import com.musicplayer.utils.MetadataExtractor
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PlaybackState(
    val isPlaying: Boolean = false,
    val currentTrack: Track? = null,
    val position: Long = 0,
    val duration: Long = 0,
    val bufferedPercentage: Int = 0
)

@AndroidEntryPoint
class MusicPlayerService : Service() {

    @Inject
    lateinit var smbClient: SmbClient

    @Inject
    lateinit var queueManager: QueueManager
    
    @Inject
    lateinit var metadataExtractor: MetadataExtractor
    
    @Inject
    lateinit var smartSourceManager: SmartSourceManager
    
    @Inject
    lateinit var trackDao: TrackDao

    private lateinit var player: ExoPlayer
    private lateinit var mediaSession: MediaSession
    
    private val binder = MusicPlayerBinder()
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)
    
    // Position update job for lyrics sync
    private var positionUpdateJob: Job? = null

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()
    
    // Lyrics state
    private val _currentLyrics = MutableStateFlow<List<LyricLine>>(emptyList())
    val currentLyrics: StateFlow<List<LyricLine>> = _currentLyrics.asStateFlow()
    
    private val _rawLyricsText = MutableStateFlow<String?>(null)
    val rawLyricsText: StateFlow<String?> = _rawLyricsText.asStateFlow()

    companion object {
        private const val TAG = "MusicPlayerService"
        private const val NOTIFICATION_ID = 1
        private const val POSITION_UPDATE_INTERVAL_MS = 100L
    }

    inner class MusicPlayerBinder : Binder() {
        fun getService(): MusicPlayerService = this@MusicPlayerService
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service created")

        // Create a hybrid data source factory that handles both SMB and local files
        val smbDataSourceFactory = SmbDataSource.Factory(smbClient)
        val defaultDataSourceFactory = DefaultDataSource.Factory(this)
        
        // Custom factory that routes to appropriate data source based on URI scheme
        val hybridDataSourceFactory = DataSource.Factory {
            HybridDataSource(smbDataSourceFactory, defaultDataSourceFactory)
        }

        // Initialize ExoPlayer with hybrid DataSource
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(hybridDataSourceFactory)
            )
            .build()

        // Set up player listener
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                updatePlaybackState()
                
                when (playbackState) {
                    Player.STATE_ENDED -> {
                        // Play next track
                        serviceScope.launch {
                            playNext()
                        }
                    }
                    Player.STATE_READY -> {
                        Log.d(TAG, "Player ready, duration: ${player.duration}ms")
                    }
                    Player.STATE_BUFFERING -> {
                        Log.d(TAG, "Player buffering...")
                    }
                    Player.STATE_IDLE -> {
                        Log.d(TAG, "Player idle")
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                Log.d(TAG, "isPlaying changed: $isPlaying")
                updatePlaybackState()
                if (isPlaying) {
                    startForeground(NOTIFICATION_ID, buildNotification())
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                updatePlaybackState()
            }
            
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.e(TAG, "Player error: ${error.message}", error)
                Log.e(TAG, "Error code: ${error.errorCode}, cause: ${error.cause?.message}")
            }
        })

        // Create MediaSession for lock screen controls
        mediaSession = MediaSession.Builder(this, player)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder {
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Log.d(TAG, "Service destroyed")
        stopPositionUpdates()
        player.release()
        mediaSession.release()
        serviceJob.cancel()
        super.onDestroy()
    }

    // Playback controls
    fun play(track: Track) {
        serviceScope.launch {
            try {
                Log.d(TAG, "=== PLAY REQUEST ===")
                Log.d(TAG, "Track: ${track.title}")
                Log.d(TAG, "Track path: ${track.path}")

                // Get the best source for this track
                val source = smartSourceManager.getTrackSource(track)
                Log.d(TAG, "Source type: ${source.type}, path: ${source.path}")
                
                if (source.type == SourceType.UNAVAILABLE) {
                    Log.e(TAG, "Track unavailable - SMB not connected and not cached")
                    return@launch
                }
                
                // Build the appropriate URI based on source type
                val uri = when (source.type) {
                    SourceType.CACHE, SourceType.LOCAL -> {
                        // Use the URI directly for local/cached files
                        source.uri ?: Uri.parse(source.path)
                    }
                    SourceType.SMB -> {
                        // Use smb:// scheme for SMB files
                        // Format: smb:///path/to/file (three slashes to indicate empty host)
                        Uri.parse("smb:///${source.path}")
                    }
                    SourceType.UNAVAILABLE -> return@launch
                }
                
                Log.d(TAG, "Final URI: $uri")
                
                val mediaItem = MediaItem.Builder()
                    .setUri(uri)
                    .setMediaId(track.id)
                    .build()

                // Clear previous lyrics
                _currentLyrics.value = emptyList()
                _rawLyricsText.value = null

                Log.d(TAG, "Setting media item and preparing player...")
                
                // Update queue manager with current track
                queueManager.setQueue(listOf(track), 0)
                
                // Start streaming immediately
                player.setMediaItem(mediaItem)
                Log.d(TAG, "Media item set, calling prepare()")
                player.prepare()
                Log.d(TAG, "Prepare called, calling play()")
                player.play()
                Log.d(TAG, "Play called, player state: ${player.playbackState}, isPlaying: ${player.isPlaying}")

                // Set initial playback state with track
                updatePlaybackState(track)
                
                // Start position update job for lyrics sync
                startPositionUpdates()
                
                // Load lyrics in background - this happens WHILE the song is already playing!
                serviceScope.launch(Dispatchers.IO) {
                    loadLyricsForTrack(track, source)
                }
                
                // Load full metadata in background (artwork, accurate duration)
                // Only for SMB files - local files already have metadata
                if (source.type == SourceType.SMB) {
                    serviceScope.launch(Dispatchers.IO) {
                        try {
                            Log.d(TAG, "Loading full metadata for: ${track.title}")
                            val result = metadataExtractor.extractMetadata(track.path, quickScan = false)
                            if (result.isSuccess) {
                                val updatedTrack = result.getOrThrow()
                                Log.d(TAG, "Full metadata loaded: title=${updatedTrack.title}, artwork=${updatedTrack.artworkHash != null}")
                                
                                // Update track in database
                                trackDao.updateTrack(TrackEntity.fromDomain(updatedTrack))
                                
                                // Update queue manager with updated track
                                val currentQueue = queueManager.queueState.value.queue
                                val currentIndex = queueManager.queueState.value.currentIndex
                                if (currentIndex >= 0 && currentIndex < currentQueue.size && 
                                    currentQueue[currentIndex].id == updatedTrack.id) {
                                    val updatedQueue = currentQueue.toMutableList()
                                    updatedQueue[currentIndex] = updatedTrack
                                    queueManager.setQueue(updatedQueue, currentIndex)
                                }
                                
                                // Update playback state with new track info
                                serviceScope.launch(Dispatchers.Main) {
                                    updatePlaybackState(updatedTrack)
                                }
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to load full metadata: ${e.message}")
                        }
                    }
                }

            } catch (e: Exception) {
                Log.e(TAG, "Failed to play track", e)
            }
        }
    }
    
    /**
     * Load lyrics for the current track
     */
    private suspend fun loadLyricsForTrack(track: Track, source: TrackSource) {
        try {
            Log.d(TAG, "Loading lyrics for: ${track.title} (${source.type})")
            
            val lyricsResult = when (source.type) {
                SourceType.LOCAL, SourceType.CACHE -> {
                    // For local files, use the local path
                    metadataExtractor.extractLyricsFromLocalFile(source.path)
                }
                SourceType.SMB -> {
                    // For SMB files, use the SMB extraction
                    metadataExtractor.extractLyrics(track.path)
                }
                SourceType.UNAVAILABLE -> return
            }
            
            if (lyricsResult.isSuccess) {
                val lyricsText = lyricsResult.getOrNull()
                
                if (!lyricsText.isNullOrBlank()) {
                    Log.d(TAG, "Found lyrics text (${lyricsText.length} chars), first 100 chars: ${lyricsText.take(100)}")
                    _rawLyricsText.value = lyricsText
                    
                    // Parse LRC format lyrics
                    val parsedLyrics = LrcParser.parse(lyricsText)
                    
                    if (parsedLyrics != null && parsedLyrics.lines.isNotEmpty()) {
                        Log.d(TAG, "Successfully parsed ${parsedLyrics.lines.size} synced lyric lines")
                        _currentLyrics.value = parsedLyrics.lines
                    } else {
                        // Not LRC format - treat as unsynced lyrics
                        Log.d(TAG, "Lyrics not in LRC format (${lyricsText.length} chars), treating as plain text")
                        _currentLyrics.value = emptyList() // No synced lines for now
                        // TODO: Could display as static text in future
                    }
                } else {
                    Log.d(TAG, "No lyrics found for: ${track.title}")
                }
            } else {
                Log.w(TAG, "Lyrics extraction failed: ${lyricsResult.exceptionOrNull()?.message}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load lyrics: ${e.message}")
        }
    }
    
    /**
     * Start periodic position updates for lyrics synchronization
     */
    private fun startPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = serviceScope.launch {
            while (isActive) {
                if (player.isPlaying) {
                    updatePlaybackState()
                }
                delay(POSITION_UPDATE_INTERVAL_MS)
            }
        }
    }
    
    /**
     * Stop position updates
     */
    private fun stopPositionUpdates() {
        positionUpdateJob?.cancel()
        positionUpdateJob = null
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0) {
        serviceScope.launch {
            try {
                queueManager.setQueue(tracks, startIndex)
                
                val track = tracks.getOrNull(startIndex)
                if (track != null) {
                    play(track)
                }

            } catch (e: Exception) {
                Log.e(TAG, "Failed to play queue", e)
            }
        }
    }

    fun pause() {
        player.pause()
        updatePlaybackState()
    }

    fun resume() {
        player.play()
        updatePlaybackState()
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            pause()
        } else {
            resume()
        }
    }

    fun playNext() {
        val nextTrack = queueManager.next()
        if (nextTrack != null) {
            play(nextTrack)
        } else {
            pause()
        }
    }

    fun playPrevious() {
        val previousTrack = queueManager.previous()
        if (previousTrack != null) {
            play(previousTrack)
        }
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
        updatePlaybackState()
    }

    fun toggleShuffle() {
        queueManager.toggleShuffle()
    }

    fun toggleRepeat() {
        queueManager.toggleRepeatMode()
    }

    fun getQueueState() = queueManager.queueState

    private fun updatePlaybackState(track: Track? = null) {
        _playbackState.value = PlaybackState(
            isPlaying = player.isPlaying,
            currentTrack = track ?: queueManager.queueState.value.currentTrack,
            position = player.currentPosition,
            duration = player.duration,
            bufferedPercentage = player.bufferedPercentage
        )
    }

    private fun buildNotification(): android.app.Notification {
        val currentTrack = queueManager.queueState.value.currentTrack

        return NotificationCompat.Builder(this, MusicPlayerApplication.CHANNEL_ID_PLAYBACK)
            .setContentTitle(currentTrack?.title ?: "Music Player")
            .setContentText(currentTrack?.artist ?: "")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(player.isPlaying)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    packageManager.getLaunchIntentForPackage(packageName),
                    PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
    }
}

