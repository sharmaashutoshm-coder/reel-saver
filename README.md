# Reel Saver

Single-purpose Android app: download a public Instagram reel.

## Build
1. Open this folder in Android Studio (Koala or newer) and let Gradle sync.
2. Run on a device/emulator, or Build > Build APK(s).

## Use
- Open the app, paste a reel link, tap Download, or
- In Instagram: reel > Share > Reel Saver (it starts downloading automatically).

The app has dark and light mode. It follows the phone's mode by default.
Tap "Switch to dark mode" or "Switch to light mode" at the bottom of the app to change it.
The choice is saved and is used the next time the app opens.

Videos are saved into an existing folder named "Reels" on the phone (main storage or SD card).
The app looks for it in two ways: it asks the gallery index (MediaStore), and it walks the
storage folders, including Android/media.
A Movies/Reels folder is used only when no other
Reels folder exists. The status line shows the full path of the saved file.
On Android 11 and newer the app asks for "All files access" so it can search the phone and save there.

## Notes
- Instagram has no download API; the app reads the public embed page. Public reels only.
  If Instagram changes its markup, update the patterns in ReelExtractor.kt.
- Only save content you own or have permission to download.
