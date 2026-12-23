# app

The Android app (Kotlin, Compose, minSdk 28). It uses `bc-client` for all camera traffic and has no other network code.

## What works

- Camera list: name, address, port, user and password. The file is encrypted with a key in Android Keystore, and it is
  excluded from backups.
- Grid with live video of all cameras in the Fluent quality.
- Single view with the qualities Clear, Balanced and Fluent.
- After a network error, the app connects again. After a refused password it waits for the user, because the camera
  counts failed logins.
- In the background, the app closes its sessions after 5 seconds.

Not done yet: audio, playback, download, zoom and focus, search for cameras on the LAN.

## Build

You need a JDK 21 and an Android SDK with platform 37.2. Put the SDK path in `local.properties` (`sdk.dir=...`).

```
./gradlew :app:assembleDebug
```

## Design notes

- One `CameraConnection` for each camera. All screens share its session.
- The video surface stays the same when the quality changes. On Android 11, a replaced `SurfaceView` did not always get
  a new surface, so the video never started.
- `targetSdk` is 36. Target 37 needs a new runtime permission for the local network.
