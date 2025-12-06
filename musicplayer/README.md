# Music Player

A custom Android music player with SMB streaming, selective caching, synced lyrics display, and proper shuffle/queue management.

## Features

- **SMB Streaming**: Stream music directly from Windows file shares
- **Selective Caching**: Pin favorite songs/albums for offline playback
- **Synced Lyrics**: Display embedded LRC lyrics with real-time synchronization
- **Smart Queue**: Proper shuffle algorithm and queue management
- **Offline Support**: Automatically use cached files when PC is unreachable
- **Modern UI**: Material Design 3 with Jetpack Compose

## Technical Stack

- **Language**: Kotlin
- **UI**: Jetpack Compose (Material 3)
- **Minimum SDK**: Android 11 (API 30)
- **Target SDK**: Android 14 (API 34)
- **Architecture**: MVVM with Repository pattern
- **Key Libraries**:
  - ExoPlayer (media playback)
  - jCIFS-NG (SMB client)
  - Room (local database)
  - Hilt (dependency injection)
  - Coil (image loading)
  - WorkManager (background tasks)

## Building

1. Open project in Android Studio
2. Sync Gradle files
3. Build and run on device or emulator (Android 11+)

## Setup

1. Configure SMB connection in Settings
2. Enter server IP, share name, and credentials
3. Test connection
4. Browse and play music!

## Development Status

This project is currently under active development.

## License

MIT License

