# E-ShoeS Companion (Android)

Android companion application (**Kotlin + Jetpack Compose + Material 3 + OSMDroid**) for the **E-ShoeS** smart running shoe (ESP32 BLE hardware).

## Key Features

- **Real Bidirectional BLE GATT (`E-ShoeS`)**: Connects directly to the ESP32 shoe module (`6E400001-B5A3-F393-E0A9-E50E24DCCA9E`), syncing physical shoe button presses, LED modes (`Off`, `Front Light`, `360° RGB`, `Night Flash`, `SOS Flash`), and 3-second Emergency SOS alerts in real time.
- **Adaptive Smart GPS & Kalman Filtering**: Uses the phone's accelerometer to classify `Stationary` (`30s`), `Walking` (`5s`), `Running` (`2s`), and `SOS Emergency` (`1s`) polling intervals, with a 2D Kalman filter + outlier rejection running under the hood and OSMDroid live map rendering.
- **Emergency SOS & Pre-Registered Contacts**: Continuous 3.0-second press-and-hold SOS trigger (phone or physical shoe button) with high-accuracy live coordinates and `SharedPreferences`-backed emergency contacts.
- **In-App Auto-Update via GitHub Releases API**:
  - Automatically checks `https://api.github.com/repos/TrungNguyen2k8/EShoeSCompanion/releases/latest` on app startup (and via the top-bar update button).
  - Compares release `tag_name` (e.g. `v1.0.1`) against `BuildConfig.VERSION_NAME`.
  - Downloads the `.apk` directly over HTTPS with live progress and launches Android's package installer via `FileProvider`.

## Building Locally

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

## Publishing a New App Update (OTA via GitHub Releases)

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts` (for example `versionCode = 2`, `versionName = "1.0.1"`).
2. Commit and push to `main`.
3. Create a matching GitHub Release tag (e.g. `v1.0.1`) with an `.apk` asset attached:
   - **Option A (Manual local build — same signing key as local `installDebug`):**
     Build `.\gradlew.bat :app:assembleDebug`, create Release `v1.0.1` on GitHub, and upload `app/build/outputs/apk/debug/app-debug.apk`.
   - **Option B (Automatic GitHub Actions):**
     Configure repository secrets `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD` (for consistent release signing across updates), then push a tag:
     ```powershell
     git tag v1.0.1
     git push origin v1.0.1
     ```
4. Open **E-ShoeS Companion** on the phone — the app will detect `v1.0.1` automatically and prompt to download and install the update.
