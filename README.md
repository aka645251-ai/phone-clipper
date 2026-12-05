# phone-clipper

Personal Android app (only for my own use).

Idea: download YouTube videos using the phone's OWN internet IP (same trick the Seal app uses), then cut vertical clips with captions on the phone.

## Phase 1
- Paste a YouTube link (or share a link from the YouTube app to this app)
- Downloads the video with yt-dlp + ffmpeg inside the app
- Plays it back
- "Check my IP" button to see which IP the phone is using

## Get the APK
1. Every push to `main` builds the app with GitHub Actions.
2. Open the repo -> **Releases** -> **Latest build** -> download `app-debug.apk`.
3. Install it on the phone (allow "install unknown apps" for your browser once).

## Next phases
- Phase 2: find loud/energetic moments, cut 9:16 clips with ffmpeg
- Phase 3: Gemini transcript + caption styles + export
