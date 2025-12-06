# Echo MusicBee Sync Extension

Stream and sync music from your MusicBee library to Echo Music Player with instant metadata updates!

## Features

- ✅ Stream music directly from your PC
- ✅ Real-time metadata sync (lyrics, artwork, tags)
- ✅ Proper shuffle/instant mix support
- ✅ Embedded synced lyrics support
- ✅ Fast library browsing
- ✅ Search functionality

## Requirements

1. **MusicBee Sync Server** running on your PC
2. **Echo Music Player** installed on your Android device
3. Both devices on the same network (or port forwarding configured)

## Installation

### 1. Set up the Server (PC)

1. Download the MusicBee Sync Server from the releases
2. Extract to a folder
3. Edit `config.json` with your MusicBee library path
4. Run `start_server.bat`
5. Note your PC's IP address shown in the console

### 2. Install the Extension (Android)

1. Download the latest `.apk` from releases
2. Install on your Android device
3. Open Echo Music Player
4. Go to Settings → Extensions
5. Enable "MusicBee Sync" extension

### 3. Configure the Extension

1. In Echo, tap on MusicBee Sync extension settings
2. Choose "Username and Password" login method
3. Enter:
   - **Address**: `http://YOUR_PC_IP:5000` (e.g., `http://192.168.1.100:5000`)
   - **Username**: Any username (e.g., `user`)
   - **Password**: Leave blank or any password
4. Tap Login

## Usage

- Browse your MusicBee library from the Home, Library, and Search tabs
- Tap any track to play
- Use Instant Mix for shuffle functionality
- Lyrics will display automatically if embedded in your files

## Troubleshooting

### Can't connect to server

- Make sure the server is running (check the console window)
- Verify both devices are on the same network
- Check your firewall isn't blocking port 5000
- Try accessing `http://YOUR_PC_IP:5000/sync/stats` in your phone's browser

### Shuffle doesn't work

- Make sure you're using Instant Mix feature
- The extension automatically loads related tracks when playing

### Lyrics not showing

- Ensure lyrics are embedded in your music files using MusicBee's Musixmatch plugin
- Re-scan the library on the server
- Check that files show lyrics in MusicBee

### Metadata not updating

- The server monitors files in real-time
- After updating lyrics/artwork in MusicBee, wait a few seconds
- Pull to refresh in Echo if changes don't appear immediately

## Building from Source

```bash
git clone https://github.com/user/echo-musicbee-extension.git
cd echo-musicbee-extension
./gradlew assembleRelease
```

The APK will be in `ext/build/outputs/apk/release/`

## Credits

- Based on the [Echo Jellyfin Extension](https://github.com/Secozzi/echo-jellyfin-extension)
- Built for [Echo Music Player](https://github.com/brahmkshatriya/echo)

## License

MIT License - Feel free to modify and distribute
