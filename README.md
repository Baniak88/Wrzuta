# Wrzuta

Wrzuta is a native Android video discovery and playback app. Search YouTube’s public catalogue, browse Shorts, follow channels locally and save videos. Play the included Creative Commons film or an authorized HTTPS media URL in the native player. YouTube films and Shorts play in Media3 using stream metadata from NewPipe Extractor.

## Install and build

Download `Wrzuta-<version>.apk` (for example `Wrzuta-1.25.apk`) from [GitHub Releases](https://github.com/Baniak88/Wrzuta/releases) and open it on an Android 8.0 or newer device. Android may ask you to allow the app you used to open the APK to install it. From 1.10 on, release APKs are signed with one fixed key (the `WRZUTA_KEYSTORE` and `WRZUTA_KEYSTORE_PASSWORD` repository secrets), so each new version installs as an update. Versions up to 1.9 were signed with a different key on every build: uninstall them once before installing 1.10.

Install JDK 17 or 21, Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` or put `sdk.dir` in an untracked `local.properties` file. Then run:

```sh
./gradlew --no-daemon lintDebug testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The repository pins Gradle 8.11.1, Android Gradle Plugin 8.9.3, Kotlin 2.1.21, Compose BOM 2025.05.01, Media3 1.7.1, Room 2.7.2 and NewPipe Extractor v0.27.1.

## Changes in 1.25

The screen no longer dims or turns off while Shorts play. When a Short is paused, the phone's normal screen timeout applies again.

## Changes in 1.24

When YouTube refuses every address of the network with a bot check:

- Wrzuta asks several public Piped and Invidious servers at the same time and plays the video in its own player from the first one whose stream opens. The server lists come from both projects, with a bundled list as fallback. The servers asked see your IP address and the video id; they are contacted only after a bot check, and Settings > Playback can turn them off.
- If none works, the watch page opens YouTube's own embedded player, as in 1.23. This can now be turned off. Shorts show the error instead.
- After the phone changes network, a refused video is tried again by itself and continues in Wrzuta's player from the same place.
- For five minutes after a block the public servers are asked before YouTube.

## Changes in 1.23

When YouTube refuses every address of the network with a bot check, the watch page opens the video in YouTube's own embedded player instead of stopping at an error. Background audio, picture-in-picture, Wrzuta's quality choice and autoplay of the next video are not available there. Refused requests are no longer repeated, which only prolonged the block.

## Changes in 1.22

On mobile data many people share one public IPv4 address, and YouTube may answer it with "Sign in to confirm you're not a bot". The app now recognises this refusal also when YouTube words it in Polish, and retries the video over the phone's other address family (IPv6, then IPv4). The player follows the same family, because stream links only work from the address that requested them. The choice is forgotten when the phone changes network. If every address is blocked, the error card says so and suggests Wi-Fi or toggling airplane mode for a new address, instead of calling the video unavailable.

## Changes in 1.21

The app requests Polish YouTube metadata when the interface is Polish, independently of the discovery region. Titles and descriptions depend on what YouTube provides. The player and watch history use the full title when available. Comments and descriptions now decode HTML spaces.

## What's new in 1.20

Install the GitHub release APK directly over 1.17. Keep the installed app and its data. Local debug builds normally have a different certificate. The database and Android package are unchanged.

- Home suggestions prioritise recently watched channels. Reset in Settings to ignore earlier viewing activity while keeping history, favourites and subscriptions.
- Open a channel to block it. Unblock it in Settings. Choose which category chips and navigation tabs appear. Disabling Shorts also stops fetching the Shorts feed.
- Choose AMOLED, an accent colour, thumbnail size and animations. Optional Ambient Mode samples the artwork once per video for a glow below the player.
- Playback keeps a short back buffer, waits longer after stalls and stops retrying empty ranges indefinitely. Paused players let the display sleep.

## What's new in 1.17

- Home recommends videos similar to the channels you follow and what you watch: YouTube's own "up next" suggestions for a few of their new uploads and your recent videos, picked at random on each refresh and mixed with what is popular in your region. Videos you have already watched are left out.
- Shorts follow the region chosen in Settings: the app searches in that country's language (for example "#shorts Polska", "#shorts śmieszne" for Poland) and mixes in shorts from channels you follow and watch.
- Shorts no longer repeat: the app remembers the last 800 shorts it showed and fetches new ones, and the feed keeps going with new topics instead of running out.

## What's new in 1.16

- Live streams and premieres that have not started say so, with the start time when YouTube gives one (for example "starts in 17 hours"), instead of "unavailable".
- Videos that YouTube plays only in its own app or website get a clear message and the "Open in YouTube" button.
- A video that cannot be opened no longer shows "Comments are turned off".

## What's new in 1.15

- When a video cannot be opened, the app first retries by itself: once with a fresh request, and once with another stream if the player fails. Only then does it show an error.
- The error card says why the video cannot play, when YouTube reports it: age-restricted, not available in your region, private, unavailable, or no connection. It shows the technical cause in small text, a Retry button and an "Open in YouTube" button.
- A video that cannot be opened still shows similar videos found by its title, so you can keep watching without going back.
- Tapping Home while already on Home scrolls back to the top, and a second tap at the top refreshes it, as in the YouTube app.

## What's new in 1.14

- The player's centre buttons (previous, -10 s, play, +10 s, next) scale with the player, so they no longer fill the small player on the watch page. They keep full size in full screen.
- Leaving the app while a video plays no longer shows "Picture-in-picture is unavailable" on phones without it; the sound keeps playing. The message appears only when you tap the picture-in-picture button.

## What's new in 1.13

Version 1.13 has the same changes as 1.12, which was published without an APK.

## What's new in 1.12

- Playback settings open as a YouTube-style panel from the bottom of the screen. It lists Quality, Captions, Speed and Audio with the current value on the right, and each option opens its own page with a check next to the active choice and HD/2K tags. The player's own gear button opens the same panel, and the full-screen top bar uses icons for picture-in-picture and settings.
- Search suggestions show Polish letters properly ("mgła" instead of "mg&#322;a").
- Better sound: the app plays YouTube's Opus audio (about 160 kbps) from the original-language track, and falls back to AAC. Videos start with separate video and Opus audio at up to 720p. Auto, the adaptive stream, is still available in Quality.

## What's new in 1.11

- Captions are easy to read: white text with a shadow on a soft dark box, at a fixed size, so they are no longer huge in portrait full screen. Caption tracks show language names such as "English (auto-generated)" instead of codes, and duplicates are gone. Captions start off, as on YouTube, and the language you choose carries over to the next videos.
- Quality offers every resolution YouTube has, up to 1440p, plus Auto. Before, the list could stop at 480p. Choosing a quality now switches the stream, and later videos start at the same quality.
- YouTube comments are on the watch page, under the description. The card shows the top comment; tapping it opens all comments in a panel that loads more as you scroll, with likes, replies, pinned comments and the creator's heart. Comments load after the video starts, so they never slow playback down.
- The watch page uses the whole screen without the bottom bar. A minimize arrow appears together with the player controls. The description card shows views and the date in bold and skips empty lines.

## What's new in 1.10

- The Shorts tab opens straight into the vertical viewer, as in the YouTube app. It keeps loading new shorts as you swipe, so the feed does not end.
- Home shows new uploads from the channels you follow first, then what is popular. It refreshes when you come back to the app after 10 minutes. A chip at the start of the category row sorts home by Recommended, Newest or Most viewed.
- Search results have a Sort menu: Relevance, Newest or Most viewed. The sort applies to the results loaded so far, so the app loads a few more pages first.
- Settings has a Region option. Trending, categories, Shorts and search follow the chosen country, or the phone's country on Automatic.
- If YouTube's trending page is unavailable, home falls back to other popular lists.
- The APK is signed with a fixed key, so new versions install over old ones. Remove a version older than 1.10 once before installing.

## What's new in 1.9

- Shorts play like in the YouTube app: a full-height vertical viewer where a swipe up or down moves to the next or previous short. Each short plays on its own and loops. Tap to pause, and use the side buttons to save or share. The channel name opens the channel, and the next two shorts are prepared in advance.
- The player's bottom bar fades into the picture instead of sitting on a solid band.
- Faster loading: the search for the typed text starts while suggestions are shown, the first three home videos are prepared, and a tap on a video that is already being prepared waits for that work instead of starting it again.
- Upload dates show as relative time in the app's language (for example "2 tyg. temu") instead of raw dates or English text.
- A followed channel shows a compact "Following" button, so the channel name has room.

## What's new in 1.8

- The home screen follows the YouTube app: a Wrzuta app bar with link, search and settings, category chips (All, Music, Gaming, Live, News, Sports, Podcasts, Movies, Cooking, Science), and a feed of full-width videos. The Shorts, Continue watching and channel shelves sit between the feed's videos. Sections placed after the feed in Settings appear between its videos. The banner, poster carousel and "Paste & play" card are off by default and can be turned on.
- Live streams carry a red LIVE badge.
- The Shorts tab collects shorts from several searches and also counts uploads up to 3 minutes long, because YouTube no longer marks every short in search results. An empty list offers Retry.
- The player shows working ⏮ ⏭ buttons: ⏭ plays the first "Up next" video, ⏮ restarts the video or, within its first 3 seconds, returns to the previously watched one.
- During playback the title bar and controls hide 3 seconds after the last touch, in full screen and on the watch page.

## What's new in 1.7

- New launcher icon: a white "W" with a play mark on the Wrzuta green.
- The home banner rotates through the first five films with sharper artwork and page dots. A solid bar appears behind the status bar when the page scrolls.
- Settings is now a full page: theme, app language (system, Polski, English), autoplay, start screen, and the home screen layout. Each home section can be hidden or moved up and down.
- Watching works like the YouTube app. Back or a swipe down on the video minimizes it to a mini player that keeps showing the picture, with a progress line. Tapping the mini player reopens the watch page. A swipe up on the video opens full screen, and a swipe down in full screen leaves it.
- Card titles are no longer clipped at the left edge.

## What's new in 1.6

- Faster YouTube playback: progressive files download in short range requests, which YouTube serves at full speed, and playback starts after half a second of buffer. Extraction is warmed up at launch from the cached home feed, and the first two search results are resolved in advance.
- Real quality choice (144p–1080p) for YouTube videos without an adaptive stream; playback continues from the same position. Videos start in 720p when available.
- Full-screen player: wide videos turn to landscape, and turning the phone opens full screen. Double-tap left or right seeks 10 s, swiping on the left changes brightness and on the right changes volume. A settings menu holds quality, captions, speed, audio track, fill screen, brightness, black screen, touch lock and background audio. A next button plays the first "Up next" video, and the player's full-screen button works in both directions.

## What's new in 1.5

- New dark look with a green accent: a full-bleed hero with **Play**, **Add** and **Info**, a dismissible "Paste & play" card, poster carousels with **See all**, round "Continue watching" artwork, popular channel avatars and a Shorts row. The light theme is still available in Settings.
- YouTube-style search: live suggestions while typing, saved recent searches, endless scrolling through result pages, and All / Videos / Shorts filters.
- YouTube-style watch page: views, upload date, likes, the channel with its avatar and a Follow button, an expandable description, and **Up next** related videos with autoplay.
- Faster loading: the home feed is cached on the device and shown immediately at launch, the hero and the next autoplay video are resolved in advance, recently resolved streams and suggestions are reused, and HTTP connections are kept alive between requests.

## Playback and catalogue

- **Discover** shows an included starter film and the upstream public feed. **Search** and **Shorts** use NewPipe Extractor. Shorts are drawn from items marked as short-form by the upstream catalogue. If a request fails, Wrzuta offers a retry and keeps the starter film available.
- **Open link** accepts YouTube video and Shorts URLs, plus HTTPS progressive media, HLS and DASH with a recognizable file extension. Adaptive streams can expose multiple video qualities. Captions come from the stream or an optional HTTPS WebVTT URL. Codec, DRM, quality and caption availability depend on the device and the source.
- The full-screen player has speed, brightness, picture-in-picture, an AMOLED black overlay and touch lock. Tap the player to reveal the controls. Use **Minimize** for the in-app mini-player. Use **PiP** or go Home while playing for system picture-in-picture on supported devices. Use **Background audio** to keep listening after leaving the app or locking the screen. Media3 owns the session and system media controls.
- Room stores viewing history, favourites and followed channels on the device. Theme follows the system by default and can be overridden in Settings. English and Polish follow Android’s language settings, including per-app language on Android 13 and later.

Use content in accordance with the provider’s terms and applicable rights. YouTube catalogue and stream availability can vary by region, upstream changes and content restrictions. Wrzuta resolves public streams through NewPipe Extractor and offers retry when a stream is unavailable. It does not require users to enter Google credentials and does not promise every video or format. [YouTube Terms of Service](https://www.youtube.com/t/terms)

## License and credits

Wrzuta is distributed under GPL-3.0-or-later. See [LICENSE](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Source for each CI-built APK is available from the commit associated with its workflow run and in the corresponding source artifact.

## Device verification

Device coverage to complete includes background and lock-screen controls, audio focus and headphone removal, picture-in-picture entry and return, stream variant selection, captions, full-screen brightness restoration, touch-lock recovery and live catalogue availability in the target region. Also verify the two languages, theme switching and Room data persistence across process restarts.
