# VixaRecord changes

## 1.1.2

- Open one MP4 per recording once video arrives and publish it on stop. Rotating, resizing, pausing and resuming keep the same file. Rotation also preserves the replay buffer.
- Keep the full recording duration when a static or background app stops sending frames.
- Silence recording controls and keep only the latest recording result in the notification shade.
- Tap or hold the floating control during a normal recording to open its menu. Holding it no longer stops the recording.

## 1.1.1

- Add an AMOLED black theme and five accent colors.
- Make the selected profile readable in dark themes.
- Drag the floating control from the screen edge without triggering the back gesture.
- Hide the floating start button from the studio or by dragging it to ✕.
- Open a menu from the floating control to start, pause, resume, stop, take a screenshot or hide it.
- Keep the floating control visible and remember its edge and height after a drag.
- Let a single tap save another instant replay.
- Queue one more replay while a clip is being written and refresh the library after each save.

## 1.1.0

- Instant replay with a bounded 15 or 30 second RAM window and independent MP4 export.
- Built-in and editable profiles, CFR, file size estimates and adjustable storage protection.
- Launcher shortcut, Quick Settings tile setup, countdown skip, floating controls and optional Do Not Disturb.
- New English and Turkish screenshots, release signing and automated publication after verification.

## 1.0.0 · initial release candidate

- New app identity, native Android studio, library and preferences in English and Turkish.
- Screen-shaped MP4 capture and automatic segmentation when the source changes size.
- H.264 and H.265, configurable resolution caps, frame rates and bitrates.
- Device audio and microphone capture with mixed or independent AAC tracks.
- Countdown, pause, resume, screen-off stop, automatic timer and Quick Settings controls.
- Local MP4 library with sorting, multi-share and deletion confirmation.
- GitHub release workflow and localized F-Droid metadata.

### Validation notes

Android 15 emulator recordings preserved the screen shape across 720 × 1600 and 1600 × 720 files. Pause and resume worked with two 48 kHz AAC tracks. The emulator had no physical microphone input. Real device audio quality, sustained high frame rates, HEVC and manufacturer-specific restrictions still need hardware testing.

During some recordings Android hid the recorder window and displayed a security message. Affected frames were black. The launcher was visible in the recorded video. Android capture restrictions are respected. Rotation creates separate files and can introduce a short gap while the encoder restarts.
