package com.musicplayer.presentation.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.musicplayer.domain.model.Track
import com.musicplayer.presentation.viewmodel.LibraryViewModel
import kotlinx.coroutines.flow.StateFlow
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onTrackClick: (Track) -> Unit,
    onBackToConnection: () -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel()
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val isLoading by viewModel.isLoading.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    var showScanDialog by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableStateOf("") }
    var scannedCount by remember { mutableIntStateOf(0) }
    
    // Show error message if scan failed
    LaunchedEffect(errorMessage) {
        if (errorMessage != null && errorMessage!!.contains("Not connected")) {
            // Lost connection, go back to connection screen
            onBackToConnection()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Library") },
                actions = {
                    IconButton(onClick = { showScanDialog = true }) {
                        Icon(Icons.Default.Refresh, "Scan Library")
                    }
                    IconButton(onClick = { /* Open search */ }) {
                        Icon(Icons.Default.Search, "Search")
                    }
                    IconButton(onClick = { /* Open settings */ }) {
                        Icon(Icons.Default.Settings, "Settings")
                    }
                }
            )
        },
        floatingActionButton = {
            if (!isLoading) {
                FloatingActionButton(onClick = { showScanDialog = true }) {
                    Icon(Icons.Default.Refresh, "Scan Library")
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Tracks") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Albums") }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Artists") }
                )
            }

            when (selectedTab) {
                0 -> TracksTab(
                    tracks = viewModel.tracks,
                    onTrackClick = onTrackClick
                )
                1 -> AlbumsTab()
                2 -> ArtistsTab()
            }
        }
        
        // Scan dialog
        if (showScanDialog) {
            AlertDialog(
                onDismissRequest = { if (!isLoading) showScanDialog = false },
                title = { Text("Scan Music Library") },
                text = {
                    Column {
                        if (isLoading) {
                            Text("Scanning your music library...")
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Found $scannedCount tracks\n$scanProgress",
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            Text("This will scan your SMB share for music files and add them to the library.")
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (!isLoading) {
                                scannedCount = 0
                                scanProgress = ""
                                viewModel.scanLibrary { count, status ->
                                    scannedCount = count
                                    scanProgress = status
                                }
                            } else {
                                showScanDialog = false
                            }
                        }
                    ) {
                        Text(if (isLoading) "Done" else "Start Scan")
                    }
                },
                dismissButton = {
                    if (!isLoading) {
                        TextButton(onClick = { showScanDialog = false }) {
                            Text("Cancel")
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun TracksTab(
    tracks: StateFlow<List<Track>>,
    onTrackClick: (Track) -> Unit
) {
    val trackList by tracks.collectAsState()

    if (trackList.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.MusicNote,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "No tracks found",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Scan your library to add music",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(trackList) { track ->
                TrackListItem(
                    track = track,
                    onClick = { onTrackClick(track) }
                )
            }
        }
    }
}

@Composable
private fun TrackListItem(
    track: Track,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = {
            Text(
                text = track.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        supportingContent = {
            Column {
                Text(
                    text = "${track.artist} • ${track.album}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall
                )
                if (track.duration > 0) {
                    Text(
                        text = formatDuration(track.duration),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        leadingContent = {
            val context = LocalContext.current
            val artworkFile = track.artworkHash?.let {
                File(context.cacheDir, "artwork/$it.jpg")
            }
            
            Surface(
                modifier = Modifier.size(48.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                if (artworkFile?.exists() == true) {
                    AsyncImage(
                        model = artworkFile,
                        contentDescription = "Album artwork",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Icon(
                            imageVector = Icons.Default.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        trailingContent = {
            IconButton(onClick = { /* More options */ }) {
                Icon(Icons.Default.MoreVert, "More")
            }
        },
        modifier = Modifier.clickable(onClick = onClick)
    )
}

private fun formatDuration(durationMs: Long): String {
    val seconds = (durationMs / 1000).toInt()
    val minutes = seconds / 60
    val remainingSeconds = seconds % 60
    return String.format("%d:%02d", minutes, remainingSeconds)
}

@Composable
private fun AlbumsTab() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text("Albums coming soon")
    }
}

@Composable
private fun ArtistsTab() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text("Artists coming soon")
    }
}

