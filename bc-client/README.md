# bc-client

A Kotlin client for the Reolink BC protocol (TCP port 9000). It is a plain JVM module with no Android code, so its
tests run on a PC. The Android app will use it as a library.

It is written from the documents in `docs/`, and from captures of cameras that the owner operates. It contains no
code from the official app, neolink or reolinkapipy. One protocol fact (`supportSub` is 0 for the main stream) was
looked up in reolink_aio (MIT). So was a second one: the request for the lens positions has no body, and its channel
is in the extension. A third and fourth one: the request that switches the white light needs the same extension, and
bits 1 and 2 of `ledCtrl` in the abilities tell that a camera has a white light.

## What it does

| Function | Purpose |
|---|---|
| `BcClient.connect` | Connects and logs in. It tries the login once only, because the camera counts failures |
| `ShareLink.open`, `BcClient.redeem` | Reads a share link of the official app, and exchanges its code for an account on the camera |
| `live` | Live video and audio in three qualities |
| `recordingDays`, `recordings` | Days with recordings, and the recordings of one day |
| `play` | Playback from any time in a recording, at the speed 1, 2, 4, 8 or 16 |
| `cover` | One picture (a key frame) of the recordings at a time |
| `storage` | The size and the free space of the SD card |
| `clock`, `setClock` | Reads the clock of the camera, and sets it |
| `dayNightMode`, `setDayNightMode`, `statusLight`, `setStatusLight` | Reads and changes the day and night mode of the picture, and the small status LED |
| `download` | All recorded video in a time range |
| `lens`, `moveZoom`, `moveFocus` | Reads the zoom and focus positions of a motorized lens, and moves it to a position |
| `alarms` | What the camera detects now (motion, person, vehicle, animal, visitor), as a flow of state changes |
| `turn`, `stopTurn` | Turns a camera with a pan and tilt motor until the stop |
| `presets`, `goTo`, `savePreset`, `deletePreset` | Lists the positions that are saved in the camera, turns the camera to one, saves the present position, and deletes one |
| `canTalk`, `talk` | Tells if the camera has a speaker for talk, and plays 16 kHz sound on it (sent as IMA ADPCM) |
| `spotlight`, `setSpotlight` | Tells if the camera has a white light, and switches it on or off by hand |
| `lightStates` | If the white light is on, as a flow of state changes. It is silent until the camera reports its state |
| `toMp4Samples` | Turns a stream into samples for an MP4 writer: codec data, times that start at 0, raw AAC, gaps cut out |

The streams are cold flows of `MediaRecord`: Annex B video frames with timestamps, and AAC or ADPCM audio. This
module does not decode video and does not write MP4 files. The Android app does both.

## Tests

```
./gradlew :bc-client:test
```

The build of the whole project needs a JDK 21 and an Android SDK (see `app/README.md`). The default tests use invented data and a fake camera.
Two more tests run only if you set these environment variables:

| Test | Variables |
|---|---|
| `CaptureReplayTest` | `BC_CAPTURE_DIR` (directory with `*.cam.bin` streams), `BC_CAPTURE_PASS` |
| `LiveCameraTest` | `BC_LIVE_HOST`, `BC_LIVE_USER`, `BC_LIVE_PASS`, `BC_LIVE_SHARED=1` for the account of a share link, optional `BC_LIVE_OUT` for the raw streams |
| `LensCameraTest` | The variables of `LiveCameraTest`, and `BC_LIVE_LENS=1` |

`LiveCameraTest` only reads. It changes no settings, does not move the lens and makes no sound.
`LensCameraTest` moves the zoom by one step, and then puts zoom and focus back. The picture changes for about 30 seconds.

## Known limits

- Tested with six models: RLC-822A, RLC-811A, RLC-510A, E1 Pro, Duo 3 PoE and Video Doorbell PoE.
- Pan and tilt and the saved positions are tested with one model (E1 Pro). The camera turns until it gets the stop, so
  a caller must always send `stopTurn`. That model does not tell its position. Its pan drive has play: the first step
  after a change of direction is shorter, and the camera reaches a saved position exactly only from the side from
  which it came when the position was saved. From the other side it stopped about 8 % of the picture width away.
- On one E1 Pro, the camera refused the play and the download of the recordings of some days (status 400), which it
  still listed. A restart of the camera ended that: each recording that the camera lists plays again. But the camera
  no longer lists the recordings of about one week before the restart. The cause is probably a damaged recording
  index on the SD card of that camera, not the client. That is not proven.
- Zoom and focus are tested with one model (RLC-811A). After a zoom move, the camera focuses by itself for about 8 s.
- The day and night mode and the status light are read from four models. The change of each is tested on an
  RLC-510A only.
- The white light is tested with two models (RLC-811A, Duo 3 PoE). The camera tells only in an event
  if the light is on. `lightStates` reads this event. An RLC-811A sent it right after the start, and the client read
  "off" from it. The state "on" is not tested on a camera yet, and other models can stay silent until the first
  change. Source of the form of the event: reolink_aio (MIT).
- Talk is tested with two models (RLC-811A, Duo 3 PoE). The owner heard test beeps from both. A camera that wants encrypted talk
  sound is not supported. The talk sound of the client is not encrypted, as in the capture that the format comes from.
- Playback speed, storage and clock are tested with two models (RLC-510A, E1 Pro). Cover pictures work on the
  RLC-510A. The E1 Pro refuses the request for them (status 400), so `cover` is empty there. `setClock` keeps the time
  zone of the camera. It does not read or change the daylight saving rule.
- A recording has its reasons for the whole file. The client does not read the time of an event inside a file.
- No camera search on the LAN (the app has one), and no playback by time (V2).
- One playback and one download at a time in each session.
