# Wrzuta

Wrzuta is a native Android video discovery and playback app. Search YouTube’s public catalogue, browse Shorts, follow channels locally and save videos. Play the included Creative Commons film or an authorized HTTPS media URL in the native player. YouTube results play inside Wrzuta using the official embedded player when YouTube permits embedding.

## Install and build

Download `Wrzuta-debug` from the **Artifacts** section of a successful [Android workflow run](https://github.com/Baniak88/Wrzuta/actions/workflows/android.yml). Extract `app-debug.apk` and open it on an Android 8.0 or newer device. Android may ask you to allow the app you used to open the APK to install it. This APK is debug-signed.

Install JDK 17 or 21, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` or put `sdk.dir` in an untracked `local.properties` file. Then run:

```sh
./gradlew --no-daemon lintDebug testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The repository pins Gradle 8.11.1, Android Gradle Plugin 8.9.3, Kotlin 2.1.21, Compose BOM 2025.05.01, Media3 1.7.1, Room 2.7.2 and NewPipe Extractor v0.27.1.

## Playback and catalogue

- **Discover** shows an included starter film and the upstream public feed. **Search** and **Shorts** use NewPipe Extractor. Shorts are drawn from items marked as short-form by the upstream catalogue. If a request fails, Wrzuta offers a retry and keeps the starter film available.
- **Open link** supports HTTPS progressive media, HLS and DASH with a recognizable file extension. Adaptive streams can expose multiple video qualities. Captions come from the stream or an optional HTTPS WebVTT URL. Codec, DRM, quality and caption availability depend on the device and the source.
- The full-screen player has speed, brightness, picture-in-picture, an AMOLED black overlay and touch lock. Tap the player to reveal the controls. Use **Minimize** for the in-app mini-player. Use **PiP** or go Home while playing for system picture-in-picture on supported devices. Media3 owns playback in a MediaSessionService, including background audio and system media controls.
- Room stores viewing history, favourites and followed channels on the device. Theme follows the system by default and can be overridden in Settings. English and Polish follow Android’s language settings, including per-app language on Android 13 and later.

Use direct links only when you have permission from the provider and rights holder. The native player does not strip ads or extract YouTube playback URLs. Media supplied as an ad-free direct link can play without ads. YouTube controls ads, embedding and account restrictions. Embedded videos play in the foreground with YouTube controls. Wrzuta’s Media3 features, including background audio and AMOLED mode, apply to authorized direct media and the bundled sample. YouTube’s terms restrict access through unauthorized means and interference with service features. Where upstream changes, rate limits or regional rules interrupt public catalogue retrieval, the app displays an error and offers a retry. [YouTube Terms of Service](https://www.youtube.com/t/terms)

## License and credits

Wrzuta is distributed under GPL-3.0-or-later. See [LICENSE](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Source for each CI-built APK is available from the commit associated with its workflow run and in the corresponding source artifact.

## Device verification

Device coverage to complete includes background and lock-screen controls, audio focus and headphone removal, picture-in-picture entry and return, stream variant selection, captions, full-screen brightness restoration, touch-lock recovery and live catalogue availability in the target region. Also verify the two languages, theme switching and Room data persistence across process restarts.
