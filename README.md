<div align="center">
  <img src="metadata/en-US/images/icon.png" width="92" alt="">
  <h1>VixaRecord</h1>
  <p>Record your screen or save the last few seconds. Your clips stay on your device.</p>

[![GitHub Releases](https://img.shields.io/github/v/release/midvella/VixaRecord?color=6741cc&label=APK)](https://github.com/midvella/VixaRecord/releases/latest)
[![GitHub release downloads](https://img.shields.io/github/downloads/midvella/VixaRecord/total?label=GitHub%20downloads&color=6741cc)](https://github.com/midvella/VixaRecord/releases)
[![Android CI](https://github.com/midvella/VixaRecord/actions/workflows/android.yml/badge.svg)](https://github.com/midvella/VixaRecord/actions/workflows/android.yml)
[![F-Droid metadata](https://img.shields.io/badge/F--Droid-build%20recipe-19765d?logo=fdroid&logoColor=white)](distribution/fdroid/io.github.midvella.vixarecord.yml)
[![Android 10+](https://img.shields.io/badge/Android-10%2B-19765d?logo=android&logoColor=white)](app/build.gradle)
[![GPL-3.0-only](https://img.shields.io/badge/license-GPLv3-394150)](LICENSE)

</div>

## Get the app

[GitHub Releases](https://github.com/midvella/VixaRecord/releases) is where signed APKs and their SHA-256 checksums are published. The download counter covers GitHub release assets. The F-Droid badge links to the build recipe.

<p align="center">
  <img src="metadata/en-US/images/phoneScreenshots/01.png" width="30%" alt="VixaRecord studio">
  <img src="metadata/en-US/images/phoneScreenshots/02.png" width="30%" alt="Instant replay">
  <img src="metadata/en-US/images/phoneScreenshots/03.png" width="30%" alt="Settings and file size estimate">
</p>

## Two ways to capture

| Mode | What happens | Save |
| --- | --- | --- |
| Recording | The first video samples start a single pending MP4 in Movies/VixaRecord. | Stop to publish the file. Paused time is excluded. |
| Instant replay | Compressed video and audio stay in RAM for up to 15 or 30 seconds. | Tap Save in the studio, notification or floating control. Capture continues. Stop discards unsaved footage. |

Replay starts at a decodable keyframe. The buffer uses up to a quarter of the app heap, capped at 128 MiB for payloads. High bitrates or a recent start can shorten the saved clip. Saving leaves the buffer intact. If you tap again while a clip is being written, one more clip can wait in the queue. Each clip ends at the time of the tap.

- **Start anywhere.** Long-press the launcher icon or add the Quick Settings tile. Android asks for consent each session. Skip the countdown with **Start now**.
- **Profiles.** Switch between automatic, battery saver, gaming, editing and your own presets. To update a custom preset, apply it, change the settings and choose **Edit → Replace with current settings**. Replay mode and storage protections are independent.
- **Picture.** Keep the screen aspect ratio or cap the short edge at 2160, 1440, 1080, 720 or 480 pixels. Choose H.264 or H.265 and up to 120 fps. Auto checks encoder capabilities, refresh rate, battery saver and thermal status at startup. Auto orientation uses the initial capture size. Rotated content fits inside the same frame, sometimes with black bars. Rotation keeps the same MP4 and preserves the replay window.
- **Editing.** Optional constant frame rate (CFR) uses the GPU to repeat still frames before hardware encoding. Software encoders use independent keyframes, which can increase file size. Both modes can cost more power. Select separate AAC tracks for device sound followed by microphone audio. Some players play only one. Choose a mix for immediate playback of both.
- **Controls.** Enable the floating control in Settings and use the studio button to show it before capture. Drag and release it to snap to the nearest edge. It remembers its position. Before recording, tap the control to open the start menu or drag it to ✕ to hide it. During a normal recording, tap or hold the control to pause, resume, take a screenshot, stop or hide the control. Select **Close menu** or tap outside to return to the floating control. In instant replay, tap to save another replay and hold for the menu. Screenshots go to Pictures/VixaRecord. The overlay requests Android screen capture protection. Some devices may mask the area. Choose single-app capture where available to exclude other windows.
- **Storage.** The estimate uses video plus selected audio bitrates. Actual size depends on the scene and encoder. Choose a reserve of 500–10,000 MB. The recorder allows extra room for finishing the MP4. Other apps can still consume space.
- **Library.** Sort, share and delete clips with confirmation. Choose English or Turkish, a light, dark, AMOLED black or system theme, an accent color and interface scale.

## Privacy

No internet permission, tracking, advertising, broad storage access or accessibility service. Android can protect sensitive screens and mute device audio. Audio needs microphone permission even for playback capture. Notification permission enables silent recording controls and a single notification for the latest result. Overlay access is optional. With notification policy access, Do Not Disturb requests alarms-only mode for the session. Android and user policy determine which interruptions remain visible.

**Show taps** opens Android Developer options. The system indicator stays enabled across apps until you turn it off. Back swipe preview shows the studio behind the current page during navigation.

## Build and release

Use JDK 21, Android SDK Platform 36 and Build Tools 36.0.0. Set ANDROID_HOME or sdk.dir in local.properties.

```sh
./gradlew :app:test :app:lintDebug :app:lintRelease :app:assembleRelease
python3 distribution/verify.py --ci
```

Debug builds have a separate application ID ending in `.debug`. Local release builds are unsigned. GitHub Actions checks pull requests and pushes to main. A matching version tag triggers signing and publication only after checks pass. See [signing setup and F-Droid submission](distribution/RELEASES.md).

[Source code](https://github.com/midvella/VixaRecord) · [GPL-3.0-only](LICENSE) · [Notices and credits](NOTICE) · [Changelog](CHANGELOG.md)
