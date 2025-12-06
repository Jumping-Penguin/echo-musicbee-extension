package com.musicplayer

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.musicplayer.domain.model.Track
import com.musicplayer.player.MusicPlayerService
import com.musicplayer.player.PlaybackState
import com.musicplayer.player.QueueState
import com.musicplayer.player.RepeatMode
import com.musicplayer.presentation.screens.ConnectionScreen
import com.musicplayer.presentation.screens.LibraryScreen
import com.musicplayer.presentation.screens.NowPlayingScreen
import com.musicplayer.presentation.theme.MusicPlayerTheme
import dagger.hilt.android.AndroidEntryPoint

object NavRoutes {
    const val CONNECTION = "connection"
    const val HOME = "home"
    const val LIBRARY = "library"
    const val NOW_PLAYING = "now_playing"
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    
    private var playerService: MusicPlayerService? = null
    private var bound = false
    
    // Use mutableStateOf so Compose recomposes when service connects
    private val _serviceState = mutableStateOf<MusicPlayerService?>(null)
    
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as MusicPlayerService.MusicPlayerBinder
            playerService = binder.getService()
            _serviceState.value = playerService
            bound = true
            Log.d("MainActivity", "Player service connected")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            playerService = null
            _serviceState.value = null
            bound = false
            Log.d("MainActivity", "Player service disconnected")
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // Bind to player service
        Intent(this, MusicPlayerService::class.java).also { intent ->
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
        
        setContent {
            MusicPlayerTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val service by _serviceState
                    MusicPlayerApp(service)
                }
            }
        }
    }
    
    override fun onDestroy() {
        super.onDestroy()
        if (bound) {
            unbindService(serviceConnection)
            bound = false
        }
    }
}

@Composable
fun MusicPlayerApp(playerService: MusicPlayerService?) {
    val navController = rememberNavController()
    
    // Collect playback state if service is available
    val playbackState by playerService?.playbackState?.collectAsState() 
        ?: remember { mutableStateOf(PlaybackState()) }
    
    val queueState by playerService?.getQueueState()?.collectAsState() 
        ?: remember { mutableStateOf(QueueState()) }
    
    val currentLyrics by playerService?.currentLyrics?.collectAsState() 
        ?: remember { mutableStateOf(emptyList()) }
    
    // Handle back button - prevent exiting app when there are screens to go back to
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    
    BackHandler(enabled = currentRoute != NavRoutes.CONNECTION && currentRoute != NavRoutes.HOME) {
        navController.navigateUp()
    }
    
    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = NavRoutes.CONNECTION
        ) {
            composable(NavRoutes.CONNECTION) {
                ConnectionScreen(
                    onConnected = {
                        navController.navigate(NavRoutes.HOME) {
                            // Clear back stack so user can't go back to connection
                            popUpTo(NavRoutes.CONNECTION) { inclusive = true }
                        }
                    }
                )
            }
            
            composable(NavRoutes.HOME) {
                HomeScreen(
                    playerService = playerService,
                    playbackState = playbackState,
                    onNavigateToLibrary = {
                        navController.navigate(NavRoutes.LIBRARY)
                    },
                    onNavigateToNowPlaying = {
                        navController.navigate(NavRoutes.NOW_PLAYING)
                    }
                )
            }
            
            composable(NavRoutes.LIBRARY) {
                LibraryScreen(
                    onTrackClick = { track ->
                        playerService?.let { service ->
                            service.play(track)
                            navController.navigate(NavRoutes.NOW_PLAYING)
                        }
                    },
                    onBackToConnection = {
                        // Navigate back to home instead
                        navController.navigateUp()
                    }
                )
            }
            
            composable(NavRoutes.NOW_PLAYING) {
                NowPlayingScreen(
                    playbackState = playbackState,
                    queueShuffled = queueState.shuffled,
                    repeatMode = queueState.repeatMode,
                    lyrics = currentLyrics.takeIf { it.isNotEmpty() },
                    onPlayPause = { playerService?.togglePlayPause() },
                    onNext = { playerService?.playNext() },
                    onPrevious = { playerService?.playPrevious() },
                    onSeek = { position -> playerService?.seekTo(position) },
                    onToggleShuffle = { playerService?.toggleShuffle() },
                    onToggleRepeat = { playerService?.toggleRepeat() },
                    onBack = { navController.navigateUp() }
                )
            }
        }
        
        // Mini player bar at bottom (shown when not on NowPlaying and there's a track)
        AnimatedVisibility(
            visible = currentRoute != NavRoutes.NOW_PLAYING && playbackState.currentTrack != null,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it },
            exit = slideOutVertically { it }
        ) {
            MiniPlayerBar(
                playbackState = playbackState,
                onPlayPause = { playerService?.togglePlayPause() },
                onClick = { navController.navigate(NavRoutes.NOW_PLAYING) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    playerService: MusicPlayerService?,
    playbackState: PlaybackState,
    onNavigateToLibrary: () -> Unit,
    onNavigateToNowPlaying: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Music Player") }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Spacer(modifier = Modifier.height(32.dp))
            
            // App icon/logo
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(120.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            Text(
                text = "Welcome to Music Player",
                style = MaterialTheme.typography.headlineMedium
            )
            
            Text(
                text = "Stream music from your network or play local files",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            
            Spacer(modifier = Modifier.weight(1f))
            
            // Quick actions
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onNavigateToLibrary),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.LibraryMusic,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Library",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Browse your music collection",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            
            // Currently playing card
            if (playbackState.currentTrack != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onNavigateToNowPlaying)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Now Playing",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "${playbackState.currentTrack?.title} - ${playbackState.currentTrack?.artist}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = null
                        )
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
fun MiniPlayerBar(
    playbackState: PlaybackState,
    onPlayPause: () -> Unit,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 4.dp
    ) {
        Column {
            // Progress indicator
            if (playbackState.duration > 0) {
                LinearProgressIndicator(
                    progress = (playbackState.position.toFloat() / playbackState.duration).coerceIn(0f, 1f),
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }
            
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClick)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Album art placeholder
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                
                Spacer(modifier = Modifier.width(12.dp))
                
                // Track info
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playbackState.currentTrack?.title ?: "No track",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = playbackState.currentTrack?.artist ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                
                // Play/Pause button
                IconButton(onClick = onPlayPause) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) {
                            Icons.Default.Pause
                        } else {
                            Icons.Default.PlayArrow
                        },
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play"
                    )
                }
            }
        }
    }
}
