# app

The Android app (Kotlin, Compose, minSdk 28). It uses `bc-client` for all camera traffic and has no other network code.

## What works

- Camera list: name, address, port, user and password. The file is encrypted with a key in Android Keystore, and it is
  excluded from backups.
- Grid with live video of all cameras in the Fluent quality.
- Single view with the qualities Clear, Balanced and Fluent.
- Playback of the SD card: calendar of the days with recordings, list of the day, timeline, seek, pause, jumps of 10 s,
  in Clear and Fluent. The player continues with the next recording until the end of the day.
- After a network error, the app connects again. After a refused password it waits for the user, because the camera
  counts failed logins.
- In the background, the app closes its sessions after 5 seconds.

Not done yet: audio, download, zoom and focus, search for cameras on the LAN.

## Build

You need a JDK 21 and an Android SDK with platform 37.2. Put the SDK path in `local.properties` (`sdk.dir=...`).

```
./gradlew :app:assembleDebug
```

## Design notes

- One `CameraConnection` for each camera. All screens share its session.
- The video surface stays the same when the quality changes. On Android 11, a replaced `SurfaceView` did not always get
  a new surface, so the video never started.
- A running playback delays all other replies of the camera, because they use the same connection. So `Playback` stops
  the video before it asks for anything else. A pause also stops the stream, and "Play" starts it at the same time.
- The camera starts a playback at a key frame near the wanted time. `PlaybackClock` hides the frames before that time.
- `targetSdk` is 36. Target 37 needs a new runtime permission for the local network.
