<p align="center">
  <img src="docs/icon.png" alt="" width="140">
</p>

<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/wordmark-dark.png">
    <img src="docs/wordmark-light.png" alt="VLC Remote" height="48">
  </picture>
</h1>

<p align="center">
  <img src="https://img.shields.io/badge/Android-8.0%2B-ff9800" alt="Android 8.0 or newer">
  <a href="https://www.videolan.org/vlc/"><img src="https://img.shields.io/badge/VLC-3.x-ff9800" alt="VLC version 3"></a>
</p>

<br>

Lying on the couch, the movie runs on the PC, and the keyboard is out of reach. VLC Remote turns your phone into a remote for
exactly that: big buttons, no clutter, and media controls on the lock screen like a Chromecast, so the volume keys of the locked
phone control VLC directly. It talks to the web interface that [VLC](https://www.videolan.org/vlc/) (version 3) already ships with, so there is no server, no companion app and
no account.

<br>

<p align="center">
  <img src="docs/banner.jpg" alt="VLC Remote: control VLC on your PC right from your Android phone. Nothing to install on the PC, works with screen off, volume up to 200 %, tiny, ad-free, open source." width="100%">
</p>

<br>

## Features

- **Playback controls:** play/pause, seek ±10 s, a progress bar to jump anywhere, volume up to 200 %.
- **Next/previous episode**, even if you only double-clicked a single file: the app finds the neighbouring video in the same folder
  (natural sort order, so "Episode 2" comes before "Episode 10").
- **Lock screen and notification controls** like a Chromecast, with the real state ("Paused") shown underneath.
- **Volume keys**, in the app and on the locked phone: short press = volume ±5 %, long press = play/pause (with a short vibration).
- **Appears by itself:** in the background the app checks about every 15 minutes (Wi-Fi only) whether VLC has a file open and then
  shows the notification. It disappears once VLC or the PC has been gone for 2 minutes.
- Dark UI, English and German.

## Quick start

You need [VLC](https://www.videolan.org/vlc/) (version 3) on a PC and an Android phone (8.0 or newer) in the same network.

### Setting up VLC on the PC

1. **Enable the web interface:** VLC → *Tools → Preferences* → bottom left *Show settings: All* →
   - *Interface → Main interfaces*: tick **Web**
   - *Interface → Main interfaces → Lua*: set a password under **Lua HTTP → Password**
   - Save and restart VLC.
2. **Single VLC instance:** *Tools → Preferences → Interface* → tick **"Allow only one instance"**. Otherwise every double-click
   starts a new VLC that can't get port 8080, and the app controls the wrong window.
3. **Firewall:** On first start, Windows asks whether VLC may be reachable on the network → allow it for **private networks**.
   Or, in PowerShell as administrator:
   ```powershell
   New-NetFirewallRule -DisplayName "VLC web interface" -Direction Inbound -Protocol TCP -LocalPort 8080 -Profile Private -Action Allow
   ```
   Windows must classify the Wi-Fi/LAN as a *private* network.
4. **Fixed IP:** Give the PC a fixed address in the router (e.g. FRITZ!Box: *Home Network → Network → edit device → "Always assign
   this network device the same IPv4 address"*). `ipconfig` shows the IP under "IPv4 Address".

**Test:** Open `http://<PC-IP>:8080` in the phone's browser. If the VLC web UI appears (leave the user name empty, enter the
password), the app will work too.

### Installing the app

1. Download [`vlc-remote.apk`](https://github.com/bennyborn/vlc-remote/releases/latest/download/vlc-remote.apk) from the [latest release](https://github.com/bennyborn/vlc-remote/releases/latest) and open it on the
   phone (allow installing from unknown sources when asked). Or [build it yourself](#development).
2. Enter the PC's IP address, the port (8080) and the password.
3. For the notification to appear in the background, allow the app to ignore battery optimization (the settings dialog asks for it).

## How it works

The app polls VLC's `/requests/status.json` (every second while the app is open, every 2 s with the screen on, every 15 s with the
screen off) and sends commands through the same interface. Nothing runs on the PC besides VLC itself.

**Volume keys on the lock screen.** Android only routes the volume keys to apps that are playing. So that the keys also work while
VLC is paused, the app always reports "playing" to Android (at speed 0 while paused). The lock screen therefore always shows the
pause icon; the real state is shown underneath ("Paused"), and tapping the button still does the right thing.

**Next episode.** If the next episode is already right after the current one in the VLC playlist, the app simply moves the playlist
on. Otherwise it browses the folder of the current file, picks the next video file in natural sort order and plays it instead.

**Notification.** It appears when the app is opened and, in the background, when the periodic check finds an open file in VLC. If
you close it, it won't come back for the same episode.

VLC commands used (all tested with VLC 3.0.24): `pl_pause`, `pl_forcepause`, `pl_forceresume`, `pl_play`, `seek` (`+10s`, `-10s`,
absolute seconds), `volume` (0–512, 256 = 100 %), `pl_next`, `pl_previous`, `pl_empty`, `in_play`.

## Development

Requirement: [Android Studio](https://developer.android.com/studio) (includes the JDK and SDK), or a JDK 17+ and the Android SDK
for the command line.

1. Open this folder in Android Studio (*File → Open*) and wait for the Gradle sync.
2. Connect the phone via USB (developer options + USB debugging on) and click *Run*.

From the command line:

```sh
./gradlew testDebugUnitTest assembleRelease
```

This runs the unit tests (sorting and volume logic) and builds `app/build/outputs/apk/release/app-release.apk`. Built locally, it
is signed with the debug key, which is fine for your own phone. Releases come from the [release workflow](.github/workflows/release.yml):
pushing a tag such as `v1.2.3` builds the APK, signs it with the project key and publishes it on GitHub.

The app is Kotlin with Jetpack Compose; it needs nothing beyond AndroidX and Kotlin coroutines:

| File | Contents |
| --- | --- |
| `VlcClient.kt` | HTTP calls to `/requests/status.json`, `playlist.json`, `browse.json` |
| `Episodes.kt` | Natural sort, neighbouring episode in the folder, volume steps |
| `VlcController.kt` | Status polling, commands, episode switching |
| `MediaService.kt` | Media notification, lock screen, remote volume |
| `VolumeKeyGesture.kt` | Volume keys: short press = volume, long press = play/pause |
| `VolumeKeyClaim.kt` | Makes sure Android routes the volume keys to VLC |
| `VlcCheckJob.kt` | Background check about every 15 min on Wi-Fi |
| `RemoteScreen.kt` | UI (Compose), settings dialog |
| `MainActivity.kt` | Volume keys while the app is open |

Translations live in `app/src/main/res/values-*/strings.xml`; German is in `values-de`.

## Notes

- This is an independent project and not affiliated with VideoLAN. VLC is a trademark of VideoLAN.
- The VLC web interface is plain HTTP with a password. Only use it in a network you trust and don't forward port 8080 to the internet.
- Big Buck Bunny in the screenshots is © Blender Foundation, [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/).

## License

[MIT](LICENSE)
