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
- Playback speed of 1, 2, 4, 8 or 16 times. Only the normal speed has sound. At a high speed the camera sends only
  the key frames, so the picture changes every few seconds of the recording.
- A small picture for each recording in the list of the day. Some cameras do not give these pictures (seen on an
  E1 Pro). The list then shows empty frames.
- "Camera status" on the edit screen: the clock of the camera compared with the phone, a button that sets the clock
  to the time of the phone, and the free space of the SD card.
- In the same place, the picture mode (automatic, color, or black and white) and a switch for the status light.
- Sound of the camera in the single view and in the playback, on the phone. It is off until the user turns it on.
- Zoom and focus in the single view, for a camera with a motorized lens.
- Four buttons in the single view that turn a camera with a pan and tilt motor. The camera turns while the user
  holds a button. A tap gives a small step.
- Saved positions of such a camera: a tap turns the camera to a position. The user can save the present position
  under a name and delete a saved one. The positions are stored in the camera, not in the app.
- Full screen in the single view. A wide picture turns the screen to the wide side.
- Zoom on the phone in the single view: two fingers zoom, one finger moves the picture, and a double tap zooms in or
  shows all again. This does not move the lens.
- "Record" in the single view: the live video goes to `Movies/Local Cameras` as an MP4 file, with the sound of the
  camera, in the selected quality. The file starts at the next key frame. It ends when the user stops it, and also
  when the stream ends: after a change of the quality, a network error, or when the screen goes away.
- "Save a picture" in the single view: the current frame goes to `Pictures/Local Cameras` as a JPEG file, in the
  size of the selected quality.
- A switch for the white light in the single view, for a camera that has one.
- "Hold to talk" in the single view, for a camera with a speaker: the phone microphone plays on the camera while the
  user holds the button. The microphone records only during that time.
- Icons on a live picture, in the grid and in the single view, while the camera detects motion, a person, a vehicle,
  an animal or a visitor.
- In the playback, each recording shows why the camera recorded it, as icons and names. The timeline has one color
  for each reason. Chips above the list filter the list by reason, and the timeline dims the other recordings.
- Download of a recording or a time range as MP4 to `Movies/Local Cameras`, in Clear and Fluent. The screen stays
  on during a download. The download also continues in the background. The notification shows the progress and has a cancel button.
- After a network error, the app connects again. After a refused password it waits for the user, because the camera
  counts failed logins.
- In the background, the app closes its sessions after 5 seconds.

Not done yet: sound of cameras that send ADPCM and not AAC, sound in the grid.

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
- `AudioPlayer` decodes and plays the sound on its own thread, so a slow sound output never delays the video. Live
  sound plays when it arrives. Playback sound follows `PlaybackClock`, the same clock as the picture.
- `PanTiltPad` sends the stop also when the screen closes or the app goes to the background, and after 20 s of one
  turn. The camera turns until it gets the stop, so a lost connection during a turn lets it turn to the end of its
  range.
- The lens moves when the user lets go of a slider. After a zoom move, the camera focuses by itself for about 8 s, so
  `LensControls` reads the positions again during that time.
- The small pictures of the recordings come over a second session with the camera, one after the other, because every
  answer on the session of the playback waits behind its video. The camera sends one key frame for each picture
  (command 298). `Thumbnails` writes it to a file with one frame and lets Android decode that file.
- The button for the clock writes the local time of the phone as the local time of the camera. It does not change the
  time zone of the camera. If the camera refuses the change, the screen says so.
- A saved picture is a copy of the frame on the video surface (`PixelCopy`). It is always the whole frame, also when
  the user zoomed in. The app asks the camera for nothing.
- The camera tells only in an event if its white light is on. `LightChip` follows these events. The client
  read "off" from an RLC-811A. The state "on" is not tested on a camera yet. Until an event arrives, it shows what the screen did last, and goes off after the time that the
  camera keeps the light on (180 s on an RLC-811A).
- `TalkButton` turns off the sound of the camera on the phone while the user talks, so the phone does not play
  back what the user says. The talk continues for about 1.5 s after the release, because the camera plays late.
- `targetSdk` is 36. Target 37 needs a new runtime permission for the local network.
