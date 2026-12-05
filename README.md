<p align="center"><img src="branding/vilesub-icon-512.png" width="160" alt="VileSub"></p>

# VileSub

A security-hardened fork of [DSub](https://github.com/daneren2005/Subsonic) by Scott Jackson, the Android client for Subsonic-compatible servers. Built and tested against [Navidrome](https://www.navidrome.org/). DSub has not been updated since 2023 and has a known TLS flaw; VileSub fixes it and brings the app up to current Android.

Download the latest APK from [Releases](../../releases). `VileSub-x.y.z.apk` is the standard build; `VileSub-x.y.z-chromecast.apk` adds Google Cast. It installs alongside DSub (package `com.vileslair.vilesub`).

## What changed from DSub 5.5.3

### Security
- **CVE-2018-1000664 fixed.** DSub accepted any HTTPS certificate (self-signed, expired, wrong host), so anyone on the network path could impersonate your server and capture your login. VileSub trusts the Android system CA store, and for self-signed servers asks you once, showing the certificate's SHA-256 fingerprint, then pins that exact certificate to that host and port. A changed certificate is blocked with a warning. See `util/CertificatePins.java`.
- **No reversible password on the wire.** Salted-token authentication is used for every server except Madsonic (it still falls back if a server rejects tokens). The HTTP Basic auth header, which sent the plain password on every request, is now off by default.
- Playback command broadcasts can no longer be triggered by other apps.
- Network security config trusts system CAs only (not user-installed CAs). Cleartext HTTP stays allowed for LAN-only servers; use HTTPS or a VPN for anything reachable from the internet.
- Removed DSub's Android Backup Service key and the signing keystores that were committed to the repo.

### Platform
- Targets Android 17 (API 37); minimum Android 7.0 (API 24).
- Android Gradle Plugin 9.5, Gradle 9.9, Java 17, AndroidX (support library removed).
- Android 12-17 behaviour changes: explicit component export flags, immutable PendingIntents, media-playback foreground service type, notification permission prompt, no storage permission request on Android 10+, edge-to-edge insets.
- Theme follows the system light/dark setting by default; Android's automatic force-dark is disabled because it made card text unreadable.

### Features
- Song lists show bitrate next to the format, e.g. `mp3 320k`.
- New icon (adaptive, with a monochrome layer for themed icons).

## Building

Requirements: JDK 21 and the Android SDK with platform `android-37.0` and build-tools 37.

```
echo sdk.dir=C:/path/to/Android/Sdk > local.properties
./gradlew assembleFlossDebug        # no Google libraries
./gradlew assembleGoogleDebug       # with Chromecast
./gradlew assembleRelease
```

Release signing reads `~/.android/vilesub-signing.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`). Without it the release APKs are unsigned. Never commit a keystore.

### Notes
- The UPnP/DLNA library (Cling 2.1.1 and Seamless 1.1.1) is only published on an HTTP-only Maven server, so its jars are vendored in `app/libs`, checked against the published SHA-1 sums.
- `ServerProxy` (previously a git submodule) is included directly.
- AGP 9 makes resource IDs non-final, so `switch` statements on `R.id` were converted to if/else chains.

## Known limitations
- Still bundles Jetty 8 (used only by the local Chromecast/DLNA streaming proxy) and Kryo 2.21 (used only for the app's own private cache files). Both are old and are candidates for replacement.

## License
GPLv3, same as DSub. See [LICENSE.txt](LICENSE.txt). Original work copyright Scott Jackson and DSub contributors.
