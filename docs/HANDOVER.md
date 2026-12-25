# Handover

Status on 2026-12-23. Read this file first in a new session, then `docs/requirements.md`.

## Where the project is

- The first code exists: `bc-client/`, a Kotlin client for port 9000 with tests. Login, live view, calendar, file
  list, playback and download work against a real RLC-822A, RLC-811A, Duo 3 PoE and
  Video Doorbell PoE.
- The Android app in `app/` has the camera list, the live grid, the single view with three qualities, playback
  (calendar, day list, timeline, seek), the MP4 download of a time range, and the add of several cameras in one step
  (search in the local network, saved logins). It was tested on two phones (Android 11
  and Android 16) with three cameras.
- Static reverse engineering of the official Reolink Android app
  (4.65.4.20261130) is done. The first test against a real camera (RLC-822A) is done too: login, live view,
  calendar, file list, playback, seek and download were captured and decrypted. See
  `docs/protocol/capture-findings-rlc-822a.md`.
- Private data about the owner's cameras and the test bench is in `.ai_local/` (untracked):
  `.ai_local/cameras.md` and `.ai_local/HANDOVER-local.md`. Read both.
- The decompiled app and the scratch files of the analysis are in `.ai_local/tmp/`
  (see `docs/official-app/apk-provenance.md` to rebuild them).

## Document map

| File | Content |
|---|---|
| `app/README.md` | The Android app: functions, build, design notes |
| `bc-client/README.md` | The Kotlin protocol client: functions, tests, limits |
| `docs/requirements.md` | Goal, priorities, constraints |
| `docs/official-app/ui-flows.md` | What the official app does on screen: live grid, quality menu, playback calendar and timeline, download of a time range |
| `docs/official-app/apk-provenance.md` | APK version, hashes, signing certificate, app layout, how to rebuild the working tree |
| `docs/official-app/java-layer.md` | Java/Kotlin layer: JNA bridge, adding a device by IP, storage, live, playback, download, zoom/focus call flows |
| `docs/official-app/react-native-layer.md` | React Native layer: settings screens, the `jsonApiPost` JSON channel, quality enum, zoom/focus |
| `docs/official-app/native-bcsdk.md` | Native SDK `libBCSDKWrapper.so`: API groups, wire header, encryption, login, connection paths, media and MP4 muxing |
| `docs/protocol/bc-message-catalog.md` | BC message IDs and XML request templates for login, live, calendar, file search, playback, seek, download by time, PTZ, zoom/focus; full 707-entry command table |
| `docs/protocol/capture-findings-rlc-822a.md` | Measured protocol behavior from a decrypted capture: encryption, stream handles, seek, download |
| `docs/official-app/cloud-endpoints.md` | Every cloud host, port and UID prefix found in the three layers. Use it for the firewall rules |
| `docs/research/baichuan-protocol.md` | Open-source knowledge of the BC protocol (reolink_aio, nvrview, neolink) and licensing |
| `docs/research/http-api-and-oss-survey.md` | HTTP API (`/cgi-bin/api.cgi`), RTSP/RTMP/FLV URLs, open-source clients, license notes |

## Main findings

1. The official app talks to cameras only through Reolink's own **BC protocol** (TCP 9000 on the LAN,
   UDP P2P through `p2p*.reolink.com` otherwise). It does not use the HTTP API, RTSP or ONVIF.
2. A device can be added **by IP address** (host, port 9000, user, password) without a cloud account.
   The app still makes cloud calls at start-up. Whether it works with them blocked is not yet tested.
3. Stream qualities: Clear = stream 0 (main), Balanced = 4 (extern), Fluent = 1 (sub).
4. Playback: a calendar with one bit per day, the day's file list in batches of up to 200 files,
   and playback by file (V1) or by time (V2), chosen by a device ability flag.
5. Download: `BCSDK_StartDownloadByTime` produces MP4 with Reolink's own muxer. The 120 s limit
   exists only in the official UI.
6. Zoom/focus: absolute position (`RemoteStartZoomFocus`, cmd 0 = zoom, 1 = focus, range from
   `GetZoomFocusInfo`), plus continuous PTZ moves. Measured on an RLC-811A: command 294 reads the positions (zoom
   0 to 28, focus 0 to 3253), command 295 moves to a position.
   White light, measured on the same camera: command 288 (`FloodlightManual`, `status` 1 or 0) switches it, and
   needs the channel in the extension (status 400 without it). The camera ignores `duration` in that request and
   switches the light off after the `duration` of command 289 (180 s). A camera without a white light also answers
   289 and accepts 288. Only `ledCtrl` in command 199 tells the difference (38 with a light, 64 without).
   Detection state, measured on an RLC-811A, a Duo 3 PoE and one more camera: after command 192 (no body), the
   camera sends command 33 (`AlarmEventList`) with the message number of the 192 request, first as a full state and
   then on each change. `status` holds `MD` or `none`, `AItype` holds names such as `people` or `vehicle`.
   Source of the request number: the protocol notes of the project nvrview (MIT or Apache 2.0).
   Two-way audio, measured on the same camera with silence only (2026-12-23): command 10 offers one format (ADPCM,
   16000 Hz, 16 bit, 1024 samples per record, mono, `FDX`). Command 201 (`TalkConfig` with that format, channel in
   the extension) opens the talk with status 200. Command 202 with message number 0, an extension with
   `binaryData` 1 and the channel, and a plain 528-byte `01wb` record carries the sound. The camera answered each of
   16 silent records with status 200. Command 11 closes the talk. A camera without a speaker gave the same answer
   to command 10, so that answer does not tell if a camera can speak. Command 199 tells the difference: the device fields `audioTalk`,
   `audioAlarm` and `audioCfg` were 1 on the RLC-811A and on a Duo 3 PoE, and 0 on a camera without a speaker
   (`audioVersion` of the channel: 31, 31 and 0). The Duo 3 PoE also offers the mode `mixAudioStream`, and its
   `ledCtrl` is 38, the same as on the RLC-811A. The app has a talk
   function since 2026-12-23. Bytes 8 to 11 of a talk record are `00 01 02 00` (source: the protocol notes of
   nvrview). The owner heard test beeps (500 Hz) from a Duo 3 PoE and from the RLC-811A on 2026-12-24,
   and saw the white light of both cameras go on. Open: speech through the phone microphone, the sound quality and the delay.
   Storage, clock, cover pictures and playback speed, measured on an RLC-510A (2026-12-25): command 102 (no body)
   gives `HddInfoList` with `capacity` in gigabytes, `remainSize` in gigabytes plus `remainSizeM` in megabytes,
   `format` and `mount`. Command 104 (no body) gives `SystemGeneral` with `timeZone`, `osdFormat`, `timeFormat`
   and the local time in `year` to `second`. Command 105 with `timeZone`, `osdFormat` and `timeFormat` as read, and
   a new time, sets the clock (status 200). Command 298
   (`CoverPreview` with `channelId`, `desc` 0, `streamType`, a time range and `frameList/frameNo` 1) gives an empty
   status 200, one stream info record, one key frame, and then status 300. The key frame had the size of the sub
   stream also for `mainStream`. `playSpeed` 4 in command 5 sent all frames and the sound of a sub stream file, and
   only key frames without sound of a main stream file. `playSpeed` 16 sent only key frames of both. The timestamps
   count the time of the recording. Sources of the request formats: reolink_aio (MIT) and the protocol notes of nvrview.
   Old play sequence, measured on an E1 Pro (2026-12-25): its file search lists no `Id`, and it answers command 5
   with an `Id` with status 400. It plays after command 13 (`FileInfo` with `channelId`, `name`, `supportSub`,
   `playSpeed`, `streamType`) and a command 5 that has the message number of that request, the start time of the
   file and no `Id`. Source of the sequence: the protocol notes of nvrview. This camera refuses command 298 with
   status 400, and it sent no detection state within 3 s after command 192.
   Pan and tilt, measured on the same camera: command 18 with `channelId`, `speed` and `command` (`left`, `right`,
   `up`, `down`) starts a turn, and `command` `stop` without `speed` stops it. Command 190 without a body lists the
   saved positions (an empty `presetList` here). Command 433 (position) gets status 400. Source of the body and of
   the speed range 1 to 64: reolink_aio (MIT).
   Light state, measured on an RLC-811A (2026-12-25): after command 192 the camera sent command 291 within some
   seconds, without a change of the light, and the client read "off" from it. The state "on" is not measured.
   Two settings, measured on an RLC-510A (2026-12-25): command 26 reads `VideoInput` and `InputAdvanceCfg`, and
   `InputAdvanceCfg/DayNight/mode` is `auto`, `color` or `blackAndWhite`. Command 25 takes the whole document
   back with one value changed. Command 208 reads `LedState`, where `lightState` (`open` or `close`) is the status
   light, and command 209 writes it in the same way. Each write got status 200, and the next read showed the new
   value. The E1 Pro and two more models answer the two reads. The writes are tested on the RLC-510A only.
   Saved positions, measured on the E1 Pro: command 19 with `presetList/preset` of `id`, `command` and
   `name`. `setPos` saves the present position, `toPos` goes to it (also without `name`), `delPos` deletes it. Each
   answer is empty with status 200, and 190 then shows the change. The body of `setPos` and `delPos` was a guess
   that the camera accepted. The id 1 was accepted. Other ids are not tested.
   Seen on this camera on 2026-12-25: commands 13, 5 and 143 got status 400 for the recordings of earlier days,
   which commands 14 and 15 still listed. A pause of 0.55 s after the seek, an open file search, and another order
   of the days did not change that. A restart with command 23 (no body, answer status 200, source: reolink_aio,
   MIT) ended it: each listed recording plays again. After the restart, the camera no longer listed the recordings
   of the week before it, and the SD card had about 0.6 GB more free space. The probable cause is a damaged
   recording index on the SD card. That is not proven. The client only reads recordings.
7. The research report on BC encryption and login is confirmed by the binary.

## Recommended technical direction

- One protocol for all three priorities: a clean-room **BC client in Kotlin** (login, live, calendar,
  file search, playback with seek, download by time). The official app uses BC for every device class,
  including doorbells and NVRs, so BC is the one protocol that each of the owner's devices must support. Video decode on the phone
  with `MediaCodec`, MP4 output with `MediaMuxer`.
- Optional quick prototype: RTSP live view with Media3 for cameras that have RTSP turned on. It gives
  a working live view in days, while the BC client is built. Do not build playback on the HTTP API:
  downloads and Range requests are unreliable on several device classes (see the HTTP report).
- Do not copy code from the official app, neolink (AGPL) or reolinkapipy (GPL).
  reolink_aio (MIT) and nvrview (MIT/Apache) can be read and ported with attribution.

## Next steps

1. **Dynamic verification**, partly done on 2026-12-22 (the "Still open" list in
   `capture-findings-rlc-822a.md` is what remains). It runs on the rooted test phone (bench details in `.ai_local/HANDOVER-local.md`).
   The open questions and the frida hook targets are at the end of `java-layer.md`,
   `native-bcsdk.md`, `react-native-layer.md` and `bc-message-catalog.md`. The quickest route:
   turn on the SDK's own XML logging with `BCSDK_SetLogLevel`, add one basic camera by IP,
   and capture TCP 9000 with `tcpdump` on the phone while you open live view, the calendar,
   a file list, playback, seek and a download.
   Use only a camera without a speaker, or do not touch talk, quick reply or siren controls.
2. **Firewall**: block the cameras from the internet. Use `cloud-endpoints.md` to recognise what
   they and the app try to reach. Give the cameras a local NTP server first, because recordings and
   the timeline depend on the camera clock. One camera in the screen recording showed a
   clock that did not match the others. Then check that local login on TCP 9000 still works.
3. **App**: sound, zoom/focus and a switch for the white light exist since 2026-12-23 (tested with an RLC-811A on Android 16). Open: a check by
   ear of the sound and its timing, ADPCM sound, and a test of zoom and focus on other models.
4. **More models**: run `LiveCameraTest` against the other cameras of the owner.
