# ParcTube

A personal YouTube client for Fire TV / Android TV, built on SmartTube's YouTube library
([MediaServiceCore](https://github.com/yuliskov/MediaServiceCore)) with a new Compose for TV UI.
See [PLAN.md](PLAN.md) for the roadmap.

## Build

```sh
git clone --recurse-submodules https://github.com/samparchao/ParcTube
cd ParcTube
./gradlew :app:assembleRelease    # needs JDK 17+ and the Android SDK (ANDROID_HOME)
```

The APK lands in `app/build/outputs/apk/release/app-release.apk`.

## Updates (from the TV)

Every push builds a signed APK in GitHub Actions and publishes it as a
[GitHub Release](../../releases). ParcTube checks for a newer release at launch
(Settings → Updates also has "Check for updates") and installs it after one confirmation.

One-time setup:
1. The repository must be **public** (the TV downloads releases without logging in).
2. Add the repository secret `PARCTUBE_KEYSTORE_B64` (base64 of the signing key, see
   [signing/README.md](signing/README.md)).
3. On the TV: Settings → My Fire TV → Developer options → **Install unknown apps → ParcTube: ON**.

## Install on the Fire TV (first time, or without updates)

1. On the TV: Settings → My Fire TV → Developer options → **ADB debugging: ON**.
2. Find the TV's IP: Settings → My Fire TV → About → Network.
3. From a computer on the same network:
   ```sh
   adb connect <tv-ip>:5555     # accept the prompt on the TV the first time
   adb install -r app-release.apk
   ```

## Layout

- `app/` — the ParcTube app (Kotlin, Compose for TV)
- `MediaServiceCore/`, `SharedModules/` — SmartTube's YouTube API library (git submodules, GPL-3.0).
  Adapted to the modern Android Gradle Plugin from the root `build.gradle`, without patching the submodules.

## Licence

GPL-3.0, as required by the SmartTube libraries it uses.
