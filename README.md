# phone-clipper

Personal Android app (only for my own use).

Idea: download YouTube videos using the phone's OWN internet IP (same trick the Seal app uses), then cut vertical clips with captions on the phone - all on-device.

## What it does

One tap on **Create clips** runs the whole pipeline:

1. **Prepare audio** - the audio track is fetched first (small and quick). The video itself downloads in the background at the same time, up to 1080p (720p for videos longer than 15 minutes), using the aria2c downloader when available with a normal fallback. yt-dlp keeps itself updated inside the app (Settings > Update downloader) so YouTube changes don't break it.
2. **Find moments + get video** - Gemini picks the best 20-45 second moments (gemini-flash-latest, with automatic fallback to gemini-flash-lite-latest, gemini-2.5-flash and gemini-2.5-flash-lite). Without a Gemini key the app falls back to a loudness-based picker.
3. **Cut clips** - vertical 1080x1920 clips are cut and saved as `clip_<stamp>_<n>.mp4`.

Then, per clip:

- **Captions** - tap a clip, pick one of 7 caption styles (Classic, Beasty, Sunny, Newsroom, Candy, Editorial, Retro). Gemini transcribes that clip's audio (Hindi or English, Devanagari supported, never translates) and the captions are burned into the video. Captions can be removed again any time.
- **Save** - one tap puts the clip in the phone gallery, folder Movies/Clipper.
- **Upload to YouTube** - upload up to 6 clips right now, or schedule one clip per day at 6 PM starting tomorrow. Titles get #shorts added automatically.

## First-run setup

1. **Gemini key** - get a free key at aistudio.google.com/apikey, open Settings (gear icon, top right) and paste it.
2. **YouTube upload (optional)** - create an OAuth client in Google Cloud Console, add the redirect URI `http://127.0.0.1:8765/` to it, paste the client ID and secret in Settings, then tap **Connect YouTube** and sign in with the Google account that owns the channel.

## Get the APK

1. Every push to `main` builds the app with GitHub Actions.
2. Open the repo > **Releases** > **Latest build** > download `app-debug.apk`.
3. Install it on the phone (allow "install unknown apps" for your browser once).

## Build it yourself

- Kotlin 2.0.21, AGP 8.5.2, Gradle 8.9, Java 17, minSdk 24, targetSdk 34, arm64-v8a.
- `./gradlew assembleDebug` (or just let the GitHub Actions workflow build it).

## App icon and logo

The launcher icon (all densities plus an adaptive icon for Android 8+) and the in-app header logo were added in Phase 7.
