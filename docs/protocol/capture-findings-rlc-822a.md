# Capture findings: official app and an RLC-822A

Capture of 2026-12-22. The official Android app (4.65.4.20261130) talked to one RLC-822A (firmware
v3.1.0.989_22081907) on the LAN over TCP 9000. The capture was decrypted with the camera password.
All 14,120 messages were parsed with no gap. Raw packets stay outside the repository.

The items under "Findings from our own client" come from tests of `bc-client` against the same camera on 2026-12-23.

Everything here is **measured on this one model and firmware**, except the section "Other models".

## Session

| Step | Message | Result |
|---|---|---|
| 1 | `1`, class `0x6514`, status `0xdc12`, empty body | Reply class `0x6614`, status `0xdd12`, body `Encryption` with `type` = `md5` and `nonce` (XOR encoded) |
| 2 | `1`, class `0x6414`, `LoginUser` (`userName`, `password`, `userVer` = 1) and `LoginNet` (`type` = `LAN`, `udpPort` = 0) | Status 200 with `DeviceInfo`, or 401 with `LoginErrInfo/remainTimes` |

- AES key: the first 16 characters of the uppercase hex MD5 of `<nonce>-<password>`.
  Mode: AES-128-CFB (128-bit segments), IV `0123456789abcdef`. The IV restarts for each message part.
- Header bytes 12 to 15 hold a request number. It normally grows by one per request, and the reply repeats it.
- When you add a camera by IP, the app first tries a login before it shows the password form. On this camera that
  try got 401 and `remainTimes` = 10. The new app must not send such a blind login, because of the lockout counter.
- Keepalive: message `93`, about every 6 s when nothing else is sent.

## Live view

| Quality | `streamType` | `handle` | Rate shown by the app |
|---|---|---|---|
| Clear | `mainStream` | 0 | about 8.3 Mbps |
| Balanced | `externStream` | 1024 | about 0.8 Mbps |
| Fluent | `subStream` | 256 | about 0.3 Mbps |

- Start: message `3`, `Preview` with `channelId`, `handle`, `streamType`, `policy` = `newestIFrame`.
- Stop: message `4`, `Preview` with `channelId` and `handle`.
- On a quality change, the app starts the new stream first and then stops the old one.

## Media encryption is partial

- Each media message has an `Extension` with `binaryData` = 1. `encryptLen` (`EncryptLen` in message 298) gives
  the number of payload bytes that are AES encrypted. The rest is plain.
- No `encryptLen` means that the payload is plain. The first message of a stream, the BcMedia info header
  (`1002`), is plain.
- The value depends on the frame type, and it is the same in live view, playback and download:
  I-frame (`00dc`) 1024 bytes, P-frame (`01dc`) 32 bytes, audio (`05wb`) mostly 528 bytes.
- A large frame continues in more messages. These have **no extension at all** and are plain. Nothing in them says
  that they are media, so the client must remember that the stream already started. Newer models add an extension
  (see "Other models").
- Read `encryptLen` from each message. Do not hard-code a value. Compare the element name without case.

## Recordings

1. **Calendar**: message `142`, `DayRecords` for a whole month. The reply lists only the days with recordings.
   `index` 0 is the first day of the range.
2. **File list**: `14` opens a search and returns `handle`. `15` returns a page (here at most 40 files).
   `16` closes the search. Each file has `Id` (full path on the SD card), `name`, `recordType`, size, start and end.
3. **Thumbnails**: message `298`, `CoverPreview` with a time range and `frameList`. The reply is the info header and
   the requested I-frames (about three per request here). Status 300 ends it.
4. **Playback by file**: message `5` with `Id`, `supportSub`, `playSpeed`, `streamType`. Stop with `7` and `name`.
   This model uses the by-file variant (V1).
5. **Seek**: message `123`, `ReplaySeek` with `seq` and `seekTime`. The app sends the seek **before** message `5`.
   It then stops the running playback (`7`) and opens it again (`5`).
   Media replies carry `seq` in header bytes 16 to 19, in place of status and class.
   Use this value to drop old frames after a seek. A parser that reads status and class there gets nonsense.

## Download of a time range

- Message `143`, `FileInfoList` with `channelId`, `supportSub`, `streamType`, `startTime`, `endTime`.
- Reply 1: status 200, `sizeL`, `sizeH`, `FileCount`. Then binary BcMedia messages. Status 300 marks the end.
- The app then sends `144` with an empty body.
- 120 s of the sub stream (3.26 MB) arrived in 1.6 s, much faster than real time.
- The MP4 that the app wrote: 120.99 s, H.264 High 640x360 at 15 fps, AAC-LC 16 kHz mono.

## Findings from our own client

- **`supportSub` selects the file.** It must be 0 for `mainStream`. With 1, the camera sends the 640x360 sub stream
  and reports no error, both in playback and in download.
- **The codec label is wrong in recordings.** Recorded main stream frames have the label `H264` but contain H.265.
  Live frames have the correct label. Read the codec from the first NAL unit of a key frame.
- **Playback has no end mark.** After the last frame, the camera sends nothing. The official app sends `7` by itself.
  The client must compare the received video with the length of the recording.
- **A seek works inside a running playback.** After `123`, the running stream continues with the new `seq`.
- **Playback comes about in real time, after a short burst.** The camera sends the first 8 s of the sub stream at once,
  and then one key frame interval (4 s) every 4 s. The main stream has almost no burst. A player must use the
  timestamps, and it must accept late frames.
- **A playback starts at the key frame that is nearest to the seek time**, before or after it. The key frame interval is
  4 s in the sub stream and 2 s in the main stream. Close to the end of a sub stream recording, the camera sends the
  last frames without a key frame, so there is no picture.
- **The clock in the key frames is camera local time**, in full seconds, written as if it were UTC. Other sources
  describe real UTC here. In the main stream, the time in the picture was about 2 s ahead of this clock.
- **The newest recording gets a new name while it grows.** Its end time is part of the name. A playback with the old
  `Id` fails with status 400. Read the file list again.
- **There are no recordings in the third quality.** A file search for `externStream` returns the main stream files.
- The main and the sub recording of one event start up to 3 s apart.
- A download range that covers two recordings and a 34 s gap works. The timestamps contain the gap, so an MP4 writer
  must decide what to do with it.
- A sub stream download announced more bytes than the video and audio data that arrived. Do not expect an exact match
  for the progress display.
- **Main stream downloads are much faster than real time.** The app saved 57 MB in 8 s on a phone. An earlier test from
  a PC took 24 s for 33 MB, but the network path of that PC was slow.
- **4K frames contain start codes of 3 bytes** between their slices. The MP4 writer of Android always removes 4 bytes,
  so each slice except the last one lost its last byte. Make these start codes longer before you write the frame.
- **The MP4 samples of `bc-client` match the MP4 of the official app** for the captured download: the same 1817 video
  and 1892 audio frames, and identical audio times. The video times differ by 0 to 55 ms.

## Other models

`LiveCameraTest` passed on 2026-12-23 against two more models: login, live view in three qualities, calendar, file
list, playback, seek and download.

| Model | Clear | Balanced | Fluent |
|---|---|---|---|
| RLC-811A | 3840x2160 H.265 | 896x512 H.264 | 640x360 H.264 |
| Duo 3 PoE | 7680x2160 H.265 | 2560x720 H.264 | 1536x432 H.264 |
| Video Doorbell PoE | 2560x1920 H.264 | 896x672 H.264 | 640x480 H.264 |

The doorbell was tested with the app only (share link, live view, day list, playback, download), not with `LiveCameraTest`.

- **On the Duo 3, each part of a large frame has an extension**, but without `binaryData` and `encryptLen`. It has
  `checkPos` and `checkValue`. The value is the first 4 payload bytes as a little-endian number. The payload is plain.
  A client that sees such a message as XML fails.
- The number of recordings of one day can differ by one between the two qualities (RLC-811A). Pair them by their start time.
- A range of one hour with 9 minutes of recordings (407 MB) came in about 60 s from the Duo 3.
- A phone with a Snapdragon 845 has no hardware decoder for 7680 pixels. Its software decoder is slower than the camera.
  A Snapdragon 888 decodes this size in hardware, and its live view stays less than 1 s behind the camera.

## Network behavior

- After an add by IP, all video used TCP 9000 directly to the camera.
- Local discovery: the app sends a UDP broadcast to `255.255.255.255:2000`. The cameras on the LAN answered to
  the phone's UDP port 3000. The new app can use this to find cameras without typed IP addresses. The payload is not
  decoded yet.

## Still open

- Ranges with more than 10 minutes of video.
- Zoom and focus on this model. Commands 294 and 295 are tested on an RLC-811A (see `bc-client/README.md`).
- Cameras that use playback by time (V2), and the doorbell.
- Behavior with the internet blocked.
