# Reel Saver

Single-purpose Android app: download a public Instagram reel.

## Build
1. Open this folder in Android Studio (Koala or newer) and let Gradle sync.
2. Run on a device/emulator, or Build > Build APK(s).

## Use
- Open the app, paste a reel link, tap Download, or
- In Instagram: reel > Share > Reel Saver (it starts downloading automatically).

Videos are saved to Movies/ReelSaver.

## Notes
- Instagram has no download API; the app reads the public embed page. Public reels only.
  If Instagram changes its markup, update the patterns in ReelExtractor.kt.
- Only save content you own or have permission to download.
