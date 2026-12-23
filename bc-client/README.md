# bc-client

A Kotlin client for the Reolink BC protocol (TCP port 9000). It is a plain JVM module with no Android code, so its
tests run on a PC. The Android app will use it as a library.

It is written from the documents in `docs/`, and from captures of cameras that the owner operates. It contains no
code from the official app, neolink or reolinkapipy. One protocol fact (`supportSub` is 0 for the main stream) was
looked up in reolink_aio (MIT).

## What it does

| Function | Purpose |
|---|---|
| `BcClient.connect` | Connects and logs in. It tries the login once only, because the camera counts failures |
| `live` | Live video and audio in three qualities |
| `recordingDays`, `recordings` | Days with recordings, and the recordings of one day |
| `play` | Playback from any time in a recording |
| `download` | All recorded video in a time range |
| `toMp4Samples` | Turns a stream into samples for an MP4 writer: codec data, times that start at 0, raw AAC, gaps cut out |

The streams are cold flows of `MediaRecord`: Annex B video frames with timestamps, and AAC or ADPCM audio. This
module does not decode video and does not write MP4 files. The Android app must pass the samples to `MediaMuxer`.

## Tests

```
./gradlew :bc-client:test
```

The build of the whole project needs a JDK 21 and an Android SDK (see `app/README.md`). The default tests use invented data and a fake camera.
Two more tests run only if you set these environment variables:

| Test | Variables |
|---|---|
| `CaptureReplayTest` | `BC_CAPTURE_DIR` (directory with `*.cam.bin` streams), `BC_CAPTURE_PASS` |
| `LiveCameraTest` | `BC_LIVE_HOST`, `BC_LIVE_USER`, `BC_LIVE_PASS`, optional `BC_LIVE_OUT` for the raw streams |

`LiveCameraTest` only reads. It changes no settings, does not move the lens and makes no sound.

## Known limits

- Tested with one model only (RLC-822A).
- No zoom and focus control, no camera search on the LAN, and no playback by time (V2).
- One playback and one download at a time in each session.
