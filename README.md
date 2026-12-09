# ParcTube

A personal YouTube client for Fire TV / Android TV, built on SmartTube's YouTube library
([MediaServiceCore](https://github.com/yuliskov/MediaServiceCore)) with a new Compose for TV UI.
See [PLAN.md](PLAN.md) for the roadmap.

## Build

```sh
git clone --recurse-submodules https://github.com/samparchao/ParcTube
cd ParcTube
./gradlew :app:assembleDebug      # needs JDK 17+ and the Android SDK (ANDROID_HOME)
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

## Install on the Fire TV

1. On the TV: Settings → My Fire TV → Developer options → **ADB debugging: ON**.
2. Find the TV's IP: Settings → My Fire TV → About → Network.
3. From a computer on the same network:
   ```sh
   adb connect <tv-ip>:5555     # accept the prompt on the TV the first time
   adb install -r app-debug.apk
   ```

## Layout

- `app/` — the ParcTube app (Kotlin, Compose for TV)
- `MediaServiceCore/`, `SharedModules/` — SmartTube's YouTube API library (git submodules, GPL-3.0).
  Adapted to the modern Android Gradle Plugin from the root `build.gradle`, without patching the submodules.

## Licence

GPL-3.0, as required by the SmartTube libraries it uses.
