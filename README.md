# Reel Saver

Single-purpose Android app: download a public Instagram reel, YouTube video or X (Twitter) video.

## Build
1. Open this folder in Android Studio (Koala or newer) and let Gradle sync.
2. Run on a device/emulator, or Build > Build APK(s).

## Use
- Open the app, paste an Instagram, YouTube or X video link, tap Download, or
- Copy a supported link. The app puts it in the link box by itself when it opens or comes back.
- In Instagram or another app: Share > Reel Saver (it starts downloading automatically).

Supported links:
- Instagram: `instagram.com/reel/...`, `instagram.com/p/...` (public reels/posts)
- YouTube: `youtube.com/watch?v=...`, `youtu.be/...`, `youtube.com/shorts/...` (public videos)
- X (Twitter): `x.com/<user>/status/<id>`, `twitter.com/<user>/status/<id>` (public posts with video)

Public videos only. Private, age-restricted or login-only videos do not work.
YouTube can sometimes block the request; the app then shows a message with the reason.
X is read through FxTwitter, with vxTwitter as a backup.

## Look
- The app has dark and light mode. It follows the phone's mode by default.
- Tap "Dark mode" or "Light mode" at the bottom of the app to change it. The choice is saved.
- The content block sits in the middle of the screen.

## Save folder
Videos are saved into an existing folder named "Reels" on the phone (main storage or SD card).
The app looks for it in two ways: it asks the gallery index (MediaStore), and it walks the
storage folders, including Android/media.
A Movies/Reels folder is used only when no other Reels folder exists.
The status line shows the full path of the saved file.
On Android 11 and newer the app asks for "All files access" so it can search the phone and save there.

## Notes
- The app reads public pages/APIs (Instagram embed page, YouTube player API, FxTwitter/vxTwitter).
  If a site changes its answer, update the patterns in ReelExtractor.kt / MediaExtractor.kt.
- Only save content you own or have permission to download.
