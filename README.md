# i Music (Vivo Funtouch OS 9 Clone)

A native Kotlin + Jetpack Compose local music player faithfully recreating the **i Music** player from Vivo Funtouch OS 9, engineered for smooth 120Hz performance on **POCO X6 Neo** (Android 13 / HyperOS).

## Features
- **Library (`Lists`, `Songs`, `Artists`, `Albums`)**: Swipeable 4-tab layout with Funtouch OS 9 pink-red (`#F0486E`) indicator and light theme (`#FAFAFA` / `#FFFFFF`).
- **Fast Alphabet Indexer & Sticky Section Headers**: Case-insensitive A–Z `#` grouping with tap/drag fast-scrolling and active playing speaker indicator.
- **Playlists & Smart Lists**: Create custom playlists, toggle favorites (`My favorites`), browse `Recently played`, `Recently added`, and `Folder list`, backed by Room (`MusicDatabase`).
- **Album-Tinted Mini Player**: Persistent 56dp bottom bar with top pink-red progress hairline, circular album art, play/pause, next, and playing queue sheet.
- **Now Playing (Artwork & Lyrics Pager)**:
  - Dark gradient (`#1E2A33` → `#17212A`) with marquee song title, artist name, and `DeepField` sound-effect preset badge.
  - Full-width square unrounded album art; swipe horizontally or tap the artwork to switch to the **Lyrics** page.
  - System media volume slider at the top of the Lyrics page, `"No lyrics"` fallback, or synced auto-scrolling `.lrc` lyrics when a matching `.lrc` file is next to the audio file.
  - Repeat All / Repeat One / Shuffle, 12dp-thumb seekbar, Favorite, Delete from device, Share file, Add to playlist, Song info, and Sleep timer.
- **Media3 Background Playback**: `MusicService` (`MediaSessionService` + `ExoPlayer`) with lock-screen controls, notification artwork, audio focus handling (pauses on calls/focus loss), and headset/Bluetooth media buttons.

## Build & Install on POCO X6 Neo

### 1. Build Debug APK
```bash
gradle :app:assembleDebug
```
The generated APK will be at:
`app/build/outputs/apk/debug/app-debug.apk`

### 2. Install via USB Debugging
1. On your POCO X6 Neo, open **Settings → About phone** and tap **OS version / MIUI/HyperOS version** 7 times to enable Developer options.
2. Open **Settings → Additional settings → Developer options** and enable **USB debugging** and **Install via USB**.
3. Connect via USB and run:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## HyperOS / POCO X6 Neo Background Playback Setup
HyperOS aggressively restricts background services by default. To prevent the OS from stopping music when the screen turns off:

1. **Disable Battery Restrictions**:
   - Long-press the **i Music** app icon → **App info** → **Battery saver** → select **No restrictions**.
2. **Enable Autostart**:
   - In **App info**, enable **Autostart** (or **Background autostart**).
3. **Lock in Recents**:
   - Open the Recents switcher, press and hold the **i Music** card, and tap the **Lock** icon so swiping clear-all does not terminate `MusicService`.

You can also view this guide and jump directly to App Info from the app's navigation drawer (**HyperOS Battery & Autostart**).
