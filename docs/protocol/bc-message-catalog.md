# BC (Baichuan) message catalog, from the official app's native SDK

Companion to `docs/official-app/native-bcsdk.md`. Source: `libBCSDKWrapper.so` (armeabi-v7a) of the official
Reolink Android app 4.65.4 (versionCode 801), under `.ai_local/tmp/apk/unz/v7a/lib/armeabi-v7a/`. Static analysis
only. Cross-checked against `docs/research/baichuan-protocol.md` (the "research report") and reolink_aio's baichuan
module (`.ai_local/tmp/oss/reolink_aio/reolink_aio/baichuan/baichuan.py`, MIT).

Tags: **[confirmed]** read in the binary; **[inferred]**; **[open]**. "agrees" / "conflict" refer to the research
report and reolink_aio.

## Key findings

* The binary carries Reolink's own ID→name table **`g_net_cmd_map`** (707 entries, at 0x8697f8): wire command ID,
  enum name (`NET_*_V20`), internal SDK command (`E_BC_CMD_*`, from `g_bc_cmd_map` at 0x860edc) and a flag that
  marks device-pushed reports. The full table is Appendix A. [confirmed]
* **Every message ID the research report lists for our features is confirmed by name.** No conflicts for IDs our app
  needs. The only conflict found: reolink_aio sends **806/807**, which are absent from the app's table. [confirmed]
* Request bodies for live view, SD search, playback, seek, download, PTZ and zoom/focus were read from the SDK's
  XML builders (Section 3). New details versus the OSS clients: `<policy>newestIFrame</policy>` and `<preRec>` in
  `Preview`; `ReplayByTimeV2`/`ReplaySeekV2` (381/383) bodies; `searchAITrack`, `logicChnBitmap` and
  `fileRecordType` in the file search; `uid` sent only when non-empty. [confirmed]

## 1. How to read the tables

* **ID** is the u32 at header offset 4.
* **Name** is the `g_net_cmd_map` string; **SDK cmd** is the internal `E_BC_CMD_*` the SDK reports to its callers.
* **Root** is the XML element directly under `<body>` in the request the official app builds; "empty" means the
  request has no body (`simpleSndFunc*`).
* **Builder** is the C++ method that sends it (`BaichuanXxx::method`), from the immediate command ID passed to
  `xmlSndFunc*` / `simpleSndFunc*` or the lambda that builds the XML.

## 2. Catalog: commands our app needs

| ID | Name (`g_net_cmd_map`) | SDK cmd | Request root | Purpose | Builder / BCSDK API | Research report | reolink_aio |
|---:|---|---|---|---|---|---|---|
| 1 | NET_LOGIN_V20 | E_BC_CMD_LOGIN | `LoginUser` + `LoginNet` (step 2); empty (step 1, class `0x1465`, status `0xdc12`) | Login, nonce exchange | `BaichuanDevice::deviceLogin` / `BCSDK_DeviceForceOpen` | agrees (§1.4) | agrees (sends 1) |
| 2 | NET_LOGOUT_V20 | E_BC_CMD_LOGOUT | (not extracted) | Logout | `BaichuanDevice::deviceLogout` | agrees | agrees |
| 0 | NET_HEART_BEAT_V20 | — (push flag) | — | Heartbeat | — | not listed | not used |
| 93 | NET_GET_LINKTYPE_V20 | E_BC_CMD_GET_LINKTYPE | `LinkType` (`type`) | Link type; OSS keepalive | `net_link_type_s2x` | agrees (keepalive) | agrees (93) |
| 234 | NET_HEARTBEAT_PC_V20 | — | — | PC/client heartbeat | — | not listed | uses 234 for UDP keepalive; compatible |
| 3 | NET_PREVIEW_V20 | E_BC_CMD_REALPLAY | `Preview` | Start live stream | `BaichuanPreviewer::__realStreamOpen` / `BCSDK_LiveOpen` | agrees | n/a (no live in aio BC) |
| 4 | NET_PREVIEW_STOP_V20 | E_BC_CMD_STOPREALPLAY | `Preview` (`channelId`, `handle`) | Stop live stream | `BaichuanPreviewer::__realStreamClose` / `BCSDK_LiveClose` | agrees | n/a |
| 6 | NET_STREAM_HEADER_V20 | — | — | Stream header (reply side) | parser `get_stream_header_from_xmlnode` | not listed | not used |
| 17 | NET_STREAM_V20 | — | — | Stream data (reply side) | — | not listed | not used |
| 149 | NET_IFRAME_PREVIEW_V20 | E_BC_CMD_IFRAME_PREVIEW | (not extracted) | I-frame-only live | `net_iframe_preview_x2s` | not listed | not used |
| 189 | NET_REQUEST_IFRAME_V20 | E_BC_CMD_* (2523) | (not extracted) | Ask for a new keyframe | — | not listed | not used |
| 142 | NET_GET_RECFILE_DETAIL_INFO_V20 | E_BC_CMD_GET_RECFILEDATE | `DayRecords` | Days with recordings (calendar) | `BaichuanReplayer::playbackGetDates` / `BCSDK_RemoteGetRecFileDaysByChannel` | agrees | agrees (142) |
| 14 | NET_FILE_FIND_V20 | E_BC_CMD_SEARCH_RECFILES | `FileInfoList` | Open file search, returns `handle` | `BaichuanReplayer::rfsSearch` / `BCSDK_RecordFilesSearch` | agrees | agrees |
| 15 | NET_FILE_FIND_NEXT_V20 | E_BC_CMD_SEARCH_RECFILES | `FileInfoList` (`channelId`, `uid`, `searchAITrack`, `handle`) | Next page | same | agrees | agrees |
| 16 | NET_FILE_FIND_CLOSE_V20 | E_BC_CMD_SEARCH_RECFILES | `FileInfoList` (not extracted) | Close search | same | agrees | agrees |
| 808 | NET_FILE_FIND_ZIP_V20 | E_BC_CMD_SEARCH_RECFILES_ZIP | (not extracted) | Compressed ("zip") file search | `BaichuanReplayer::rfsSearchZip` / `BCSDK_RecordFilesSearchZip` | not listed | not used |
| 272 | NET_START_FIND_ALARM_VIDEO_V20 | E_BC_CMD_* (2223) | `findAlarmVideo` | Open event search | `BaichuanReplayer::rfsSearchAlarmVideos` / `BCSDK_AlarmVideosSearch` | agrees | agrees |
| 273 | NET_DO_FIND_ALARM_VIDEO_V20 | same | `findAlarmVideo` | Next page | same | agrees | agrees |
| 274 | NET_STOP_FIND_ALARM_VIDEO_V20 | same | `findAlarmVideo` | Close | same | agrees | agrees |
| 809 | NET_FIND_ALARM_VIDEO_ZIP_V20 | E_BC_CMD_* (2640) | (not extracted) | Compressed event search | `rfsSearchAlarmVideosZip` | not listed | not used |
| 492 | NET_PAGINATION_SEARCH_OPEN_V20 | 2414 | `paginationSearch` | Paged search (photos/clips) | `BaichuanPaginationExecutor::paginationSearchOpen` | agrees ("paged search") | not used |
| 493 | NET_PAGINATION_SEARCH_NEXT_V20 | 2415 | `paginationSearch` (`channel`, `handle`, `number`) | Next page | `paginationSearchOnce` | agrees | not used |
| 494 | NET_PAGINATION_SEARCH_CLOSE_V20 | 2416 | `paginationSearch` (`channel`, `handle`) | Close | `paginationSearchClose` | agrees | not used |
| 476 | NET_PAGINATION_DOWNLOAD_V20 | 2417 | `paginationDownload` | Download items of a paged search | `paginationDownload` | agrees | not used |
| 298 | NET_COVER_PREVIEW_V20 | 2241 | `CoverPreview` | Thumbnail for a time range | `BaichuanPreviewer::coverStreamOpen` | agrees | agrees (298) |
| 13 | NET_FILE_INFO_V20 | E_BC_CMD_DOWNLOAD | `FileInfoList` (`uid`, `Id`, `name`, `supportSub`) [inferred: first step of by-name playback/download] | File details before play/download | `BaichuanDownloader::downloadFileByName`, `BaichuanReplayer::playbackStreamOpen` | agrees | not used |
| 5 | NET_REPLAY_V20 | E_BC_CMD_PLAYBACKBYTIME | `Extension`(`channelId`) + `FileInfoList` | Play a recorded file | `BaichuanReplayer::playbackStreamOpen` / `BCSDK_PlaybackOpen` | agrees | not used |
| 7 | NET_REPLAY_STOP_V20 | E_BC_CMD_STOPPLAYBACKBYTIME | `FileInfoList` | Stop playback | `BaichuanReplayer::playbackStreamClose` | agrees | not used |
| 185 | NET_PAUSE_REPLAY_V20 | — | (not extracted) | Pause playback | — | not listed | not used |
| 123 | NET_REPLAY_SEEK_V20 | E_BC_CMD_REPLAY_SEEK_TIME | `ReplaySeek` | Seek in by-file playback | `BaichuanReplayer::playbackSeekTo` / `BCSDK_PlaybackSeek` | agrees | not used |
| 150 | NET_IFRAME_REPLAY_V20 | E_BC_CMD_IFRAME_REPLAY | (not extracted) | Keyframe-only replay (fast scrub) | `net_iframe_replay_x2s` | agrees ("keyframe-only") | not used |
| 381 | NET_REPLAY_BY_TIME_V20 | 2320 | `ReplayByTimeV2` | Play by time range (timeline) | `BaichuanReplayer::playbackStreamOpenV2` / `BCSDK_PlaybackOpenV2` | agrees; research had it "reported, not traced" — now confirmed | not used |
| 382 | NET_REPLAY_BY_TIME_STOP_V20 | 2321 | empty | Stop by-time playback | `playbackStreamCloseV2` / `BCSDK_PlaybackCloseV2` | agrees | not used |
| 383 | NET_REPLAY_BY_TIME_SEEK_V20 | 2322 | `ReplaySeekV2` | Seek in by-time playback | `playbackSeekToV2` / `BCSDK_PlaybackSeekV2` | agrees | not used |
| 8 | NET_DOWNLOAD_V20 | E_BC_CMD_DOWNLOAD | `FileInfoList` | Download a whole file | `BaichuanDownloader::downloadFileByName` / `BCSDK_StartDownloadFile` | agrees | not used |
| 9 | NET_DOWNLOAD_STOP_V20 | E_BC_CMD_DOWNLOAD_STOP | `FileInfoList` | Stop file download | `stopDownloadFileByName` | agrees | not used |
| 143 | NET_DOWNLOAD_CUT_V20 | 2145 | `FileInfoList` | Download a time range | `BaichuanDownloader::downloadFileByTime` / `BCSDK_StartDownloadByTime` | agrees | agrees (143) |
| 144 | NET_DOWNLOAD_CUT_STOP_V20 | 2146 | (not extracted) | Stop range download | `stopDownloadFileByTime` | agrees | agrees (144) |
| 18 | NET_PTZ_CONTROL_V20 | E_BC_CMD_PTZ_CONTROL | `PtzControl` | Pan/tilt/zoom/focus/iris motion | `BaichuanDevice::ptzControl` / `BCSDK_PTZControl` | agrees | agrees (18) |
| 294 | NET_GET_ZOOM_FOCUS_INFO_V20 | 2237 | (empty or `channelId` only, not extracted) | Read zoom/focus ranges | `BCSDK_RemoteGetZoomFocusInfo`; reply parser `net_zoom_focus_info_x2s` | agrees | agrees (294) |
| 295 | NET_START_ZOOM_FOCUS_V20 | 2238 | `StartZoomFocus` | Move zoom or focus to a position | `net_start_zoom_focus_s2x` / `BCSDK_RemoteStartZoomFocus` | agrees | agrees (295) |
| 812 | NET_GET_ZOOM_INFO_V20 | 2646 | — | Optical zoom factor (read) [inferred] | `BCSDK_RemoteGetZoomMultiple` [inferred] | not listed | not used |
| 813 | NET_SET_ZOOM_V20 | 2647 | `zoomInfo` (`zoomMultiple` float) [inferred link] | Set zoom factor | `net_set_zoom_multiple_s2x` | not listed | not used |
| 224 / 225 | NET_GET/SET_AUTO_FOCUS_V20 | — / 2178 | — | Continuous autofocus on/off | `net_ptz_auto_focus_*` | not listed (nvrview "reported") | agrees (224, 225) |
| 707 / 708 | NET_GET/SET_AF_MODE_CFG_V20 | 2578 / 2579 | — | AF mode | — | not listed | not used |
| 709 | NET_MANUAL_FOCUS_V20 | 2580 | — | Manual focus | `BCSDK_RemoteSetPtzManualFocus` [inferred] | not listed | not used |
| 433 | NET_GET_PTZ_CUR_POS_V20 | 2367 | — | PTZ position | — | agrees | agrees (433) |
| 109 | NET_SNAP_V20 | 2159 | `Snap` | JPEG snapshot | `BaichuanDownloader::downloadSnap` | agrees | agrees (109) |
| 151 | NET_GET_DEVABILITY_V20 | E_BC_CMD_GET_ABILITY | — | Per-user abilities | — | agrees | agrees (151) |
| 199 | NET_GET_SUPPORT_V20 | E_BC_CMD_GET_ABILITY | — | `<Support>` capabilities | — | agrees | agrees (199) |
| 146 | NET_GET_ENC_CAPABILITY_V20 | E_BC_CMD_GET_ENC_PROFILE | — | Encoder table (resolutions per stream) | `BaichuanDownloader::remoteGetEncTable` | research lists 146 as `StreamInfoList` via nvrview — agrees on ID | agrees (146) |
| 104 | NET_GET_SYSGENERAL_CFG_V20 | E_BC_CMD_GET_SYS | — | Time zone, device time | — | agrees | agrees (104) |
| 102 | NET_GET_HDD_CFG_V20 | E_BC_CMD_GET_HDD_CFG | — | SD/HDD state | — | agrees | agrees (102) |
| 31 / 33 | NET_SET_ALARM_V20 / NET_ALARM_V20 | — / 2144 (push) | — | Subscribe / alarm event push | — | agrees | agrees |
| 506 / 507 / 508 | NET_SET/GET_RECORD_ENC_CFG_V20, NET_SET_RECORD_DECRYPT_KEY_V20 | 2441 / 2442 / 2432 | — | SD-card record encryption | `rec_dec_key_dismatch_handle` | not listed | not used |

Note on 146: the table names it `NET_GET_ENC_CAPABILITY_V20`; nvrview calls its reply `StreamInfoList`. There is no
other stream-info command in the table; `StreamInfoList` also arrives in the login reply. [confirmed table; reply
content inferred]

Out of our scope but present: talk 10/11/201/202/12, siren and audio (349/350, 619), light (288–290), push (124/125,
218/219), cloud (235–239, 268–271), NAS, timelapse (319–330), AI (299/300, 342–344, 750–759, 854–859).

## 3. Request templates (from the SDK's builders)

All bodies start with the XML declaration `<?xml version="1.0" encoding="UTF-8" ?>` and a `<body>` root; each
top element carries `version="1.1"`. Element order is as built. Element names are exact; values are placeholders.
Source for each: the lambda listed in `.ai_local/tmp/agent-native/xmlseq_all.txt` (address in brackets).
[confirmed unless marked]

**Login (1)**, `BaichuanDevice::deviceLogin` [0x2fb2de]:
```xml
<LoginUser version="1.1"><userName>H(user+nonce)</userName><password>H(pass+nonce)</password><userVer>1</userVer></LoginUser>
<LoginNet version="1.1"><type>LAN</type><udpPort>0</udpPort></LoginNet>
```
Optional `<authType>authLogin</authType>` inside `LoginUser` for auth-code login.

**Preview (3)** [0x389490]; stop (4) has only `channelId` and `handle`:
```xml
<Preview version="1.1"><channelId>0</channelId><handle>0</handle><streamType>mainStream</streamType><policy>newestIFrame</policy>[<preRec>1</preRec>]</Preview>
```
`streamType` from the table `mainStream`/`subStream`/`mobileStream`/`externStream`/`featureTrack` (index 0/1/2/4/6).
`policy` is always sent; `preRec` only when a flag in `BC_STREAM_PARAM` is set. The value of `handle` comes
from the stream parameter (nvrview: tier << 8 | channel) [inferred].

**DayRecords (142)** [0x38ec70 and `net_day_records_s2x` 0x3d8f68]:
```xml
<DayRecords version="1.1">[<fileType>jpg</fileType>]
  <startTime><year/><month/><day/><hour/><minute/><second/></startTime>
  <endTime>…same…</endTime>
  <DayRecordList> per channel: channel, stream fields, <uid/> and <dayType><index/><type>alarm|…</type></dayType> (reply side) </DayRecordList>
</DayRecords>
```
`fileType jpg` appears only for photo searches [inferred: conditional branch]. Child names of the per-channel item
were not all resolved statically [open].

**File search open (14)** [helper 0x390388, called from the `rfsSearch` session lambda 0x38fde4]:
```xml
<FileInfoList version="1.1"><FileInfo>
  [<uid>…</uid>]<searchAITrack>0</searchAITrack><channelId>0</channelId><logicChnBitmap>…</logicChnBitmap>
  <streamType>mainStream</streamType>[<fileType>jpg</fileType>]
  <fileRecordType>…comma list of manual, sched, io, md, people, face, vehicle, dog_cat, visitor, other, package…</fileRecordType>
  … time range (not extracted; reolink_aio and nvrview use startTime/endTime) …
</FileInfo></FileInfoList>
```
`uid` is added only when non-empty (`strlen` check). The record types are joined with `"%s, %s"`. [confirmed
names; how the list is nested is open]

**File search next (15)**: `<FileInfoList version="1.1"><FileInfo><channelId/>[<uid/>]<searchAITrack/><handle/></FileInfo></FileInfoList>`.

**findAlarmVideo (272–274)** [`net_find_alarm_video_s2x` 0x3da1dc]: `channelId`, `destination`, `fileHandle`,
`uid`, `logicChnBitmap`, `streamType` (int), `recordStream`, `notSearchVideo`, `startTime`, `endTime`, `mode`,
`yoloWorldTypeList/subType`, `textOfPicture`, `encoderVersion`, `textFeature`, `filterList/item`, `category`,
`eventAlarmType` with values such as `md`, `pir`, `other`.

**Play a file (5)** [0x391e84]: an Extension `<Extension version="1.1"><channelId/></Extension>` and
`<FileInfoList version="1.1"><FileInfo><channelId/><Id/>[<uid/>]<supportSub/><playSpeed/></FileInfo></FileInfoList>`.
A second variant (same lambda, other step) starts `<FileInfo><uid/><channelId/><supportSub/>…` [rest open].
**Stop (7)** [0x3929d0]: `<FileInfo><uid/><channelId/><name/><streamType/><Id/></FileInfo>`.

**ReplaySeek (123)** [0x38fb58]:
```xml
<ReplaySeek version="1.1"><channelId/><seq/><seekTime><year/><month/><day/><hour/><minute/><second/></seekTime></ReplaySeek>
```

**ReplayByTimeV2 (381)** [0x38f058]:
```xml
<ReplayByTimeV2 version="1.1"><seq/><startTime>…</startTime><sOffset/><eOffset/><endTime>…</endTime><playSpeed/> … </ReplayByTimeV2>
```
followed by a duration list built from `BC_PLAYBACK_DURATIONS` [open].

**ReplaySeekV2 (383)** [0x38f670]: `seq`, `seekTime{…}`, `durationList` with dated items carrying `uid`,
`logicChnBitmap`, `offsetOfStart`, `offsetOfEnd` [partly open].

**Download a time range (143)** [0x377f58]:
```xml
<FileInfoList version="1.1"><FileInfo>
  [<uid/>]<logicChnBitmap/><channelId/><supportSub/><streamType/>
  <startTime><year/><month/><day/><hour/><minute/><second/></startTime>
  <endTime>…</endTime>
</FileInfo></FileInfoList>
```

**Download a file (13 → 8)** [0x377614]: step A `<FileInfo>[<uid/>]<Id/><name/><supportSub/></FileInfo>`; step B
adds `<channelId/>` and `<streamType/>`. **Stop (9)** [0x377cc0]: `<FileInfo><uid/><name/><Id/><supportSub/><streamType/></FileInfo>`.

**CoverPreview (298)** [0x3898d4]: `destination`, `channelId`, `uid`, `logicChnBitmap`, `desc`, `streamType`,
`startTime`, `endTime`, `frameList/frameNo`.

**PtzControl (18)** [0x2ff588]: `<PtzControl version="1.1"><channelId/><speed/><command/>[<patrolId/>][<tag/>]</PtzControl>`.
Command words (`net_get_ptz_cmd`): `stop`, `left`, `right`, `up`, `down`, `leftUp`, `leftDown`, `rightUp`,
`rightDown`, `irisDec`, `irisInc`, `zoomDec`, `zoomInc`, `focusDec`, `focusInc`, `setPos`, `delPos`, `toPos`,
`auto`, `highSpeed`, `startPatrol`, `stopPatrol`, `clearPatrol`, `enablePattern`, `startPattern`,
`stopPattern`, `startSavePattern`, `stopSavePattern`, `cleanPattern`, `lock`, `unlock`.

**StartZoomFocus (295)** [`net_start_zoom_focus_s2x` 0x3d5244]:
```xml
<StartZoomFocus version="1.1"><channelId/><command>zoomPos|focusPos</command><movePos/></StartZoomFocus>
```
Reply to 294 (`net_zoom_focus_info_x2s`): `zoom` and `focus`, each with `maxPos`, `minPos`, `curPos`.

**Snap (109)** [0x378308]: `<Snap version="1.1"><channelId/><logicChannel/><time/><fullFrame/><streamType>main</streamType></Snap>`.

**paginationSearch (492)** [0x386810]: `channel`, `order` (`desc`), `fileType` (`photoReplay`), `alarmInTypes`,
`animalTypes`, `startTime`, `endTime`.

## 4. Cross-check summary

| Item | Native SDK | Research report | reolink_aio | Verdict |
|---|---|---|---|---|
| IDs 1, 2, 3, 4, 5, 7, 8, 9, 13, 14–16, 18, 19, 31, 33, 93, 102, 104, 109, 123, 142, 143, 144, 146, 150, 151, 190, 199, 201, 202, 272–274, 294, 295, 298, 381–383, 433, 476, 492–494 | named in `g_net_cmd_map` | same IDs and purposes | same where used | **agree** |
| 10 / 11 | `NET_GET_TALK_ABILITY_V20` / `NET_TALK_CLOSE_V20` | "TalkAbility / TalkReset" | 10 | agree (reset = close) |
| 234 | `NET_HEARTBEAT_PC_V20` | not listed | "UDP keep alive" | agree in spirit |
| 806 / 807 | **absent** from the table (it jumps 805 → 808) | not listed | sent by reolink_aio | **conflict / unknown**: not used by this app version |
| Header class/status values | `0x6514dc12` login probe, `0x6414xxxx` modern, reply class `0x6614`; encryption version = low byte of reply status | same | same | agree |
| Encryption | XOR key, AES-CFB128 per call, IV `0123456789abcdef`, key from MD5(nonce-password) | same | same | agree |
| Extension fields | `encryptLen`, **`encryptPos`**, `compressType`, `rawSize`, `checkPos`, `checkValue` | `encryptLen` only | `encryptLen` only | **new** in the SDK |
| `Preview` body | adds `policy=newestIFrame`, optional `preRec` | not mentioned | not used | **new** |
| Reverse magic `0x0fedcba0` | accepted on receive | accepted | accepted | agree |
| Magic `0x0abcabc0` | routed to HTTP sender | not mentioned | not mentioned | **new**, purpose open |

## 5. Open questions / verify dynamically

1. The missing parts of the 14 open body (time range, record-type nesting) and of 381/383 duration lists: enable
   the SDK's own XML logging (`BCSDK_SetLogLevel`, or hook `_Z7SDK_LOGjPKcS0_z`) and capture one search and one
   timeline playback in the official app.
2. Whether standalone cameras (not NVRs) accept 381/383; whether the official app uses 5/123 or 381/383 for a
   camera's SD card. Hook `_ZN16BaichuanReplayer20playbackStreamOpenV2EP22BC_PLAYBACK_BY_TM_INFO` and
   `_ZN16BaichuanReplayer18playbackStreamOpenEP16BC_PLAYBACK_INFOPKci`.
3. Which body the app sends for 16, 144 and 294 (built by helpers the static extractor did not reach).
4. Real values of `handle` in `Preview` for main/extern/sub on the user's cameras.
5. 806/807 (reolink_aio): never sent by this app? Watch with a hook on `xmlSndFunc*`/`simpleSndFunc*`.

## Appendix A: `g_net_cmd_map` (all 707 entries)

Columns: wire ID; name; internal SDK command and its `g_bc_cmd_map` name (0 = none); "push" = the fourth field is 1,
which marks device-initiated reports [inferred meaning, consistent with the names].

| ID | `g_net_cmd_map` name | SDK cmd | SDK cmd name | push |
|---:|---|---:|---|:---:|
| 0 | NET_HEART_BEAT_V20 |  |  | yes |
| 1 | NET_LOGIN_V20 | 2087 | E_BC_CMD_LOGIN |  |
| 2 | NET_LOGOUT_V20 | 2088 | E_BC_CMD_LOGOUT |  |
| 3 | NET_PREVIEW_V20 | 2089 | E_BC_CMD_REALPLAY |  |
| 4 | NET_PREVIEW_STOP_V20 | 2090 | E_BC_CMD_STOPREALPLAY |  |
| 5 | NET_REPLAY_V20 | 2094 | E_BC_CMD_PLAYBACKBYTIME |  |
| 6 | NET_STREAM_HEADER_V20 |  |  |  |
| 7 | NET_REPLAY_STOP_V20 | 2095 | E_BC_CMD_STOPPLAYBACKBYTIME |  |
| 8 | NET_DOWNLOAD_V20 | 2096 | E_BC_CMD_DOWNLOAD |  |
| 9 | NET_DOWNLOAD_STOP_V20 | 2097 | E_BC_CMD_DOWNLOAD_STOP |  |
| 10 | NET_GET_TALK_ABILITY_V20 | 2157 | E_BC_CMD_GET_TALK_ABILITY |  |
| 11 | NET_TALK_CLOSE_V20 | 2156 | E_BC_CMD_TALK_CLOSE |  |
| 12 | NET_TALK_STREAM_V20 |  |  |  |
| 13 | NET_FILE_INFO_V20 | 2096 | E_BC_CMD_DOWNLOAD |  |
| 14 | NET_FILE_FIND_V20 | 2113 | E_BC_CMD_SEARCH_RECFILES |  |
| 15 | NET_FILE_FIND_NEXT_V20 | 2113 | E_BC_CMD_SEARCH_RECFILES |  |
| 16 | NET_FILE_FIND_CLOSE_V20 | 2113 | E_BC_CMD_SEARCH_RECFILES |  |
| 17 | NET_STREAM_V20 |  |  |  |
| 18 | NET_PTZ_CONTROL_V20 | 2108 | E_BC_CMD_PTZ_CONTROL |  |
| 19 | NET_PTZ_PRESET_V20 |  |  |  |
| 20 | NET_PTZ_CRUISE_V20 | 2129 | E_BC_CMD_SET_CRUISE |  |
| 21 | NET_PTZ_TRACK_V20 |  |  |  |
| 22 | NET_FORMATDISK_V20 |  |  |  |
| 23 | NET_REBOOT_V20 | 2101 | E_BC_CMD_REBOOT |  |
| 24 | NET_SHUTDOWN_V20 | 2105 | E_BC_CMD_SHUTDOWN |  |
| 25 | NET_SETVEDIOPARAM_V20 | 2004 | E_BC_CMD_SET_COLOR |  |
| 26 | NET_GETVEDIOPARAM_V20 | 2003 | E_BC_CMD_GET_COLOR |  |
| 27 | NET_GETALARMOUT_V20 |  |  |  |
| 28 | NET_SETALARMOUT_V20 |  |  |  |
| 29 | NET_STARTMANREC_V20 |  |  |  |
| 30 | NET_STOPMANREC_V20 |  |  |  |
| 31 | NET_SET_ALARM_V20 |  |  |  |
| 32 | NET_STOP_ALARM_V20 |  |  |  |
| 33 | NET_ALARM_V20 | 2144 | E_BC_CMD_ALARM_REPORT | yes |
| 34 | NET_SET_DECODER_V20 | 2058 | E_BC_CMD_SET_PTZCFG |  |
| 35 | NET_GET_DECODER_V20 | 2057 | E_BC_CMD_GET_PTZCFG |  |
| 36 | NET_SET_NETPORT_CFG_V20 |  |  |  |
| 37 | NET_GET_NETPORT_CFG_V20 |  |  |  |
| 38 | NET_GET_NTPCFG_V20 | 2043 | E_BC_CMD_GET_NTPCFG |  |
| 39 | NET_SET_NTPCFG_V20 | 2044 | E_BC_CMD_SET_NTPCFG |  |
| 40 | NET_GET_DDNSCFG_V20 | 2045 | E_BC_CMD_GET_DDNSCFG |  |
| 41 | NET_SET_DDNSCFG_V20 | 2046 | E_BC_CMD_SET_DDNSCFG |  |
| 42 | NET_GET_EMAILCFG_V20 | 2017 | E_BC_CMD_GET_EMAIL |  |
| 43 | NET_SET_EMAILCFG_V20 | 2018 | E_BC_CMD_SET_EMAIL |  |
| 44 | NET_GET_OSD_CFG_V20 | 2001 | E_BC_CMD_GET_OSD |  |
| 45 | NET_SET_OSD_CFG_V20 | 2002 | E_BC_CMD_SET_OSD |  |
| 46 | NET_GET_MD_CFG_V20 | 2007 | E_BC_CMD_GET_MOTION |  |
| 47 | NET_SET_MD_CFG_V20 | 2008 | E_BC_CMD_SET_MOTION |  |
| 48 | NET_GET_HIDE_ALARM_CFG_V20 | 2009 | E_BC_CMD_GET_BLIND |  |
| 49 | NET_SET_HIDE_ALARM_CFG_V20 | 2010 | E_BC_CMD_SET_BLIND |  |
| 50 | NET_GET_VIDEO_LOST_CFG_V20 | 2005 | E_BC_CMD_GET_VILOST |  |
| 51 | NET_SET_VIDEO_LOST_CFG_V20 | 2006 | E_BC_CMD_SET_VILOST |  |
| 52 | NET_GET_SHELTER_CFG_V20 | 2011 | E_BC_CMD_GET_COVER |  |
| 53 | NET_SET_SHELTER_CFG_V20 | 2012 | E_BC_CMD_SET_COVER |  |
| 54 | NET_GET_RECORD_V20 | 2027 | E_BC_CMD_GET_ADVRECORD |  |
| 55 | NET_SET_RECORD_V20 | 2028 | E_BC_CMD_SET_ADVRECORD |  |
| 56 | NET_GET_COMPRESSIONCFG_V20 | 2019 | E_BC_CMD_GET_COMPRESS |  |
| 57 | NET_SET_COMPRESSIONCFG_V20 | 2020 | E_BC_CMD_SET_COMPRESS |  |
| 58 | NET_GET_USERCFG_V20 | 2068 | E_BC_CMD_GET_USERCFG |  |
| 59 | NET_SET_USERCFG_V20 | 2069 | E_BC_CMD_SET_USERCFG |  |
| 60 | NET_GET_ALARMINCFG_V20 | 2075 | E_BC_CMD_GET_ALARMINCFG |  |
| 61 | NET_SET_ALARMINCFG_V20 | 2076 | E_BC_CMD_SET_ALARMINCFG |  |
| 62 | NET_GET_ALARMOUTCFG_V20 | 2077 | E_BC_CMD_GET_ALARMOUTCFG |  |
| 63 | NET_SET_ALARMOUTCFG_V20 | 2078 | E_BC_CMD_SET_ALARMOUTCFG |  |
| 64 | NET_GET_PTZCRUISE_V20 | 2128 | E_BC_CMD_GET_CRUISE |  |
| 65 | NET_EXPORT_CFG_V20 | 2099 | E_BC_CMD_EXPORT |  |
| 66 | NET_IMPORT_CFG_V20 | 2100 | E_BC_CMD_IMPORT |  |
| 67 | NET_UPDATE_DEV_V20 | 2091 | E_BC_CMD_UPGRADE |  |
| 68 | NET_GET_FTPCFG_V20 | 2064 | E_BC_CMD_GET_FTPCFG |  |
| 69 | NET_SET_FTPCFG_V20 | 2065 | E_BC_CMD_SET_FTPCFG |  |
| 70 | NET_GET_FTPTASK_V20 | 2066 | E_BC_CMD_GET_FTPTASK |  |
| 71 | NET_SET_FTPTASK_V20 | 2067 | E_BC_CMD_SET_FTPTASK |  |
| 72 | NET_GET_IPFILTER_V20 | 2047 | E_BC_CMD_GET_IPFILTER |  |
| 73 | NET_SET_IPFILTER_V20 | 2048 | E_BC_CMD_SET_IPFILTER |  |
| 74 | NET_GET_3GCFG_V20 |  |  |  |
| 75 | NET_SET_3GCFG_V20 |  |  |  |
| 76 | NET_GET_LOCAL_LINK_V20 | 2037 | E_BC_CMD_GET_LOCAL |  |
| 77 | NET_SET_LOCAL_LINK_V20 | 2038 | E_BC_CMD_SET_LOCAL |  |
| 78 | NET_VEDIO_PARAM_V20 |  |  | yes |
| 79 | NET_PTZ_PARAM_V20 | 2057 | E_BC_CMD_GET_PTZCFG | yes |
| 80 | NET_GET_VERSION_V20 | 2023 | E_BC_CMD_GET_VERSION |  |
| 81 | NET_GET_RECSCHEDULE_V20 | 2029 | E_BC_CMD_GET_RECORDSCHED |  |
| 82 | NET_SET_RECSCHEDULE_V20 | 2030 | E_BC_CMD_SET_RECORDSCHED |  |
| 83 | NET_GET_HDDFULLCFG_V20 | 2049 | E_BC_CMD_GET_HDDFULL_EXPCFG |  |
| 84 | NET_SET_HDDFULLCFG_V20 | 2050 | E_BC_CMD_SET_HDDFULL_EXPCFG |  |
| 85 | NET_GET_HDDERRCFG_V20 | 2051 | E_BC_CMD_GET_HDDERR_EXPCFG |  |
| 86 | NET_SET_HDDERRCFG_V20 | 2052 | E_BC_CMD_SET_HDDERR_EXPCFG |  |
| 87 | NET_GET_NETDISCONCFG_V20 | 2053 | E_BC_CMD_GET_NETDISCONNECT_EXPCFG |  |
| 88 | NET_SET_NETDISCONCFG_V20 | 2054 | E_BC_CMD_SET_NETDISCONNECT_EXPCFG |  |
| 89 | NET_GET_IPCONFLICTCFG_V20 | 2055 | E_BC_CMD_GET_IPCONFLICT_EXPCFG |  |
| 90 | NET_SET_IPCONFLICTCFG_V20 | 2056 | E_BC_CMD_SET_IPCONFLICT_EXPCFG |  |
| 91 | NET_GET_OUTPUTCFG_V20 | 2056 | E_BC_CMD_SET_IPCONFLICT_EXPCFG |  |
| 92 | NET_SET_OUTPUTCFG_V20 | 2026 | E_BC_CMD_SET_OUTPUT |  |
| 93 | NET_GET_LINKTYPE_V20 | 2033 | E_BC_CMD_GET_LINKTYPE |  |
| 94 | NET_SET_LINKTYPE_V20 | 2034 | E_BC_CMD_SET_LINKTYPE |  |
| 95 | NET_GET_PPPOECFG_V20 | 2035 | E_BC_CMD_GET_PPPOECFG |  |
| 96 | NET_SET_PPPOECFG_V20 | 2036 | E_BC_CMD_SET_PPPOECFG |  |
| 97 | NET_GET_UPNPSTATE_V20 | 2039 | E_BC_CMD_GET_UPNPSTATE |  |
| 98 | NET_SET_UPNPSTATE_V20 | 2040 | E_BC_CMD_SET_UPNPSTATE |  |
| 99 | NET_SET_RESTORE_V20 | 2103 | E_BC_CMD_RESTORE |  |
| 100 | NET_SET_AUTO_REBOOT_CFG_V20 | 2061 | E_BC_CMD_GET_AUTOREBOOT_CFG |  |
| 101 | NET_GET_AUTO_REBOOT_CFG_V20 | 2062 | E_BC_CMD_SET_AUTOREBOOT_CFG |  |
| 102 | NET_GET_HDD_CFG_V20 | 2060 | E_BC_CMD_GET_HDD_CFG |  |
| 103 | NET_INIT_HDD_V20 | 2059 | E_BC_CMD_INIT_HDD |  |
| 104 | NET_GET_SYSGENERAL_CFG_V20 | 2021 | E_BC_CMD_GET_SYS |  |
| 105 | NET_SET_SYSGENERAL_CFG_V20 |  |  |  |
| 106 | NET_GET_DST_CFG_V20 | 2015 | E_BC_CMD_GET_DST |  |
| 107 | NET_SET_DST_CFG_V20 | 2016 | E_BC_CMD_SET_DST |  |
| 108 | NET_GET_LOG_V20 | 2098 | E_BC_CMD_GETLOG |  |
| 109 | NET_SNAP_V20 | 2159 | E_BC_CMD_SNAP |  |
| 110 | NET_GET_DEF_OSD_CFG_V20 | 2329 | E_BC_CMD_GET_DEF_OSD_CFG |  |
| 111 | NET_GET_DEF_INPUT_CFG_V20 |  |  |  |
| 112 | NET_GET_DEF_ENC_CFG_V20 | 2294 | E_BC_CMD_GET_DEFAULT_COMPRESS |  |
| 113 | NET_GET_DEF_MD_CFG_V20 |  |  |  |
| 114 | NET_GET_UID_CFG_V20 | 2122 | E_BC_CMD_GET_UID |  |
| 115 | NET_GET_WIFI_SIGNAL_V20 | 2162 | E_BC_CMD_GET_WIFI_SIGNAL |  |
| 116 | NET_GET_WIFI_INFO_V20 | 2073 | E_BC_CMD_GET_WIFI_INFO |  |
| 117 | NET_SET_WIFI_INFO_V20 | 2074 | E_BC_CMD_SET_WIFI_INFO |  |
| 118 | NET_GET_BOOTPWD_STATE_V20 | 2079 | E_BC_CMD_GET_BOOTPWD_STATE |  |
| 119 | NET_SET_BOOTPWD_STATE_V20 | 2080 | E_BC_CMD_SET_BOOTPWD_STATE |  |
| 120 | NET_GET_USER_ONLINE_V20 | 2070 | E_BC_CMD_GET_USER_ONLINE |  |
| 121 | NET_SET_USER_ONLINE_V20 | 2071 | E_BC_CMD_SET_USER_ONLINE |  |
| 122 | NET_INFO_PERFORMANCE_V20 | 2063 | E_BC_CMD_GET_PERFORMANCE |  |
| 123 | NET_REPLAY_SEEK_V20 | 2072 | E_BC_CMD_REPLAY_SEEK_TIME |  |
| 124 | NET_PUSH_ADD_V20 | 2109 | E_BC_CMD_PUSH_ADD |  |
| 125 | NET_PUSH_DEL_V20 | 2110 | E_BC_CMD_PUSH_DEL |  |
| 126 | NET_GET_FW_STATE_V20 |  |  |  |
| 127 | NET_GET_NETSTATUS_V20 |  |  |  |
| 128 | NET_GET_STREAMTABLE_V20 |  |  |  |
| 129 | NET_MULTI_CMD_V20 |  |  |  |
| 130 | NET_GET_RTSP_V20 |  |  |  |
| 131 | NET_GET_ALARMSTATE_V20 |  |  |  |
| 132 | NET_GET_DEF_ISP_CFG_V20 | 2130 | E_BC_CMD_GET_DEFAULT_CAMERA |  |
| 133 | NET_GET_RFSENSOR_CFG_V20 | 2111 | E_BC_CMD_GET_RFSENSOR |  |
| 134 | NET_SET_RFSENSOR_CFG_V20 | 2112 | E_BC_CMD_SET_RFSENSOR |  |
| 135 | NET_GET_VSALARM_CFG_V20 |  |  |  |
| 136 | NET_SET_VSALARM_CFG_V20 |  |  |  |
| 137 | NET_GET_FDALARM_CFG_V20 |  |  |  |
| 138 | NET_SET_FDALARM_CFG_V20 |  |  |  |
| 139 | NET_GET_IDALARM_CFG_V20 |  |  |  |
| 140 | NET_SET_IDALARM_CFG_V20 |  |  |  |
| 141 | NET_EMAIL_TEST_V20 | 2104 | E_BC_CMD_EMAILTEST |  |
| 142 | NET_GET_RECFILE_DETAIL_INFO_V20 | 2102 | E_BC_CMD_GET_RECFILEDATE |  |
| 143 | NET_DOWNLOAD_CUT_V20 | 2145 | E_BC_CMD_DOWNLOAD_CUT |  |
| 144 | NET_DOWNLOAD_CUT_STOP_V20 | 2146 | E_BC_CMD_DOWNLOAD_CUT_STOP |  |
| 145 | NET_CHANNEL_INFO_REPORT_V20 | 2119 | E_BC_CMD_CAMERA_STATE | yes |
| 146 | NET_GET_ENC_CAPABILITY_V20 | 2024 | E_BC_CMD_GET_ENC_PROFILE |  |
| 147 | NET_GET_WEB_WIDGET_V20 |  |  |  |
| 148 | NET_DELAY_REBOOT_V20 |  |  |  |
| 149 | NET_IFRAME_PREVIEW_V20 | 2117 | E_BC_CMD_IFRAME_PREVIEW |  |
| 150 | NET_IFRAME_REPLAY_V20 | 2118 | E_BC_CMD_IFRAME_REPLAY |  |
| 151 | NET_GET_DEVABILITY_V20 | 2116 | E_BC_CMD_GET_ABILITY |  |
| 185 | NET_PAUSE_REPLAY_V20 |  |  |  |
| 186 | NET_QUERY_ONLINE_UPGRADE_INFO_V20 |  |  |  |
| 187 | NET_QUERY_ONLINE_UPGRADE_PROCEED_V20 |  |  |  |
| 188 | NET_SET_DEVABILITY_V20 |  |  |  |
| 189 | NET_REQUEST_IFRAME_V20 | 2523 | E_BC_CMD_REQUEST_KEY_FRAME |  |
| 190 | NET_GET_PTZ_PRESET_V20 | 2126 | E_BC_CMD_GET_PRESET |  |
| 191 | NET_ONLINE_UPDATE_V20 | 2123 | E_BC_CMD_ONLINE_UPDATE |  |
| 192 | NET_START_ALARM_REPORT_V20 | 2142 | E_BC_CMD_START_ALARM_REPORT |  |
| 193 | NET_STOP_ALARM_REPORT_V20 | 2143 | E_BC_CMD_STOP_ALARM_REPORT |  |
| 194 | NET_FTP_TEST_V20 | 2134 | E_BC_CMD_FTP_TEST |  |
| 195 | NET_GET_AUTO_UPDATE_STATE_V20 | 2163 | E_BC_CMD_GET_AUTO_UPDATE |  |
| 196 | NET_SET_AUTO_UPDATE_STATE_V20 | 2164 | E_BC_CMD_SET_AUTO_UPDATE |  |
| 197 | NET_GET_ONLINE_NEW_FW_V20 | 2165 | E_BC_CMD_GET_ONLINE_NEW_FIRMWARE |  |
| 198 | NET_GET_SCAN_AP_V20 | 2135 | E_BC_CMD_GET_SCAN_AP |  |
| 199 | NET_GET_SUPPORT_V20 | 2116 | E_BC_CMD_GET_ABILITY |  |
| 200 | NET_WIFI_TEST_V20 | 2133 | E_BC_CMD_WIFI_TEST |  |
| 201 | NET_TALK_OPEN_V20 | 2155 | E_BC_CMD_TALK_OPEN |  |
| 202 | NET_TALK_FDX_STREAM_V20 |  |  |  |
| 203 | NET_TALK_HDX_CHOOSE_SENDER_V20 |  |  |  |
| 204 | NET_TALK_HDX_CLIENT_STREAM_V20 |  |  |  |
| 205 | NET_TALK_HDX_SERVER_STREAM_V20 |  |  |  |
| 206 | NET_GET_CAMERA_CFG_V20 | 2149 | E_BC_CMD_GET_CAMERA_CFG |  |
| 207 | NET_SET_CAMERA_CFG_V20 | 2150 | E_BC_CMD_SET_CAMERA_CFG |  |
| 208 | NET_GET_LED_STATE_V20 | 2151 | E_BC_CMD_GET_LED_STATE |  |
| 209 | NET_SET_LED_STATE_V20 | 2152 | E_BC_CMD_SET_LED_STATE |  |
| 210 | NET_GET_PTOP_CFG_V20 | 2153 | E_BC_CMD_GET_PTOP_CFG |  |
| 211 | NET_SET_PTOP_CFG_V20 | 2154 | E_BC_CMD_SET_PTOP_CFG |  |
| 212 | NET_GET_RF_CFG_V20 | 2172 | E_BC_CMD_GET_RF_CFG |  |
| 213 | NET_SET_RF_CFG_V20 |  |  |  |
| 214 | NET_RF_MATCH_V20 |  |  |  |
| 215 | NET_RF_MATCH_CANCEL_V20 |  |  |  |
| 216 | NET_SET_EMAILTASK_V20 | 2169 | E_BC_CMD_SET_EMAIL_TASK |  |
| 217 | NET_GET_EMAILTASK_V20 | 2168 | E_BC_CMD_GET_EMAIL_TASK |  |
| 218 | NET_SET_PUSHTASK_V20 | 2171 | E_BC_CMD_SET_PUSH_TASK |  |
| 219 | NET_GET_PUSHTASK_V20 | 2170 | E_BC_CMD_GET_PUSH_TASK |  |
| 220 | NET_START_RTMP_STREAM_V20 | 2166 | E_BC_CMD_RTMP_START |  |
| 221 | NET_STOP_RTMP_STREAM_V20 | 2167 | E_BC_CMD_RTMP_STOP |  |
| 222 | NET_AF_LEARNING_V20 |  |  |  |
| 223 | NET_FMT_HDD_NOREBOOT_V20 |  |  |  |
| 224 | NET_GET_AUTO_FOCUS_V20 |  |  |  |
| 225 | NET_SET_AUTO_FOCUS_V20 | 2178 | E_BC_CMD_SET_AUTO_FOCUS |  |
| 226 | NET_GET_BATTERY_ELECTRICITY_V20 | 2174 | E_BC_CMD_GET_BATTERY_ELECTRICITY |  |
| 227 | NET_GET_ONLINE_UPGRADE_STATE_V20 | 2176 | E_BC_CMD_GET_ONLINE_UPDATE_STATUS |  |
| 228 | NET_GET_CROP_V20 | 2179 | E_BC_CMD_GET_CROP_CFG |  |
| 229 | NET_SET_CROP_V20 | 2180 | E_BC_CMD_SET_CROP_CFG |  |
| 230 | NET_CROP_SNAP_V20 | 2181 | E_BC_CMD_CROP_SNAP |  |
| 231 | NET_SET_AUDIOTASK_V20 | 2184 | E_BC_CMD_SET_AUDIO_TASK |  |
| 232 | NET_GET_AUDIOTASK_V20 | 2183 | E_BC_CMD_GET_AUDIO_TASK |  |
| 233 | NET_SET_DEVICE_SLEEP | 2182 | E_BC_CMD_DEVICE_SLEEP |  |
| 234 | NET_HEARTBEAT_PC_V20 |  |  | yes |
| 235 | NET_SET_CLOUDTASK_V20 | 2358 | E_BC_CMD_SET_CLOUD_TASK |  |
| 236 | NET_GET_CLOUDTASK_V20 | 2357 | E_BC_CMD_GET_CLOUD_TASK |  |
| 237 | NET_BIND_CLOUD_V20 | 2211 | E_BC_CMD_BIND_CLOUD |  |
| 238 | NET_GET_CLOUD_BIND_INFO_V20 |  |  |  |
| 239 | NET_UNBIND_CLOUD_V20 |  |  |  |
| 240 | NET_GET_AP_MODE_INFO_V20 | 2191 | E_BC_CMD_GET_AP_MODE_INFO |  |
| 241 | NET_REPORT_DEVICE_EXCEPTION_V20 | 2192 | E_BC_CMD_REPORT_DEVICE_EXCEPTION | yes |
| 242 | NET_BASE_REPORT_ONLINE_DEVICE_V20 | 2193 | E_BC_CMD_BASE_REPORT_ONLINE_DEVICE | yes |
| 243 | NET_BASE_DELETE_ONLINE_DEVICE_V20 | 2194 | E_BC_CMD_BASE_DELETE_ONLINE_DEVICE |  |
| 244 | NET_BASE_START_MULTI_PREVIEW_V20 |  |  |  |
| 245 | NET_BASE_STOP_MULTI_PREVIEW_V20 |  |  |  |
| 246 | NET_BASE_CFG_CHG_REPORT_V20 |  |  |  |
| 247 | NET_BASE_GET_RF_CFG_V20 |  |  |  |
| 248 | NET_BASE_SET_RF_CFG_V20 | 2196 | E_BC_CMD_BASE_SET_RF_CFG |  |
| 249 | NET_BASE_GET_WIFI_QRCODE_INFO_V20 | 2197 | E_BC_CMD_BASE_GET_WIFI_QRCODE |  |
| 250 | NET_BASE_LIVE_TIME_V20 | 2198 | E_BC_CMD_BASE_RESPONSE_LIVE_TIME |  |
| 251 | NET_BASE_CLEAR_IPC_WIFI_INFO_V20 |  |  |  |
| 252 | NET_REPORT_BATTERY_INFO_LIST_V20 | 2200 | E_BC_CMD_REPORT_BATTERY_INFO_LIST | yes |
| 253 | NET_GET_BATTERY_INFO_V20 | 2200 | E_BC_CMD_REPORT_BATTERY_INFO_LIST |  |
| 254 | NET_BASE_SET_WIFI_QRCODE_INFO_V20 | 2204 | E_BC_CMD_BASE_SET_WIFI_QRCODE |  |
| 255 | NET_REPORT_3G_4G_INFO_V20 | 2206 | E_BC_CMD_REPORT_3G_4G_INFO | yes |
| 256 | NET_GET_3G_4G_INFO_V20 | 2205 | E_BC_CMD_GET_3G_4G_INFO |  |
| 257 | NET_GET_SIM_MODULE_INFO_V20 | 2207 | E_BC_CMD_GET_SIM_MODULE_INFO |  |
| 258 | NET_SET_SIM_MODULE_INFO_V20 | 2208 | E_BC_CMD_SET_SIM_MODULE_INFO |  |
| 259 | NET_GET_BATTERY_ANALYSIS_V20 | 2209 | E_BC_CMD_GET_BATTERY_ANALYSIS |  |
| 260 | NET_GET_RINGTONE_FILE_INFO_V20 | 2214 | E_BC_CMD_GET_RINGTONE_FILE_INFO |  |
| 261 | NET_IMPORT_RINGTONE_V20 | 2215 | E_BC_CMD_IMPORT_RINGTONE |  |
| 262 | NET_SAVE_RINGTONE_V20 | 2308 | E_BC_CMD_SAVE_AUDIO_FILE |  |
| 263 | NET_MANUAL_RING_DOWN_V20 | 2218 | E_BC_CMD_MANUAL_RING_DOWN |  |
| 264 | NET_GET_RINGTONE_CFG_V20 | 2219 | E_BC_CMD_GET_RINGTONE_CFG |  |
| 265 | NET_SET_RINGTONE_CFG_V20 | 2220 | E_BC_CMD_SET_RINGTONE_CFG |  |
| 266 | NET_MUTE_ALARM_AUDIO_V20 | 2221 | E_BC_CMD_MUTE_ALARM_AUDIO |  |
| 267 | NET_GET_RINGTONE_ABILITY_V20 | 2222 | E_BC_CMD_GET_RINGTONE_ABILITY |  |
| 268 | NET_GET_NEW_CLOUD_INFO_V20 | 2210 | E_BC_CMD_GET_CLOUD_INFO |  |
| 269 | NET_BIND_NEW_CLOUD_V20 | 2211 | E_BC_CMD_BIND_CLOUD |  |
| 270 | NET_GET_NEW_CLOUD_CFG_V20 | 2212 | E_BC_CMD_GET_CLOUD_CFG |  |
| 271 | NET_SET_NEW_CLOUD_CFG_V20 | 2213 | E_BC_CMD_SET_CLOUD_CFG |  |
| 272 | NET_START_FIND_ALARM_VIDEO_V20 | 2223 | E_BC_CMD_SEARCH_ALARM_VIDEOS |  |
| 273 | NET_DO_FIND_ALARM_VIDEO_V20 | 2223 | E_BC_CMD_SEARCH_ALARM_VIDEOS |  |
| 274 | NET_STOP_FIND_ALARM_VIDEO_V20 | 2223 | E_BC_CMD_SEARCH_ALARM_VIDEOS |  |
| 275 | NET_NAS_START_UPLOADSTREAM_V20 |  |  |  |
| 276 | NET_NAS_UPLOADSTREAM_V20 |  |  |  |
| 277 | NET_NAS_START_RECORD_V20 |  |  |  |
| 278 | NET_NAS_STOP_RECORD_V20 |  |  |  |
| 279 | NET_NAS_BIND_V20 | 2224 | E_BC_CMD_NAS_BIND |  |
| 280 | NET_NAS_UNBIND_V20 | 2225 | E_BC_CMD_NAS_UNBIND |  |
| 281 | NET_NAS_GET_BIND_INFO_V20 |  |  |  |
| 282 | NET_GET_SIGNATURE_LOGIN_CFG_V20 | 2227 | E_BC_CMD_GET_SIGNATURE_LOGIN_CFG |  |
| 283 | NET_SET_SIGNATURE_LOGIN_CFG_V20 | 2228 | E_BC_CMD_SET_SIGNATURE_LOGIN_CFG |  |
| 284 | NET_SET_GOP_V20 |  |  |  |
| 285 | NET_GET_AGING_TEST_V20 |  |  |  |
| 286 | NET_SET_AGING_TEST_V20 | 2293 | E_BC_CMD_SET_AGING_TEST |  |
| 287 | NET_SYNC_UTC_TIME_V20 | 2229 | E_BC_CMD_SYNC_UTC_TIME |  |
| 288 | NET_FLOODLIGHT_MANUAL_V20 | 2231 | E_BC_CMD_FLOODLIGHT_MANUAL |  |
| 289 | NET_GET_FLOODLIGHT_TASK_V20 | 2232 | E_BC_CMD_GET_FLOODLIGHT_TASK |  |
| 290 | NET_SET_FLOODLIGHT_TASK_V20 | 2233 | E_BC_CMD_SET_FLOODLIGHT_TASK |  |
| 291 | NET_FLOODLIGHT_REPORT_V20 | 2234 | E_BC_CMD_REPORT_FLOODLIGHT_STAT | yes |
| 292 | NET_RF_TEST_START | 2235 | E_BC_CMD_RF_TEST_START |  |
| 293 | NET_RF_TEST_STOP | 2236 | E_BC_CMD_RF_TEST_STOP |  |
| 294 | NET_GET_ZOOM_FOCUS_INFO_V20 | 2237 | E_BC_CMD_GET_ZOOM_FOCUS_INFO |  |
| 295 | NET_START_ZOOM_FOCUS_V20 | 2238 | E_BC_CMD_START_ZOOM_FOCUS |  |
| 296 | NET_GET_DAY_NIGHT_THRESHOLD_V20 | 2239 | E_BC_CMD_GET_DAY_NIGHT_THRESHOLD |  |
| 297 | NET_SET_DAY_NIGHT_THRESHOLD_V20 | 2240 | E_BC_CMD_SET_DAY_NIGHT_THRESHOLD |  |
| 298 | NET_COVER_PREVIEW_V20 | 2241 | E_BC_CMD_COVER_PREVIEW |  |
| 299 | NET_GET_AI_CFG_V20 | 2242 | E_BC_CMD_GET_AI_CFG |  |
| 300 | NET_SET_AI_CFG_V20 | 2243 | E_BC_CMD_SET_AI_CFG |  |
| 301 | NET_GET_SMB_CFG_V20 | 2244 | E_BC_CMD_GET_SMB_CFG |  |
| 302 | NET_SET_SMB_CFG_V20 | 2245 | E_BC_CMD_SET_SMB_CFG |  |
| 303 | NET_REC_FILES_DEL_V20 | 2246 | E_BC_CMD_REC_FILE_DEL |  |
| 304 | NET_GET_NAS_CFG_V20 | 2247 | E_BC_CMD_GET_NAS_CFG |  |
| 305 | NET_SET_NAS_CFG_V20 | 2248 | E_BC_CMD_SET_NAS_CFG |  |
| 306 | NET_GET_BUZZER_TASK_V20 | 2249 | E_BC_CMD_GET_BUZZER_TASK |  |
| 307 | NET_SET_BUZZER_TASK_V20 | 2250 | E_BC_CMD_SET_BUZZER_TASK |  |
| 308 | NET_GET_RECORD_ENABLE_V20 | 2251 | E_BC_CMD_GET_RECORD_ENABLE |  |
| 309 | NET_SET_RECORD_ENABLE_V20 | 2252 | E_BC_CMD_SET_RECORD_ENABLE |  |
| 310 | NET_GET_EMAIL_ENABLE_V20 | 2253 | E_BC_CMD_GET_EMAIL_ENABLE |  |
| 311 | NET_SET_EMAIL_ENABLE_V20 | 2254 | E_BC_CMD_SET_EMAIL_ENABLE |  |
| 312 | NET_GET_FTP_ENABLE_V20 | 2257 | E_BC_CMD_GET_FTP_ENABLE |  |
| 313 | NET_SET_FTP_ENABLE_V20 | 2258 | E_BC_CMD_SET_FTP_ENABLE |  |
| 314 | NET_GET_PUSH_ENABLE_V20 | 2255 | E_BC_CMD_GET_PUSH_ENABLE |  |
| 315 | NET_SET_PUSH_ENABLE_V20 | 2256 | E_BC_CMD_SET_PUSH_ENABLE |  |
| 316 | NET_GET_BUZZER_ENABLE_V20 | 2259 | E_BC_CMD_GET_BUZZER_ENABLE |  |
| 317 | NET_SET_BUZZER_ENABLE_V20 | 2260 | E_BC_CMD_SET_BUZZER_ENABLE |  |
| 318 | NET_GET_CHN_VERSION_V20 | 2261 | E_BC_CMD_GET_CHN_VERSION |  |
| 319 | NET_GET_TIMELAPSE_CFG_V20 | 2262 | E_BC_CMD_GET_TIMELAPSE_CFG |  |
| 320 | NET_SET_TIMELAPSE_CFG_V20 | 2263 | E_BC_CMD_SET_TIMELAPSE_CFG |  |
| 321 | NET_TIMELAPSE_GET_TASKS_V20 | 2264 | E_BC_CMD_TIMELAPSE_TASK_SEARCH |  |
| 322 | NET_TIMELAPSE_GET_DATES_V20 | 2265 | E_BC_CMD_TIMELAPSE_DATE_SEARCH |  |
| 323 | NET_TIMELAPSE_FILE_FIND_V20 | 2266 | E_BC_CMD_TIMELAPSE_MP4_SEARCH |  |
| 324 | NET_TIMELAPSE_FILE_FIND_NEXT_V20 | 2266 | E_BC_CMD_TIMELAPSE_MP4_SEARCH |  |
| 325 | NET_TIMELAPSE_FILE_FIND_CLOSE_V20 | 2266 | E_BC_CMD_TIMELAPSE_MP4_SEARCH |  |
| 326 | NET_TIMELAPSE_FILE_COVER_V20 | 2273 | E_BC_CMD_TIMELAPSE_FILE_COVER |  |
| 327 | NET_TIMELAPSE_DOWNLOAD_V20 | 2270 | E_BC_CMD_TIMELAPSE_DOWNLOAD |  |
| 328 | NET_TIMELAPSE_DOWNLOAD_STOP_V20 | 2272 | E_BC_CMD_TIMELAPSE_DOWNLOAD_STOP |  |
| 329 | NET_TIMELAPSE_TASK_DELETE_V20 | 2274 | E_BC_CMD_TIMELAPSE_TASK_DELETE |  |
| 330 | NET_TIMELAPSE_FILE_DELETE_V20 | 2275 | E_BC_CMD_TIMELAPSE_FIlE_DELETE |  |
| 331 | NET_SET_GUARD_V20 | 2287 | E_BC_CMD_SET_GUARD |  |
| 332 | NET_GET_GUARD_V20 | 2286 | E_BC_CMD_GET_GUARD |  |
| 336 | NET_GET_FACTORY_TEST_MODE_V20 | 2276 | E_BC_CMD_GET_FACTORY_TEST_MODE |  |
| 337 | NET_SET_FACTORY_TEST_MODE_V20 | 2277 | E_BC_CMD_SET_FACTORY_TEST_MODE |  |
| 338 | NET_GET_FACTORY_TEST_INFO_V20 | 2278 | E_BC_CMD_GET_FACTORY_TEST_INFO |  |
| 339 | NET_SET_FACTORY_TEST_INFO_V20 | 2279 | E_BC_CMD_SET_FACTORY_TEST_INFO |  |
| 340 | NET_GET_PT_SELF_TEST_INFO_V20 | 2280 | E_BC_CMD_GET_PT_SELF_TEST_CFG |  |
| 341 | NET_START_PT_SELF_TEST_V20 | 2281 | E_BC_CMD_START_PT_SELF_TEST |  |
| 342 | NET_GET_AI_DETECT_CFG_V20 | 2282 | E_BC_CMD_GET_AI_DETECT_CFG |  |
| 343 | NET_SET_AI_DETECT_CFG_V20 | 2283 | E_BC_CMD_SET_AI_DETECT_CFG |  |
| 344 | NET_GET_DEF_AI_DETECT_CFG_V20 | 2282 | E_BC_CMD_GET_AI_DETECT_CFG |  |
| 345 | NET_SET_ALARM_ARAE_CFG_V20 | 2285 | E_BC_CMD_SET_ALARM_ARAES_CFG |  |
| 346 | NET_GET_SMT_PLAY_URL_V20 |  |  |  |
| 347 | NET_GET_AUDIO_FILE_INFO_LIST_V20 | 2303 | E_BC_CMD_GET_AUDIO_FILE_INFO_LIST |  |
| 348 | NET_DELETE_AUDIO_FILE_V20 | 2305 | E_BC_CMD_DELETE_AUDIO_FILE |  |
| 349 | NET_PLAY_ALARM_ALERTOR_V20 | 2306 | E_BC_CMD_PLAY_AUDIO_FILE |  |
| 350 | NET_STOP_ALARM_ALERTOR_V20 | 2307 | E_BC_CMD_STOP_AUDIO_FILE |  |
| 351 | NET_GET_MES_TEST_STAT_V20 | 2288 | E_BC_CMD_GET_MES_TEST_STATE |  |
| 352 | NET_GET_MIC_TEST_STAT_V20 | 2289 | E_BC_CMD_GET_MIC_TEST_STATE |  |
| 353 | NET_WIFI_BANDWIDTH_TEST_V20 | 2290 | E_BC_CMD_WIFI_BANDWIDTH_TEST |  |
| 354 | NET_SET_MES_TEST_INFO_V2O | 2291 | E_BC_CMD_SET_MES_TEST_INFO |  |
| 357 | NET_GET_NETWORK_DIAGNOSIS_DATA_V20 | 2295 | E_BC_CMD_GET_DIAGNOSIS_DATA |  |
| 358 | NET_PUSH_TEST_V20 | 2297 | E_BC_CMD_PUSH_TEST |  |
| 362 | NET_GET_AI_TRACK_DATA_V20 | 2300 | E_BC_CMD_GET_AI_TRACK_DATA |  |
| 363 | NET_GET_PUSH_CFG_V20 | 2298 | E_BC_CMD_GET_PUSH_CONFIG |  |
| 364 | NET_SET_PUSH_CFG_V20 | 2299 | E_BC_CMD_SET_PUSH_CONFIG |  |
| 365 | NET_GET_ZF_BACKLASH_V20 |  |  |  |
| 366 | NET_SET_ZF_BACKLAST_V20 |  |  |  |
| 367 | NET_CLOUD_TEST_V20 | 2302 | E_BC_CMD_CLOUD_TEST |  |
| 368 | NET_SET_AUDIO_FILE_INFO_LIST_V20 | 2304 | E_BC_CMD_SET_AUDIO_FILE_INFO_LIST |  |
| 369 | NET_GET_FTY_RESULT_V20 |  |  |  |
| 370 | NET_SET_FTY_PERIPHERAL_STAT_V20 |  |  |  |
| 371 | NET_SET_FTY_IR_CUT_INFO_V20 |  |  |  |
| 372 | NET_GET_SMART_PLUG_ENABLE_V20 | 2309 | E_BC_CMD_GET_SMART_PLUG_ENABLE |  |
| 373 | NET_SET_SMART_PLUG_ENABLE_V20 | 2310 | E_BC_CMD_SET_SMART_PLUG_ENABLE |  |
| 374 | NET_GET_SMART_PLUG_SCHEDULE_V20 | 2311 | E_BC_CMD_GET_SMART_PLUG_SCHEDULE |  |
| 375 | NET_SET_SMART_PLUG_SCHEDULE_V20 | 2312 | E_BC_CMD_SET_SMART_PLUG_SCHEDULE |  |
| 376 | NET_GET_SMART_PLUG_TIMER_V20 | 2313 | E_BC_CMD_GET_SMART_PLUG_TIMER |  |
| 377 | NET_SET_SMART_PLUG_TIMER_V20 | 2314 | E_BC_CMD_SET_SMART_PLUG_TIMER |  |
| 378 | NET_GET_SMART_PLUG_JOG_SWITCH_V20 | 2315 | E_BC_CMD_GET_SMART_PLUG_JOG_SWITCH |  |
| 379 | NET_SET_SMART_PLUG_JOG_SWITCH_V20 | 2316 | E_BC_CMD_SET_SMART_PLUG_JOG_SWITCH |  |
| 380 | NET_SMART_PLUG_ENABLE_REPORT_V20 | 2317 | E_BC_CMD_SMART_PLUG_ENABLE_REPORT | yes |
| 381 | NET_REPLAY_BY_TIME_V20 | 2320 | E_BC_CMD_PLAYBACK_BY_TIME_V2 |  |
| 382 | NET_REPLAY_BY_TIME_STOP_V20 | 2321 | E_BC_CMD_PLAYBACK_BY_TIME_STOP_V2 |  |
| 383 | NET_REPLAY_BY_TIME_SEEK_V20 | 2322 | E_BC_CMD_PLAYBACK_BY_TIME_SEEK_V2 |  |
| 384 | NET_GET_FTY_LEGAL_RANGE_V20 |  |  |  |
| 385 | NET_SET_FTY_LEGAL_RANGE_V20 |  |  |  |
| 386 | NET_GET_SMART_PLUG_POWER_ON_STATE_V20 | 2318 | E_BC_CMD_GET_SMART_PLUG_POWER_ON_STATE |  |
| 387 | NET_SET_SMART_PLUG_POWER_ON_STATE_V20 | 2319 | E_BC_CMD_SET_SMART_PLUG_POWER_ON_STATE |  |
| 388 | NET_GET_SMART_PLUG_NEXT_TASK_V20 | 2323 | E_BC_CMD_GET_SMART_PLUG_NEXT_TASK |  |
| 389 | NET_OFFSET_ADJUST_V20 |  |  |  |
| 390 | NET_GET_OFFSET_ADJUST_RESULT_V20 |  |  |  |
| 391 | NET_BIND_IOT_V20 | 2324 | E_BC_CMD_BIND_IOT |  |
| 392 | NET_UNBIND_IOT_V20 | 2325 | E_BC_CMD_UNBIND_IOT |  |
| 393 | NET_GET_IOT_BIND_INFO_V20 | 2326 | E_BC_CMD_GET_IOT_BIND_INFO |  |
| 394 | NET_GET_IOT_ACTION_V20 | 2327 | E_BC_CMD_GET_IOT_ACTION |  |
| 395 | NET_SET_IOT_ACTION_V20 | 2328 | E_BC_CMD_SET_IOT_ACTION |  |
| 396 | NET_SET_BIND_IOT_ACTION_V20 |  |  |  |
| 397 | NET_SET_UID_CFG_V20 | 2330 | E_BC_CMD_SET_UID |  |
| 398 | NET_SMART_PLUG_TIMER_REPORT_V20 | 2331 | E_BC_CMD_SMART_PLUG_TIMER_REPORT | yes |
| 399 | NET_SMART_PLUG_NEXT_TASK_REPORT_V20 | 2332 | E_BC_CMD_SMART_PLUG_NEXT_TASK_REPORT | yes |
| 400 | NET_SMT_CMD_PROC | 2333 | E_BC_CMD_SMT_CMD_PROC |  |
| 401 | NET_GET_IO_IN_CFG_V20 | 2342 | E_BC_CMD_GET_IO_IN_CFG |  |
| 402 | NET_SET_IO_IN_CFG_V20 | 2343 | E_BC_CMD_SET_IO_IN_CFG |  |
| 403 | NET_GET_IO_OUT_CFG_V20 | 2344 | E_BC_CMD_GET_IO_OUT_CFG |  |
| 404 | NET_SET_IO_OUT_CFG_V20 | 2345 | E_BC_CMD_SET_IO_OUT_CFG |  |
| 405 | NET_GET_IO_OUT_TASK_V20 | 2346 | E_BC_CMD_GET_IO_OUT_TASK |  |
| 406 | NET_SET_IO_OUT_TASK_V20 | 2347 | E_BC_CMD_SET_IO_OUT_TASK |  |
| 407 | NET_REPORT_GPS_V20 | 2335 | E_BC_CMD_GPS_REPORT | yes |
| 408 | NET_GET_SMART_PLUG_LINK_LOG_V20 | 2334 | E_BC_CMD_GET_SMART_PLUG_LINK_LOG |  |
| 409 | NET_UPDATE_GPS_V20 | 2338 | E_BC_CMD_UPDATE_GPS |  |
| 410 | NET_EXPORT_AUDIO_V20 | 2336 | E_BC_CMD_EXPORT_AUDIO |  |
| 411 | NET_NO_ACK_UPDATE_V20 | 2091 | E_BC_CMD_UPGRADE |  |
| 412 | NET_SNAP_MULTIPLE_CAMERA_V20 | 2341 | E_BC_CMD_SNAP_MULTIPLE_CAMERA |  |
| 413 | NET_FTY_BANDWIDTH_TEST_V20 |  |  |  |
| 414 | NET_FTY_DATA_PAYLOAD_V20 |  |  |  |
| 415 | NET_GET_DC_STITCH_V20 | 2350 | E_BC_CMD_GET_DC_STITCH |  |
| 416 | NET_SET_DC_STITCH_V20 | 2351 | E_BC_CMD_SET_DC_STITCH |  |
| 417 | NET_GET_BINO_STITCH_CFG_V20 | 2348 | E_BC_CMD_GET_BINO_STITCH_CFG |  |
| 418 | NET_SET_BINO_STITCH_CFG_V20 | 2349 | E_BC_CMD_SET_BINO_STITCH_CFG |  |
| 419 | NET_GET_FTY_PERIPHERAL_STAT_V20 | 2573 | E_BC_CMD_GET_FTY_PERIPHERAL_STAT |  |
| 420 | NET_IMPORT_IMAGE_FILE_V20 | 2352 | E_BC_CMD_IMPORT_IMAGE_FILE |  |
| 421 | NET_EXPORT_IMAGE_FILE_V20 | 2353 | E_BC_CMD_EXPORT_IMAGE_FILE |  |
| 422 | NET_SET_FAC_STITCH_ECS_v20 | 2354 | E_BC_CMD_SET_FAC_STITCH_ECS |  |
| 423 | NET_GET_POWER_SAVING_TASK_V20 | 2355 | E_BC_CMD_GET_POWER_SAVING_TASK |  |
| 424 | NET_SET_POWER_SAVING_TASK_V20 | 2356 | E_BC_CMD_SET_POWER_SAVING_TASK |  |
| 425 | NET_FTY_IPERF_TEST_V20 |  |  |  |
| 426 | NET_FTY_OPTOCOUPLER_CALIB_V20 |  |  |  |
| 427 | NET_GET_AUTO_REPLY_V20 | 2362 | E_BC_CMD_GET_AUTO_REPLY |  |
| 428 | NET_SET_AUTO_REPLY_V20 | 2363 | E_BC_CMD_SET_AUTO_REPLY |  |
| 429 | NET_GET_SCAN_AP_LIST_V20 | 2361 | E_BC_CMD_GET_SCAN_AP_LIST |  |
| 430 | NET_GET_GDPR_CFG_V20 | 2359 | E_BC_CMD_GET_GDPR_CFG |  |
| 431 | NET_SET_GDPR_CFG_V20 | 2360 | E_BC_CMD_SET_GDPR_CFG |  |
| 432 | NET_FTY_DOORBELL_433_TEST_V20 |  |  |  |
| 433 | NET_GET_PTZ_CUR_POS_V20 | 2367 | E_BC_CMD_GET_PTZ_CUR_POS |  |
| 434 | NET_GET_AI_TRACK_LIMIT_CFG_V20 | 2364 | E_BC_CMD_GET_SMART_TRACK_LIMIT_CFG |  |
| 435 | NET_SET_AI_TRACK_LIMIT_CFG_V20 | 2365 | E_BC_CMD_SET_SMART_TRACK_LIMIT_CFG |  |
| 436 | NET_GET_AI_TRACK_TASK_CFG_V20 | 2368 | E_BC_CMD_GET_SMART_TRACK_TASK_CFG |  |
| 437 | NET_SET_AI_TRACK_TASK_CFG_V20 | 2369 | E_BC_CMD_SET_SMART_TRACK_TASK_CFG |  |
| 438 | NET_FLOODLIGHT_TASK_REPORT_V20 | 2366 | E_BC_CMD_FLOODLIGHT_TASK_REPORT | yes |
| 439 | NET_GET_AI_DENOISE_CFG_V20 | 2370 | E_BC_CMD_GET_AI_DENOISE_CFG |  |
| 440 | NET_SET_AI_DENOISE_CFG_V20 | 2371 | E_BC_CMD_SET_AI_DENOISE_CFG |  |
| 441 | NET_DEVICE_DETECT_V20 | 2397 | E_BC_CMD_DEVICE_DETECT |  |
| 442 | NET_FTP_SERVER_OPTION_V20 | 2390 | E_BC_CMD_FTP_SERVER_OPTION |  |
| 443 | NET_GET_FISH_EYE_CFG_V20 | 2372 | E_BC_CMD_GET_FISH_EYE_CFG |  |
| 444 | NET_SET_FISH_EYE_CFG_V20 | 2373 | E_BC_CMD_SET_FISH_EYE_CFG |  |
| 445 | NET_PTZ_3DLOCATION_V20 | 2374 | E_BC_CMD_PTZ_3DLOCATION |  |
| 446 | NET_GET_FTP_SERVER_CFG_V20 | 2391 | E_BC_CMD_GET_FTP_SERVER_CFG |  |
| 447 | NET_SET_FTP_SERVER_CFG_V20 | 2392 | E_BC_CMD_SET_FTP_SERVER_CFG |  |
| 448 | NET_GET_DEV_SCAN_LIST_V20 | 2393 | E_BC_CMD_GET_DEV_SCAN_LIST |  |
| 449 | NET_GET_LARGE_BATTERY_INFO_V20 | 2376 | E_BC_CMD_GET_LARGE_BATTERY_INFO |  |
| 450 | NET_SET_LARGE_BATTERY_INFO_V20 | 2377 | E_BC_CMD_SET_LARGE_BATTERY_INFO |  |
| 451 | NET_GET_POWER_MODE_V20 | 2378 | E_BC_CMD_GET_POWER_MODE |  |
| 452 | NET_SET_POWER_MODE_V20 | 2379 | E_BC_CMD_SET_POWER_MODE |  |
| 453 | NET_GET_AF_ALGORITHM_V20 | 2380 | E_BC_CMD_GET_AF_ALGORITHM |  |
| 454 | NET_SET_AF_ALGORITHM_V20 | 2381 | E_BC_CMD_SET_AF_ALGORITHM |  |
| 455 | NET_GET_HTTPS_CERT_INFO_V20 | 2382 | E_BC_CMD_GET_HTTPS_CERT_INFO |  |
| 456 | NET_SET_HTTPS_CERT_INFO_V20 | 2383 | E_BC_CMD_SET_HTTPS_CERT_INFO |  |
| 457 | NET_REPORT_BAN_CTRL_V20 | 2385 | E_BC_CMD_BAN_CTRL_REPORT | yes |
| 458 | NET_APP_HANDSHAKE_V30 |  |  |  |
| 459 | NET_FILE_FIND_V30 |  |  |  |
| 460 | NET_WEAK_UP_V30 |  |  |  |
| 461 | NET_GET_ALARM_REPORT_SWITCH_STATE_V30 |  |  |  |
| 462 | NET_SET_ALARM_REPORT_SWITCH_STATE_V30 |  |  |  |
| 463 | NET_SET_ROP_CFG_V30 | 2384 | E_BC_CMD_SET_ROP_CFG |  |
| 464 | NET_REPORT_NETINFO_V20 | 2386 | E_BC_CMD_REPORT_NETINFO | yes |
| 465 | NET_TLPS_UPLOAD_V20 |  |  |  |
| 466 | NET_GET_NAS_AUTH_CODE_V20 | 2394 | E_BC_CMD_GET_NAS_AUTH_CODE |  |
| 467 | NET_NAS_AUTH_ACCESS_V20 | 2395 | E_BC_CMD_NAS_AUTH_ACCESS |  |
| 468 | NET_PTZ_TOPOS_V20 | 2453 | E_BC_CMD_SET_PTZ_POS |  |
| 469 | NET_GET_PREVIEW_REPLAY_LIMIT_CFG_V20 | 2388 | E_BC_CMD_GET_PREVIEW_REPLAY_LIMIT_CFG |  |
| 470 | NET_SET_PREVIEW_REPLAY_LIMIT_CFG_V20 | 2389 | E_BC_CMD_SET_PREVIEW_REPLAY_LIMIT_CFG |  |
| 471 | NET_REPORT_PREVIEW_REPLAY_V20 | 2387 | E_BC_CMD_REPORT_PREVIEW_REPLAY | yes |
| 472 | NET_NAS_DEAUTH_V20 | 2396 | E_BC_CMD_NAS_DEAUTH |  |
| 473 | NET_FTY_WHITELIGHT_TEST_V20 |  |  |  |
| 474 | NET_FTY_4G_MODULE_TEST_V20 |  |  |  |
| 475 | NET_FTY_REPORT_V20 |  |  |  |
| 476 | NET_PAGINATION_DOWNLOAD_V20 | 2417 | E_BC_CMD_PAGINATION_DOWNLOAD |  |
| 477 | NET_GET_CLOUD_ENCRYPT_INFO |  |  |  |
| 478 | NET_SET_CLOUD_ENCRYPT_INFO |  |  |  |
| 479 | NET_GET_PHOTO_RECORD_CFG_V20 | 2399 | E_BC_CMD_GET_PHOTO_RECORD_CFG |  |
| 480 | NET_SET_PHOTO_RECORD_CFG_V20 | 2400 | E_BC_CMD_SET_PHOTO_RECORD_CFG |  |
| 481 | NET_GET_AP_CFG_V20 | 2401 | E_BC_CMD_GET_AP_CFG |  |
| 482 | NET_SET_AP_CFG_V20 |  |  |  |
| 483 | NET_DINGDONG_CTRL_V20 | 2403 | E_BC_CMD_DINGDONG_CTRL |  |
| 484 | NET_GET_DINGDONG_PAIRED_LIST_V20 | 2413 | E_BC_CMD_PAIRED_DINGDONG_LIST_REPORT |  |
| 485 | NET_DINGDONG_DEV_OPT_V20 |  |  |  |
| 486 | NET_GET_DINGDONG_CFG_V20 | 2411 | E_BC_CMD_GET_DINGDONG_CFG |  |
| 487 | NET_SET_DINGDONG_CFG_V20 | 2412 | E_BC_CMD_SET_DINGDONG_CFG |  |
| 488 | NET_GET_HOMEBASE_WAKEUP_TASK_V20 |  |  |  |
| 489 | NET_SET_HOMEBASE_WAKEUP_TASK_V20 |  |  |  |
| 490 | NET_DINGDONG_SCAN_LIST_REPORT_V20 | 2405 | E_BC_CMD_SCAN_DINGDONG_LIST_REPORT | yes |
| 491 | NET_FTY_DB_DINGDONG_OPT_V20 |  |  |  |
| 492 | NET_PAGINATION_SEARCH_OPEN_V20 | 2414 | E_BC_CMD_PAGINATION_SEARCH_OPEN |  |
| 493 | NET_PAGINATION_SEARCH_NEXT_V20 | 2415 | E_BC_CMD_PAGINATION_SEARCH_ONCE |  |
| 494 | NET_PAGINATION_SEARCH_CLOSE_V20 | 2416 | E_BC_CMD_PAGINATION_SEARCH_CLOSE |  |
| 495 | NET_FTY_SNAP_CFG_GET_V20 |  |  |  |
| 496 | NET_FTY_SNAP_CFG_SET_V20 |  |  |  |
| 497 | NET_DEV_ADD_V20 | 2435 | E_BC_CMD_MANAGE_DEVICE |  |
| 498 | NET_DEV_REMOVE_V20 | 2435 | E_BC_CMD_MANAGE_DEVICE |  |
| 499 | NET_DEV_REPLACE_V20 |  |  |  |
| 500 | NET_GET_USB_DEVICE_INFO_V20 | 2420 | E_BC_CMD_GET_USB_DEVICE_INFO |  |
| 501 | NET_BACKUP_START_V20 | 2421 | E_BC_CMD_START_BACKUP |  |
| 502 | NET_GET_BACKUP_STATE_V20 | 2422 | E_BC_CMD_GET_BACKUP_STATE |  |
| 503 | NET_BACKUP_CANCEL_V20 | 2423 | E_BC_CMD_CANCEL_BACKUP |  |
| 504 | NET_GET_DEVICE_AUDIO_CFG_V20 | 2424 | E_BC_CMD_GET_DEVICE_AUDIO_CFG |  |
| 505 | NET_SET_DEVICE_AUDIO_CFG_V20 | 2425 | E_BC_CMD_SET_DEVICE_AUDIO_CFG |  |
| 506 | NET_SET_RECORD_ENC_CFG_V20 | 2441 | E_BC_CMD_SET_REC_ENC_CFG |  |
| 507 | NET_GET_RECORD_ENC_CFG_V20 | 2442 | E_BC_CMD_GET_REC_ENC_CFG |  |
| 508 | NET_SET_RECORD_DECRYPT_KEY_V20 | 2432 | E_BC_CMD_GET_LOGIN_AUTH_CODE |  |
| 509 | NET_AUTH_MODE_GET_CODE_V20 |  |  |  |
| 510 | NET_AUTH_MODE_GET_ACCESSKEY_V20 |  |  |  |
| 511 | NET_GET_ACCESS_USER_CFG_V20 | 2433 | E_BC_CMD_GET_ACCESS_USER_CFG |  |
| 512 | NET_SET_ACCESS_USER_CFG_V20 | 2434 | E_BC_CMD_SET_ACCESS_USER_CFG |  |
| 513 | NET_SYNC_SSID_V20 |  |  |  |
| 514 | NET_FSK_PAIR_INFO_REPORT_V20 |  |  |  |
| 515 | NET_FSK_PAIR_INFO_SET_V20 |  |  |  |
| 516 | NET_START_FIND_EVENT_LOG_V20 | 2437 | E_BC_CMD_EVENT_LOG_SEARCH_OPEN |  |
| 517 | NET_DO_FIND_EVENT_LOG_V20 | 2438 | E_BC_CMD_EVENT_LOG_SEARCH_ONCE |  |
| 518 | NET_STOP_FIND_EVENT_LOG_V20 | 2439 | E_BC_CMD_EVENT_LOG_SEARCH_CLOSE |  |
| 519 | NET_GET_EVENT_LOG_BRIEF_V20 | 2440 | E_BC_CMD_EVENT_LOG_BRIEF |  |
| 520 | NET_GET_CFG_AI_SNAPTLPS_V20 | 2426 | E_BC_CMD_GET_AI_SNAPTLPS_CFG |  |
| 521 | NET_SET_CFG_AI_SNAPTLPS_V20 | 2427 | E_BC_CMD_SET_AI_SNAPTLPS_CFG |  |
| 522 | NET_GET_PUSH_CLIENT_ID_V20 | 2428 | E_BC_CMD_GET_PUSH_CLIENT_ID |  |
| 523 | NET_GET_PUSH_CLIENT_LIST_V20 | 2429 | E_BC_CMD_GET_PUSH_CLIENT_LIST |  |
| 524 | NET_CREATE_PUSH_LISTENER_V20 | 2430 | E_BC_CMD_CREATE_PUSH_LISTENER |  |
| 525 | NET_SYNC_PUSH_CLIENT_LIST_V20 | 2431 | E_BC_CMD_SYNC_PUSH_CLINET_LIST |  |
| 526 | NET_GET_PUSH_CLIENT_STATE_V20 | 2436 | E_BC_CMD_GET_PUSH_CLIENT_STATE |  |
| 527 | NET_GET_SMART_AI_CROSSLINE_DETECT_CFG_V20 | 2444 | E_BC_CMD_GET_SMART_AI_CROSSLINE_DETECT_CFG |  |
| 528 | NET_SET_SMART_AI_CROSSLINE_DETECT_CFG_V20 | 2445 | E_BC_CMD_SET_SMART_AI_CROSSLINE_DETECT_CFG |  |
| 529 | NET_GET_SMART_AI_INTRUSION_DETECT_CFG_V20 | 2446 | E_BC_CMD_GET_SMART_AI_INTRUSION_DETECT_CFG |  |
| 530 | NET_SET_SMART_AI_INTRUSION_DETECT_CFG_V20 | 2447 | E_BC_CMD_SET_SMART_AI_INTRUSION_DETECT_CFG |  |
| 531 | NET_GET_SMART_AI_LOITERING_DETECT_CFG_V20 | 2448 | E_BC_CMD_GET_SMART_AI_LOITERING_DETECT_CFG |  |
| 532 | NET_SET_SMART_AI_LOITERING_DETECT_CFG_V20 | 2449 | E_BC_CMD_SET_SMART_AI_LOITERING_DETECT_CFG |  |
| 533 | NET_BACKUP_SEARCH_V20 | 2450 | E_BC_CMD_SEARCH_BACKUP |  |
| 534 | NET_FTY_T1_LOUDSPEAKER_TEST_V20 |  |  |  |
| 535 | NET_FTY_T1_MIC_TEST_V20 | 2572 | E_BC_CMD_EXPORT_MIC_TEST_FILE |  |
| 536 | NET_FTY_PT_TEST_VIDEO_V20 |  |  |  |
| 537 | NET_GET_WIFI_SDB_INFO_V20 | 2458 | E_BC_CMD_GET_WIFI_SDB_CFG |  |
| 538 | NET_SET_WIFI_SDB_INFO_V20 | 2484 | E_BC_CMD_SET_EXPAND_WIFI_CFG |  |
| 539 | NET_BACKUP_RESUME_V20 | 2451 | E_BC_CMD_RESUME_BACKUP |  |
| 540 | NET_BACKUP_TIMELAPSE_V20 | 2452 | E_BC_CMD_BACKUP_TIMELAPSE |  |
| 541 | NET_FISH_EYE_SUBCHN_CTRL_V20 | 2455 | E_BC_CMD_SET_FISH_EYE_SUBCHN_CTRL |  |
| 542 | NET_PTZ_STAT_REPORT_V20 | 2454 | E_BC_CMD_PTZ_STATE_REPORT | yes |
| 543 | NET_GET_THIRD_CLOUD_CFG_V20 | 2500 | E_BC_CMD_GET_3RD_CLOUD_CFG |  |
| 544 | NET_SET_THIRD_CLOUD_CFG_V20 | 2501 | E_BC_CMD_SET_3RD_CLOUD_CFG |  |
| 545 | NET_PTZ_TO_SHELTER_V20 | 2456 | E_BC_CMD_MOVE_TO_TRACK_AREA |  |
| 546 | NET_TEST_THIRD_CLOUD_V20 | 2504 | E_BC_CMD_3RD_CLOUD_TEST |  |
| 547 | NET_SIREN_STATUS_REPORT_V20 | 2457 | E_BC_CMD_REPORT_SIREN_STATUS | yes |
| 549 | NET_GET_SMART_AI_LEGACY_DETECT_CFG_V20 | 2460 | E_BC_CMD_GET_SMART_AI_LEGACY_DETECT_CFG |  |
| 550 | NET_SET_SMART_AI_LEGACY_DETECT_CFG_V20 | 2461 | E_BC_CMD_SET_SMART_AI_LEGACY_DETECT_CFG |  |
| 551 | NET_GET_SMART_AI_LOSS_DETECT_CFG_V20 | 2462 | E_BC_CMD_GET_SMART_AI_LOSS_DETECT_CFG |  |
| 552 | NET_SET_SMART_AI_LOSS_DETECT_CFG_V20 | 2463 | E_BC_CMD_SET_SMART_AI_LOSS_DETECT_CFG |  |
| 553 | NET_GET_WIFI_RETCODE_INFO_V20 | 2490 | E_BC_CMD_GET_WIFI_RETCODE_INFO |  |
| 554 | NET_GET_THIRD_CLOUD_STATUS_V20 | 2505 | E_BC_CMD_GET_3RD_CLOUD_STATUS |  |
| 557 | NET_FORMAT_USB_DEVICE_V20 | 2464 | E_BC_CMD_FORMAT_USB_DEVICE |  |
| 559 | NET_GET_CAPTURE_MODE_CFG_V20 | 2470 | E_BC_CMD_GET_CAPTURE_MODE_CFG |  |
| 560 | NET_SET_CAPTURE_MODE_CFG_V20 | 2471 | E_BC_CMD_SET_CAPTURE_MODE_CFG |  |
| 561 | NET_GET_TIMING_CAPTURE_CFG_V20 | 2472 | E_BC_CMD_GET_TIMING_CAPTURE_CFG |  |
| 562 | NET_SET_TIMING_CAPTURE_CFG_V20 | 2473 | E_BC_CMD_SET_TIMING_CAPTURE_CFG |  |
| 563 | NET_GET_RPT_STATION_LIST_V20 | 2485 | E_BC_CMD_GET_RPT_STATION_LIST |  |
| 569 | NET_GET_BATTERY_USAGE_V20 | 2465 | E_BC_CMD_GET_BATTERY_USAGE |  |
| 570 | NET_GET_BATTERY_STATUS_V20 | 2466 | E_BC_CMD_GET_BATTERY_STATUS |  |
| 571 | NET_GET_MOBILE_TRACE_CFG_V20 | 2474 | E_BC_CMD_GET_MOBILE_TRACE_CFG |  |
| 572 | NET_SET_MOBILE_TRACE_CFG_V20 | 2475 | E_BC_CMD_SET_MOBILE_TRACE_CFG |  |
| 573 | NET_REPORT_CLIP_AREA_V20 | 2476 | E_BC_CMD_REPORT_CLIP_AREA | yes |
| 574 | NET_GET_SLEEP_STATE_CFG_V20 | 2467 | E_BC_CMD_GET_SLEEP_CFG |  |
| 575 | NET_SET_SLEEP_STATE_CFG_V20 | 2469 | E_BC_CMD_SET_SLEEP_POSITION |  |
| 576 | NET_GET_SNAPTLPS_ENABLE_CFG_V20 | 2477 | E_BC_CMD_GET_SNAPTLPS_ENABLE_CFG |  |
| 577 | NET_SET_SNAPTLPS_ENABLE_CFG_V20 | 2478 | E_BC_CMD_SET_SNAPTLPS_ENABLE_CFG |  |
| 580 | NET_REPORT_CFG_MODIFY_V20 | 2515 | E_BC_CMD_CFG_MODIFY_REPORT | yes |
| 583 | NET_GET_GPS_CFG_V20 | 2479 | E_BC_CMD_GET_GPS_CFG |  |
| 584 | NET_SET_GPS_CFG_V20 | 2480 | E_BC_CMD_SET_GPS_CFG |  |
| 587 | NET_MANUAL_REC_V20 | 2481 | E_BC_CMD_MANUAL_REC |  |
| 588 | NET_MANUAL_REC_REPORT_V20 | 2482 | E_BC_CMD_MANUAL_REC_REPORT | yes |
| 593 | NET_EXPORT_VIDEO_INSPECTION_V20 | 2491 | E_BC_CMD_EXPORT_INSPECTION_FILE |  |
| 594 | NET_GET_LONGRUN_MODE_CFG_V20 | 2487 | E_BC_CMD_GET_LONGRUN_MODE_CFG |  |
| 595 | NET_SET_LONGRUN_MODE_CFG_V20 | 2486 | E_BC_CMD_SET_LONGRUN_MODE_CFG |  |
| 598 | NET_GET_DINGDONG_UPGRADE_STAT_V20 | 2488 | E_BC_CMD_GET_DINGDONG_UPGRADE_STAT |  |
| 599 | NET_REPORT_TOPOLOGY_INFO | 2489 | E_BC_CMD_GET_TOPOLOGY_INFO |  |
| 601 | NET_GET_SCENE_MODE_CFG_V20 | 2493 | E_BC_CMD_GET_SCENE_MODE_CFG |  |
| 602 | NET_SET_SCENE_MODE_CFG_V20 | 2494 | E_BC_CMD_SET_SCENE_MODE_CFG |  |
| 603 | NET_GET_SCENE_LIST_ID_V20 | 2495 | E_BC_CMD_GET_SCENE_LIST_ID |  |
| 604 | NET_GET_SCENE_BY_ID_V20 | 2496 | E_BC_CMD_GET_SCENE_BY_ID |  |
| 605 | NET_SET_SCENE_V20 | 2497 | E_BC_CMD_SET_SCENE |  |
| 607 | NET_GET_FLOODLIGHT_SECHDULE_V2_V20 | 2506 | E_BC_CMD_GET_FLOODLIGHT_TASK_V2 |  |
| 608 | NET_SET_FLOODLIGHT_SECHDULE_V2_V20 | 2507 | E_BC_CMD_SET_FLOODLIGHT_TASK_V2 |  |
| 609 | NET_GET_DINGDONG_SILENT_MODE_V20 | 2498 | E_BC_CMD_GET_DINGDONG_SILENT_CFG |  |
| 610 | NET_SET_DINGDONG_SILENT_MODE_V20 | 2499 | E_BC_CMD_SET_DINGDONG_SILENT_CFG |  |
| 613 | NET_LINKAGE_ADD_V20 | 2516 | E_BC_CMD_ADD_LINKAGE |  |
| 614 | NET_LINKAGE_DELETE_V20 | 2517 | E_BC_CMD_DELETE_LINKAGE |  |
| 615 | NET_LINKAGE_UPDATE_V20 | 2518 | E_BC_CMD_UPDATE_LINKAGE |  |
| 616 | NET_LINKAGE_GET_V20 | 2519 | E_BC_CMD_GET_LINKAGE |  |
| 617 | NET_GET_DC_OUPUT_CFG_V20 | 2509 | E_BC_CMD_GET_DC_OUTPUT_CFG |  |
| 618 | NET_SET_DC_OUPUT_CFG_V20 | 2510 | E_BC_CMD_SET_DC_OUTPUT_CFG |  |
| 619 | NET_INSTANT_PLAY_AUDIO_V20 | 2511 | E_BC_CMD_INSTANT_PLAY_AUDIO |  |
| 620 | NET_SET_ANSWER_EVENT_V20 | 2512 | E_BC_CMD_SET_ANSWER_EVENT |  |
| 621 | NET_GET_SCENE_STATUS | 2513 | E_BC_CMD_GET_SCENE_STATUS |  |
| 623 | NET_REPORT_SLEEP_STATUS_V20 | 2514 | E_BC_CMD_SLEEP_STATUS_REPORT | yes |
| 624 | NET_GET_THIRDCLOUD_AUTH_PARAM_V20 | 2532 | E_BC_CMD_GET_3RD_CLIENT_AUTH_PARAM |  |
| 625 | NET_SET_THIRDCLOUD_AUTH_PARAM_V20 | 2533 | E_BC_CMD_SET_3RD_CLIENT_AUTH_PARAM |  |
| 626 | NET_GET_BATTERY_MODE_V20 | 2524 | E_BC_CMD_GET_BATTERY_MODE |  |
| 627 | NET_SET_BATTERY_MODE_V20 | 2525 | E_BC_CMD_SET_BATTERY_MODE |  |
| 628 | NET_GET_YOLO_WORLD_DETECT_CFG_V20 | 2553 |  |  |
| 632 | NET_GET_LOG_FILE_CALENDER_V20 |  |  |  |
| 633 | NET_GET_LOG_FILE_LIST_V20 | 2521 | E_BC_CMD_GET_LOG_FILE_LIST |  |
| 634 | NET_EXPORT_LOG_FILES_V20 | 2522 | E_BC_CMD_EXPORT_LOG_FILES |  |
| 635 | NET_GET_PICTURE_V20 | 2531 | E_BC_CMD_GET_PICTURE_TO_SERVER |  |
| 636 | NET_GET_DONGLE_LARGE_BATTERY_STATUS_V20 | 2527 | E_BC_CMD_GET_DONGLE_LARGE_BATTERY_STATUS |  |
| 637 | NET_GET_DONGLE_LARGE_BATTERY_INFO_V20 | 2528 | E_BC_CMD_GET_DONGLE_LARGE_BATTERY_INFO |  |
| 638 | NET_SET_DONGLE_LARGE_BATTERY_INFO_V20 | 2529 | E_BC_CMD_SET_DONGLE_LARGE_BATTERY_INFO |  |
| 639 | NET_GET_PERIPHERAL_LIST_V20 | 2530 | E_BC_CMD_GET_PERIPHERAL_LIST |  |
| 640 | NET_DC_OUTPUT_REPORT_V20 | 2534 | E_BC_CMD_REPORT_DC_OUTPUT_STATUS | yes |
| 648 | NET_UPDATE_CLOUD_CFG_V20 | 2535 | E_BC_CMD_UPDATE_CLOUD_CFG |  |
| 651 | NET_GET_COMMON_WIFI_LIST_V20 | 2537 | E_BC_CMD_GET_COMMON_AP |  |
| 652 | NET_START_WPS_MODE_V20 | 2536 | E_BC_CMD_START_WPS_MODE |  |
| 654 | NET_IMAGE_STATUS_REPORT_V20 | 2538 | E_BC_CMD_IMAGE_STATUS_REPORT | yes |
| 655 | NET_GET_AI_EXTEND_REC_V20 | 2539 | E_BC_CMD_GET_AI_EXTEND_REC |  |
| 656 | NET_SET_AI_EXTEND_REC_V20 | 2540 | E_BC_CMD_SET_AI_EXTEND_REC |  |
| 657 | NET_REPORT_PTZ_STATUS_V20 | 2541 | E_BC_CMD_REPORT_PTZ_STATUS | yes |
| 660 | NET_DONGLE_SUB1G_CTRL_V20 | 2543 | E_BC_CMD_DONGLE_SUB1G_CTRL |  |
| 661 | NET_GET_DONGLE_SUB1G_PAIRED_LIST_V20 | 2544 | E_BC_CMD_GET_PAIRED_DONGLE_LIST |  |
| 662 | NET_DONGLE_SUB1G_DEV_OPT_V20 |  |  |  |
| 663 | NET_DONGLE_SUB1G_SCAN_LIST_REPORT_V20 | 2547 | E_BC_CMD_SCAN_DONGLE_LIST_REPORT | yes |
| 664 | NET_GET_DONGLE_SENSOR_INFO_V20 | 2548 | E_BC_CMD_GET_DONGLE_SENSOR_INFO |  |
| 665 | NET_IFTTT_ADD_V20 | 2549 | E_BC_CMD_ADD_LINKAGE_IPC |  |
| 666 | NET_IFTTT_DEL_V20 | 2550 | E_BC_CMD_DELETE_LINKAGE_IPC |  |
| 667 | NET_IFTTT_UPDATE_V20 | 2551 | E_BC_CMD_UPDATE_LINKAGE_IPC |  |
| 668 | NET_IFTTT_GET_V20 | 2552 | E_BC_CMD_GET_LINKAGE_IPC |  |
| 682 | NET_GET_HYBRIDGE_CFG_V20 | 2567 | E_BC_CMD_GET_HYBRIDGE_CFG |  |
| 683 | NET_SET_HYBRIDGE_CFG_V20 | 2568 | E_BC_CMD_SET_HYBRIDGE_CFG |  |
| 684 | NET_SET_DONGLE_LARGE_BATTERY_STATUS | 2569 | E_BC_CMD_SET_DONGLE_LARGE_BATTERY_STATUS |  |
| 685 | NET_GET_IFTTT_ID_LIST_V20 | 2570 | E_BC_CMD_GET_IFTTT_ID_LIST |  |
| 688 | NET_GET_SCENE_SCHEDULE_CFG_V20 | 2587 | E_BC_CMD_GET_SCENE_SCHEDULE_CFG |  |
| 689 | NET_SET_SCENE_SCHEDULE_CFG_V20 | 2588 | E_BC_CMD_SET_SCENE_SCHEDULE_CFG |  |
| 691 | NET_DEVICE_AUTH_STATUS_V20 | 2586 | E_BC_CMD_GET_DEVICE_AUTH_STATUS |  |
| 693 | NET_TALK_STATUS_REPORT_V20 | 2575 | E_BC_CMD_REPORT_TALK_STATUS | yes |
| 694 | NET_GET_PIR_MOTION_DETECT_CFG_V20 | 2576 | E_BC_CMD_GET_PIR_MOTION_DETECT_CFG |  |
| 695 | NET_SET_PIR_MOTION_DETECT_CFG_V20 | 2577 | E_BC_CMD_SET_PIR_MOTION_DETECT_CFG |  |
| 700 | NET_GET_HOMEKIT_INFO_V20 | 2581 | E_BC_CMD_GET_HOMEKIT_INFO |  |
| 703 | NET_GET_RUNNINGLOG_V20 | 2582 | E_BC_CMD_GET_RUNNINGLOG_CFG |  |
| 704 | NET_SET_RUNNINGLOG_V20 | 2583 | E_BC_CMD_SET_RUNNINGLOG_CFG |  |
| 707 | NET_GET_AF_MODE_CFG_V20 | 2578 | E_BC_CMD_GET_PTZ_RATIO_MODE_CFG |  |
| 708 | NET_SET_AF_MODE_CFG_V20 | 2579 | E_BC_CMD_SET_PTZ_RATIO_MODE_CFG |  |
| 709 | NET_MANUAL_FOCUS_V20 | 2580 | E_BC_CMD_MANUAL_PTZ_FOCUS |  |
| 723 | NET_REPORT_COORDINATE_POINT_V20 | 2585 | E_BC_CMD_REPORT_COORDINATE_POINT | yes |
| 724 | NET_SET_COORDINATE_POINT_V20 | 2584 | E_BC_CMD_SET_COORDINATE_POINT |  |
| 726 | NET_SET_HOMEKIT_INFO_V20 | 2589 | E_BC_CMD_SET_HOMEKIT_INFO |  |
| 728 | NET_CHN_BIND_CLOUD_V20 | 2592 | E_BC_CMD_CHN_BIND_CLOUD |  |
| 730 | NET_GET_CHN_ENC_CAPABILITY_V20 | 2593 | E_BC_CMD_GET_CHN_ENC_CAPABILITY |  |
| 733 | NET_GET_SCENE_ALARM_CFG_V20 | 2590 | E_BC_CMD_GET_SCENE_ALARM_CFG |  |
| 734 | NET_SET_SCENE_ALARM_CFG_V20 | 2591 | E_BC_CMD_SET_SCENE_ALARM_CFG |  |
| 736 | NET_SEPARATE_CONFIG_REPORT_V20 | 2594 | E_BC_CMD_SEPARATE_CONFIG_REPORT | yes |
| 738 | NET_GET_CHANNEL_LENSTYPE_INFO_V20 | 2595 | E_BC_CMD_GET_CHANNEL_LENSTYPE_INFO |  |
| 739 | NET_GET_AI_ENHANCE_DETECT_V20 | 2597 | E_BC_CMD_GET_AI_ENHANCE_DETECT |  |
| 740 | NET_SET_AI_ENHANCE_DETECT_V20 | 2598 | E_BC_CMD_SET_AI_ENHANCE_DETECT |  |
| 742 | NET_GET_PTZ_INFO_V20 | 2596 | E_BC_CMD_GET_PTZ_INFO |  |
| 743 | NET_VERIFY_USER_V20 | 2599 | E_BC_CMD_VERIFY_USER |  |
| 745 | NET_GET_CHANNEL_EVENT_TYPE_LIST_V20 | 2600 | E_BC_CMD_CHANNEL_EVENT_TYPE_LIST |  |
| 750 | NET_GET_AI_BOOST_INFO_V20 |  |  |  |
| 751 | NET_GET_AI_TASK_V20 |  |  |  |
| 752 | NET_SET_AI_TASK_V20 |  |  |  |
| 753 | NET_REPORT_AL_TASK_ALARM_V20 |  |  |  |
| 754 | NET_QUERY_AI_TASK_START_V20 |  |  |  |
| 755 | NET_QUERY_AI_TASK_NEXT_V20 |  |  |  |
| 756 | NET_QUERY_AI_TASK_STOP_V20 |  |  |  |
| 757 | NET_GET_SUMMARY_REPORT_INFO_V20 |  |  |  |
| 758 | NET_QUERY_SUMMARY_REPORT_INFO_V20 |  |  |  |
| 759 | NET_GET_EVENT_LOG_DESC_RSP_V20 |  |  |  |
| 765 | NET_SET_YOLOWORLD_LABEL_V20 | 2603 | E_BC_CMD_SET_YOLO_WORLD_LABEL |  |
| 767 | NET_GET_BATTERY_TYPE_V20 | 2606 | E_BC_CMD_GET_BATTERY_TYPE |  |
| 768 | NET_SET_BATTERY_TYPE_V20 | 2607 | E_BC_CMD_SET_BATTERY_TYPE |  |
| 771 | NET_GET_ADAPTER_WORKMODE_CFG_V20 | 2601 | E_BC_CMD_GET_ADAPTER_WORKMODE_CFG |  |
| 772 | NET_SET_ADAPTER_WORKMODE_CFG_V20 | 2602 | E_BC_CMD_SET_ADAPTER_WORKMODE_CFG |  |
| 773 | NET_GET_VOICE_CHANGER_CFG_V20 | 2608 | E_BC_CMD_GET_VOICE_CHANGER_CFG |  |
| 774 | NET_SET_VOICE_CHANGER_CFG_V20 | 2609 | E_BC_CMD_SET_VOICE_CHANGER_CFG |  |
| 779 | NET_GET_ADAPTER_WORKMODE_DIY_CFG_V20 | 2610 | E_BC_CMD_GET_ADAPTER_WORKMODE_DIY_CFG |  |
| 780 | NET_SET_ADAPTER_WORKMODE_DIY_CFG_V20 | 2611 | E_BC_CMD_SET_ADAPTER_WORKMODE_DIY_CFG |  |
| 781 | NET_GET_SWITCH_DEVICE_FILE_INFO_V20 | 2612 | E_BC_CMD_GET_SWITCH_DEVICE_FILE_INFO |  |
| 782 | NET_SET_SWITCH_DEVICE_FILE_INFO_V20 | 2613 | E_BC_CMD_SET_SWITCH_DEVICE_FILE_INFO |  |
| 783 | NET_GET_SWITCH_DEVICE_STATUS_V20 | 2614 | E_BC_CMD_GET_SWITCH_DEVICE_STATUS |  |
| 784 | NET_SET_SWITCH_DEVICE_STATUS_V20 | 2615 | E_BC_CMD_SET_SWITCH_DEVICE_STATUS |  |
| 787 | NET_GET_WEBHOOK_CFG_V20 | 2634 | E_BC_CMD_GET_WEBHOOK_CFG |  |
| 788 | NET_SET_WEBHOOK_CFG_V20 | 2635 | E_BC_CMD_SET_WEBHOOK_CFG |  |
| 789 | NET_GET_DOORBELL_AUDIO_CFG_V20 | 2616 | E_BC_CMD_GET_DOORBELL_AUDIO_CFG |  |
| 790 | NET_SET_DOORBELL_AUDIO_CFG_V20 | 2617 | E_BC_CMD_SET_DOORBELL_AUDIO_CFG |  |
| 791 | NET_WEBHOOK_TRIGGER_V20 | 2636 | E_BC_CMD_WEBHOOK_TRIGGER |  |
| 792 | NET_GET_DOORBELL_LED_RGB_CFG_V20 | 2618 | E_BC_CMD_GET_DOORBELL_LED_RGB_CFG |  |
| 793 | NET_SET_DOORBELL_LED_RGB_CFG_V20 | 2619 | E_BC_CMD_SET_DOORBELL_LED_RGB_CFG |  |
| 795 | NET_GET_CROSS_CAMERA_TRACK_CFG_V20 |  |  |  |
| 796 | NET_SET_CROSS_CAMERA_TRACK_CFG_V20 |  |  |  |
| 797 | NET_GET_DOORLOCK_CFG_V20 | 2644 | E_BC_CMD_GET_DOORLOCK_CFG |  |
| 798 | NET_SET_DOORLOCK_CFG_V20 | 2645 | E_BC_CMD_SET_DOORLOCK_CFG |  |
| 799 | NET_DEL_THIRD_CLOUD_AUTH_V20 | 2633 | E_BC_CMD_DEL_THIRD_CLOUD_AUTH |  |
| 803 | NET_GET_FEATURE_TRACK_CFG_V20 | 2642 | E_BC_CMD_GET_FEATURE_TRACK_CFG |  |
| 804 | NET_SET_FEATURE_TRACK_CFG_V20 | 2643 | E_BC_CMD_SET_FEATURE_TRACK_CFG |  |
| 805 | NET_SWITCH_BATTERY_ADAPTER_MODE_V20 | 2641 | E_BC_CMD_SWITCH_BATTERY_ADAPTER_MODE |  |
| 808 | NET_FILE_FIND_ZIP_V20 | 2639 | E_BC_CMD_SEARCH_RECFILES_ZIP |  |
| 809 | NET_FIND_ALARM_VIDEO_ZIP_V20 | 2640 | E_BC_CMD_SEARCH_ALARM_VIDEOS_ZIP |  |
| 810 | NET_REPORT_PTZ_TASK_STATUS_V20 | 2648 | E_BC_CMD_REPORT_PTZ_TASK_STATUS | yes |
| 811 | NET_PANORAMA_STITCH_CONTROL_V20 | 2649 | E_BC_CMD_PANORAMA_STITCH_CONTROL |  |
| 812 | NET_GET_ZOOM_INFO_V20 | 2646 | E_BC_CMD_GET_ZOOM_MULTIPLE |  |
| 813 | NET_SET_ZOOM_V20 | 2647 | E_BC_CMD_SET_ZOOM_MULTIPLE |  |
| 814 | NET_IMPORT_AI_MODEL_V20 | 2696 | E_BC_CMD_IMPORT_AI_MODEL |  |
| 815 | NET_DELETE_AI_MODEL_V20 | 2697 | E_BC_CMD_DELETE_AI_MODEL |  |
| 816 | NET_GET_AI_MODEL_CFG_V20 | 2698 | E_BC_CMD_GET_AI_MODEL_CFG |  |
| 817 | NET_SET_AI_MODEL_CFG_V20 | 2699 | E_BC_CMD_SET_AI_MODEL_CFG |  |
| 818 | NET_GET_HUMAN_BLUR_CFG_V20 | 2656 | E_BC_CMD_GET_HUMAN_BLUR_CFG |  |
| 819 | NET_SET_HUMAN_BLUR_CFG_V20 | 2657 | E_BC_CMD_SET_HUMAN_BLUR_CFG |  |
| 820 | NET_GET_POLYGON_PRIVACY_MASK_V20 | 2665 | E_BC_CMD_GET_POLYGON_PRIVACY_MASK |  |
| 821 | NET_SET_POLYGON_PRIVACY_MASK_V20 | 2666 | E_BC_CMD_SET_POLYGON_PRIVACY_MASK |  |
| 822 | NET_PT_POSITION_REPORT_V20 | 2651 | E_BC_CMD_REPORT_PT_POSITION | yes |
| 823 | NET_GET_POWER_SUPPLY_MODE_V20 | 2652 | E_BC_CMD_GET_POWER_SUPPLY_MODE |  |
| 827 | NET_GET_REC_TASK_STATUS_V20 | 2653 | E_BC_CMD_GET_REC_TASK_STATUS |  |
| 828 | NET_SET_REC_TASK_STATUS_V20 | 2654 | E_BC_CMD_SET_REC_TASK_STATUS |  |
| 830 | NET_GET_NEW_ENC_CAPABILITY_V20 | 2655 | E_BC_CMD_GET_NEW_ENC_PROFILE |  |
| 831 | NET_REPORT_AI_MODEL_ALARM_V20 | 2700 | E_BC_CMD_AI_MODEL_EVENT_REPORT | yes |
| 834 | NET_GET_PT_POS_CALIBRATION_V20 | 2671 | E_BC_CMD_GET_PT_POS_CALIBRATION |  |
| 835 | NET_SET_PT_POS_CALIBRATION_V20 | 2672 | E_BC_CMD_SET_PT_POS_CALIBRATION |  |
| 836 | NET_GET_SCENE_SCHEDULE_CFG_V2_V20 | 2658 | E_BC_CMD_GET_SCENE_SCHEDULE_CFG_V2 |  |
| 837 | NET_SET_SCENE_SCHEDULE_CFG_V2_V20 | 2659 | E_BC_CMD_SET_SCENE_SCHEDULE_CFG_V2 |  |
| 838 | NET_GET_WEBHOOK_NOTIFICATION_CFG_V20 | 2662 | E_BC_CMD_GET_WEBHOOK_NOTIFICATION_CFG |  |
| 839 | NET_SET_WEBHOOK_NOTIFICATION_CFG_V20 | 2663 | E_BC_CMD_SET_WEBHOOK_NOTIFICATION_CFG |  |
| 840 | NET_TEST_WEBHOOK_NOTIFICATION_V20 | 2664 | E_BC_CMD_TEST_WEBHOOK_NOTIFICATION |  |
| 841 | NET_REPORT_SUBSCRIBE_V20 | 2661 | E_BC_CMD_SET_REPORT_SUBSCRIBE |  |
| 842 | NET_PT_AUTO_CALIB_CTRL_V20 | 2668 | E_BC_CMD_PT_AUTO_CALIB_CONTROL |  |
| 843 | NET_REPORT_PT_AUTO_CALIB_PROGRESS_V20 | 2669 | E_BC_CMD_REPORT_PT_AUTO_CALIB_PROGRESS | yes |
| 844 | NET_GET_PT_AUTO_CALIB_STATUS_V20 | 2670 | E_BC_CMD_GET_PT_AUTO_CALIB_STATUS |  |
| 845 | NET_DEVICE_LIMITATION_REPORT_V20 | 2667 | E_BC_CMD_DEVICE_LIMITATION_REPORT | yes |
| 846 | NET_SMART_AI_RULE_POS_REPORT_V20 | 2680 | E_BC_CMD_REPORT_SMART_AI_RULE_POS | yes |
| 847 | NET_GET_SCENE_DEF_BY_ID_V20 | 2660 | E_BC_CMD_GET_SCENE_DEF_BY_ID |  |
| 848 | NET_GET_LOG_FILE_CFG_V20 | 2676 | E_BC_CMD_GET_LOG_FILE_CFG |  |
| 849 | NET_SET_LOG_FILE_CFG_V20 | 2677 | E_BC_CMD_SET_LOG_FILE_CFG |  |
| 852 | NET_GET_SPORT_RECORD_CFG_V20 | 2673 | E_BC_CMD_GET_SPORT_RECORD_CFG |  |
| 853 | NET_SET_SPORT_RECORD_CFG_V20 | 2674 | E_BC_CMD_SET_SPORT_RECORD_CFG |  |
| 854 | NET_GET_AI_ALARM_SAMPLE_OVERVIEW_V20 | 2690 | E_BC_CMD_GET_AI_ALARM_SAMPLE_OVERVIEW |  |
| 855 | NET_SET_AI_ALARM_SAMPLE_OVERVIEW_V20 | 2691 | E_BC_CMD_SET_AI_ALARM_SAMPLE_OVERVIEW |  |
| 856 | NET_QUERY_AI_ALARM_SAMPLE_START_V20 | 2692 | E_BC_CMD_QUERY_AI_ALARM_SAMPLE_START |  |
| 857 | NET_QUERY_AI_ALARM_SAMPLE_NEXT_V20 | 2693 | E_BC_CMD_QUERY_AI_ALARM_SAMPLE_NEXT |  |
| 858 | NET_QUERY_AI_ALARM_SAMPLE_STOP_V20 | 2694 | E_BC_CMD_QUERY_AI_ALARM_SAMPLE_STOP |  |
| 859 | NET_BATCH_AI_ALARM_SAMPLE_V20 | 2695 | E_BC_CMD_BATCH_AI_ALARM_SAMPLE |  |
| 860 | NET_REPORT_SPORT_RECORD_STATUS_V20 | 2675 | E_BC_CMD_REPORT_SPORT_RECORD_STATUS |  |
| 861 | NET_GET_UI_CFG_V20 | 2678 | E_BC_CMD_GET_UI_CFG |  |
| 862 | NET_SET_UI_CFG_V20 | 2679 | E_BC_CMD_SET_UI_CFG |  |
| 863 | NET_GET_NIGHT_VISION_MODE_V20 | 2684 | E_BC_CMD_GET_NIGHT_VISION_MODE |  |
| 864 | NET_SET_NIGHT_VISION_MODE_V20 | 2685 | E_BC_CMD_SET_NIGHT_VISION_MODE |  |
| 865 | NET_GET_NIGHT_VISION_SCENE_V20 | 2686 | E_BC_CMD_GET_NIGHT_VISION_SCENE |  |
| 866 | NET_SET_NIGHT_VISION_SCENE_V20 | 2687 | E_BC_CMD_SET_NIGHT_VISION_SCENE |  |
| 869 | NET_PT_MANUAL_CALIB_CTRL_V20 | 2688 | E_BC_CMD_PT_MANUAL_CALIB_CONTROL |  |

## Appendix B: XML root elements known to the SDK

From the table at 0x873df4 (363 names; internal IDs in `.ai_local/tmp/agent-native/xmltag-ids.txt`):

`IOOutputPortStatusList`, `IOInputPort`, `IOOutputPort`, `AutoReboot`, `Serial`, `Compression`, `ServerPort`, `HttpPort`, `HttpsPort`, `RtspPort`, `RtmpPort`, `OnvifPort`, `HandleException`, `LinkType`, `Dhcp`, `AutoIp`, `AutoDns`, `Ip`, `Dns`, `Net3g`, `Pppoe`, `Uid`, `ConfigFileInfo`, `PARAM_DATA_V20`, `DisplayOutput`, `Restore`, `Ddns`, `VideoInput`, `InputAdvanceCfg`, `FormatDisk`, `HddInfoList`, `HddInitList`, `FileInfoList`, `Dst`, `Email`, `LoginUser`, `LoginNet`, `AccessInfo`, `AuthInfo`, `IpcVersionList`, `RandomPassword`, `Ntp`, `OsdChannelName`, `OsdDatetime`, `MD`, `AiCfg`, `AiDetectCfg`, `SMBCfg`, `HideAlarm`, `VideoLost`, `Shelter`, `CameraCfg`, `Preview`, `IpFilter`, `Ftp`, `aiExtendRecord`, `pirDtectCfg`, `afMode`, `RunningLog`, `PtzControl`, `PtzPreset`, `PtzGuard`, `PtzCruise`, `ManualRec`, `RecordCfg`, `Record`, `RecTaskStatus`, `VersionInfo`, `HomeKitInfo`, `SystemGeneral`, `Norm`, `Upnp`, `UserList`, `AccessUserList`, `PerformanceInfo`, `OnlineUserList`, `PasswordOnBoot`, `PtzAlarmOut`, `Snap`, `CropSnap`, `FtpTask`, `ReplaySeek`, `RtspUrl`, `AlarmEvent`, `AbilitySupport`, `AbilityInfo`, `StreamInfoList`, `EncCapList`, `DeviceInfo`, `LoginErrInfo`, `AlarmEventList`, `imageStatusList`, `yoloWorldEventList`, `aiModelEventList`, `HeartBeat`, `ChannelInfoList`, `IOTInfoList`, `DayRecords`, `Wifi`, `wifiRspList`, `WifiSDB`, `expandWifi`, `rptStationList`, `ScanAp`, `commonWifiList`, `WifiSignal`, `RfAlarm`, `PushRspInfo`, `Encryption`, `Support`, `PTOP`, `hybridge`, `sceneSchedule`, `sceneScheduleV2`, `LedState`, `TalkAbility`, `TalkConfig`, `AutoUpdate`, `OnlineNewFirmwareInfo`, `EmailTask`, `PushTask`, `AudioTask`, `BuzzerTask`, `RtmpOpt`, `rfAlarmCfg`, `RFTestStart`, `RFTestStop`, `Electricity`, `upgradeState`, `AutoFocus`, `PtzZoomFocus`, `zoomInfo`, `Crop`, `apModeInfo`, `DeviceException`, `Net3g4gInfo`, `Net3g4gModuleInfo`, `CloudBindInfo`, `CloudUploadCfg`, `NasUploadCfg`, `CloudLoginKey`, `findAlarmVideo`, `alarmVideoInfo`, `BaseDevOnlineList`, `BaseRfAlarmCfg`, `BaseWifiQRCode`, `LongTimePreview`, `BatteryInfo`, `BatteryList`, `BatteryRemainList`, `audioFileInfo`, `audioCfg`, `AudioEncodeAbility`, `FloodlightTask`, `FloodlightStatusList`, `dcOutPutStatusList`, `FloodlightScheduleListV2`, `DayNightThreshold`, `BindNasInfoList`, `RecordEnable`, `EmailEnable`, `FtpEnable`, `PushEnable`, `BuzzerEnable`, `timelapseCfg`, `timelapseTasks`, `timelapseDateTbl`, `TimelapseFileSearch`, `FactoryTestMode`, `FactoryTestInfo`, `DevBodyCode`, `MesTestStat`, `MicTestStat`, `PtzAutoTest`, `NetworkDiagnosisData`, `PushCfg`, `AiTrackData`, `PushTestResult`, `CloudTestResult`, `FtpTestResult`, `EmailTestResult`, `audioFileInfoList`, `SmartPlugEnable`, `ScheduleList`, `Timer`, `SmartPlugEnableReport`, `SmartPlugJogSwitch`, `SmartPlugPowerOnState`, `ReplayStreamInfo`, `SmartPlugNextTask`, `IOTBindInfoList`, `IOTActionList`, `GpsInfo`, `SmartPlugLinkLog`, `SnapMultiCamera`, `IOInCfg`, `IOOutCfg`, `IOOutTask`, `BinoStitch`, `StitchAndDc`, `FacStitchEcs`, `ImageFileInfo`, `inspectionFileInfo`, `intelligentFileInfo`, `exportCoverPic`, `T1MicTest`, `PowerSaving`, `CloudTask`, `GDPRCfg`, `AutoReply`, `featureTrackCfg`, `sportRecordCfg`, `sportRecordStatus`, `humanBlurCfg`, `PolygonPrivacyMask`, `trackLimit`, `ptzCurPos`, `trackSchedule`, `aiDenoise`, `fishEyeCfg`, `largeBattery`, `DongleLargeBatteryInfo`, `DongleLargeBatteryStatus`, `powerMode`, `afAlgorithm`, `certificateInfo`, `banCtrl`, `NetInfo`, `previewReplayReport`, `previewReplayLimit`, `ftpServerOption`, `ftpServerCfg`, `scanList`, `nasAuthInfo`, `photoRecord`, `kitApCfg`, `dongleSensorInfo`, `dongleSub1gList`, `dingdongList`, `dingdongDeviceOpt`, `dingdongCfg`, `dingdongUpgradeStatList`, `paginationSearch`, `UsbDeviceInfo`, `BackupState`, `DeiveAudioCfg`, `aiSnapTlps`, `snaptlpsEnableCfg`, `PushClientID`, `PushUserLsit`, `linkageIdList`, `PushClientState`, `findEventLog`, `eventLogInfo`, `EventLogBrief`, `imageSummary`, `imageInfoResult`, `intelligentAnswer`, `smartQueryInfo`, `BackupStartInfo`, `RecEncCfg`, `sceneAlarmCfg`, `RecordPrompt`, `CrosslineDetect`, `SmartAIRulePos`, `IntrusionDetect`, `LoiteringDetect`, `CrosslineDetect`, `LegacyDetect`, `LossDetect`, `devManage`, `ptzStat`, `sleepStatus`, `modifyCfg`, `ThirdCloudCfg`, `ThirdCloudTask`, `ThirdCloudTestResult`, `ThirdCloudStatus`, `ThirdAuth`, `linkageList`, `IFTTTList`, `manualRecList`, `SirenStatusList`, `dingdongCtrl`, `batteryUsage`, `batteryStatus`, `sleepState`, `captureModeCfg`, `timingCaptureCfg`, `mobileTraceCfg`, `clipAreaStatus`, `gpsCfg`, `longRunModeCfg`, `topologyInfo`, `sceneModeCfg`, `sceneListID`, `sceneCfg`, `dingdongSilentMode`, `dcOutPut`, `logFileList`, `logFileCfg`, `UICfg`, `NightVisionMode`, `NightVisionScene`, `BatteryMode`, `PeripheralList`, `ptzStatus`, `ptzTaskStatus`, `PtAutoCalibProgress`, `PtAutoCalibStatus`, `PtPosCalibration`, `PTZPosReport`, `YoloWorldCfgList`, `YoloWorldTypeList`, `pdodCfg`, `textFeature`, `AiModelList`, `coordinatePointList`, `deviceAuthStatus`, `separateCfg`, `lensTypeInfo`, `ptzInfo`, `aiEnhanceDetect`, `eventTypeList`, `AdapterWorkModeCfg`, `powerSupplyMode`, `tamperAlarmCfg`, `batteryType`, `AdapterWorkModeDIYCfg`, `VoiceChangerCfg`, `deviceSwitchFile`, `deviceSwitchStatus`, `DoorbellAudioCfg`, `DoorbellLedRgbCfg`, `webhookCfg`, `webhookTrigger`, `WebhookNotificationCfgList`, `WebhookNotificationTest`, `DoorLockCfg`, `AiBoostInfo`, `AiTask`, `AiTaskAlarm`, `AiTaskQuery`, `AiTaskQueryResult`, `SummaryReport`, `alarmSummary`, `alarmTypes`, `frequentlyPeople`, `alarmTrend`, `alarmTypeSummary`, `EventLogDetail`, `AiAlarmSampleOverview`, `AiAlarmSampleQuery`, `AiAlarmSampleQueryResult`, `AiAlarmSampleBatch`, `AiAlarmSampleBatchResult`, `historySummaryQuery`, `historySummaryQueryResult`, `crossCameraTrackCfg`, `activeLimitations`, `AiDetectModelCfg`, `AiSubClassifyModelCfg`, `AiRegionStateModelCfg`
