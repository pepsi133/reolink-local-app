# app

The Android app (Kotlin, Compose, Android 16 or later). It uses `bc-client` for all camera traffic and has no other
network code. It connects only to the camera addresses that the user enters, and it works without internet access.

## What works

- Camera list: name, address, port, user and password. The file is encrypted with a key in Android Keystore, and it is
  excluded from backups.
- Login with a user and password, or with a share link of the official app. The camera creates its own account for the
  link. A link works once.
- Add several cameras in one step with one user and password. The list of cameras comes from a search in the local
  network, from typed addresses, or from both. Each camera gets one login and shows its own result.
- Saved logins (name, user, password) for the step above. They are encrypted in the same way as the camera list, and no
  screen shows a saved password.
- Grid with live video of all cameras in the Fluent quality.
- Single view with the qualities Clear, Balanced and Fluent.
- Playback of the SD card: calendar of the days with recordings, list of the day, timeline, seek, pause, jumps of 10 s,
  in Clear and Fluent. The player continues with the next recording until the end of the day.
- Download of a recording or a time range as MP4 to `Movies/Local Cameras`, in Clear and Fluent. The screen stays
  on during a download. The download also continues in the background. The notification shows the progress and has a cancel button.
- After a network error, the app connects again. After a refused password it waits for the user, because the camera
  counts failed logins.
- In the background, the app closes its sessions after 5 seconds.

Not done yet: audio in the player, zoom and focus.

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
- A download uses its own connection, because a playback on the same one would slow it down.
- The MP4 writer of Android expects start codes of 4 bytes. `withLongStartCodes` corrects the frames first.
- `LiveQueue` drops old live frames if the phone decodes slower than the camera sends. Without it, the picture of a
  7680x2160 camera was 12 s late after one minute on an old phone. With it, the delay stays at about 2 s.
- The search for cameras opens a TCP connection to port 9000 of each address in the Wi-Fi or Ethernet network of the
  phone, and closes it at once. It sends no login and no broadcast. It asks only private addresses of that network, at
  most 1022, and it does not use a VPN. For cameras behind a VPN, type the addresses. A found address can be another
  device with an open port 9000, so the user selects the cameras.
- `BulkAdder` sends one login to each selected camera and never repeats a refused login by itself, because the camera
  counts failed logins. The app never tries a list of logins on a camera.
- A camera keeps a copy of the login that added it. A later change of a saved login does not change the cameras.
- `-PidSuffix=.dev` builds a second copy of the app that installs next to the normal one, for tests with an empty list.
- `targetSdk` is 36. Target 37 needs a new runtime permission for the local network.
