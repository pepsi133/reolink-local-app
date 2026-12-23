# Official app: the React Native layer

Scope: the React Native (RN) JavaScript bundle of the official Reolink Android app 4.65.4.20261130
(package `com.mcu.reolink`, versionCode 801), read statically. File:
`.ai_local/tmp/apk/unz/base/assets/index.android.bundle` (68 MB, Metro bundle, Expo SDK 53, Hermes not used,
plain minified JS). Java cross-references are in `.ai_local/tmp/apk/jadx/sources/` (below: `jadx:`).

Markers: **[confirmed]** = seen in code; **[inferred]** = reasoned from code but not proven;
**[open]** = open question. "Module N" = Metro module id N of this build (ids change between builds).

## Key findings

1. **Live view, SD-card playback and download-to-phone are not RN.** They are native (Java/Kotlin plus
   `libBCSDKWrapper.so`). RN code never uses the playback or download strings (`remote_playback_*`); those
   strings live only in the Android resources. [confirmed]
2. **RN implements settings and side flows:** device settings ("RemoteConfig", about 330 pages), NVR/Hub/light
   profile pages, event-log search, cloud AI search and cloud-clip download, message center, login, device add,
   smart-home linking, cloud linkage, device sharing. [confirmed]
3. **RN never talks to a camera itself.** No `api.cgi`, no `cgi-bin`, no RTSP/RTMP URL, no own WebSocket, no
   TCP. Every device operation goes through one bridge call, `NativeModules.NativeLib.jsonApiPost(url, json)`,
   which calls `BCSDK_JsonApiRequest` in the BC SDK. The answer comes back as a JSON string on the RN event
   `Callback`. The SDK then speaks Baichuan (TCP 9000) or P2P to the device. [confirmed for the bridge;
   the wire protocol is inferred]
4. **The BC SDK has an in-process "JSON API"**: about 500 commands addressed as `/json_api/<group>/<cmd>`, for
   example `/json_api/encode/getEncodeCfg`. RN uses about 450 of them. The names and JSON shapes are a useful map
   of device features, but they are **not a network protocol**: the new app must still implement Baichuan.
   [confirmed: URL list in `libBCSDKWrapper.so` strings; inferred: not on the wire]
5. **Stream quality names are confirmed in RN code:** `mainStream` = **Clear**, `extendStream` = **Balanced**,
   `subStream` = **Fluent** (module 10471, `STREAM_TYPE_I18N`). Numeric stream types used with the SDK:
   main 0, sub 1, mobile 2, extend 4 (module 5993 `EPlayerStreamType`, and `BC_STREAM_TYPE_E` in
   `jadx: com/android/bc/jna/BCSDKWrapperLibrary.java`). [confirmed]
6. **RN has its own small live player** (`BCNativePlayer` native view + `NativeLib.startLive(handle, channel,
   streamType)` -> `BCSDK_LiveOpen`). It is used only inside settings editors (privacy mask, PTZ ranges, doorbell
   install preview, bino-stitch). [confirmed]
7. **Download by time exists as a JSON command** (`download/startDownloadByTime`, start/end time, stream type,
   destination file, progress events). In RN it is used only by the opt-in "video donation" flow (upload a clip to
   Reolink). It shows the parameter shape the SDK needs for a time-range MP4 download. [confirmed]
8. **Zoom and focus:** `ptz/getZoomAndFocusCfg` and `ptz/operateZoomAndFocus` with `{action, pos}`. RN uses them
   in settings sliders. The live-view zoom/focus controls are native. [confirmed]
9. **JS network calls go only to Reolink cloud/CDN hosts** (`apis.reolink.com`, `pushx.reolink.com`,
   `my.reolink.com`, `cloud.reolink.com`, `home-cdn.reolink.us`, `cdn.reolink.com`, ...). Details in
   `docs/official-app/cloud-endpoints.md`, section "React Native layer". Analytics and feature flags go through
   native calls (`trackEvent`, `getStartUpFeatures`). [confirmed]

## 1. How to navigate the bundle

- The bundle is one long Metro file: `__d(function(g,r,i,a,m,e,d){...}, ID, [deps])`. A small splitter wrote one
  file per module to `.ai_local/tmp/agent-rn/mods/<ID>.js` (13,277 modules). The 36 translation tables (one per
  language, about 43 MB) were moved to `.ai_local/tmp/agent-rn/i18n/`. English is module 6154.
- Helper outputs (scratch, not in git): `agent-rn/urls.tsv` (JSON-API url, cmd, module), `agent-rn/http2.tsv`
  (cloud HTTP calls with base-URL type), `agent-rn/native_json_api_urls.txt` (the 500 `/json_api/...` URLs found
  in `libBCSDKWrapper.so`), `agent-rn/enums.json` (all `E...` enums), `agent-rn/deps.json` (dependency graph).
- Important: a string in the i18n tables does **not** mean RN implements the screen. The tables are shared with
  the native app. Always check that a key is used in a code module.

## 2. Features and screens implemented in RN

Native code opens an RN "container" with a root component name and a router payload
(`NativeLib.jumpToPage('RnRemoteConfig' | 'LoginContainer' | 'LinkContainer' | 'DeviceAddContainer', json)`,
modules 1326, 1328, 1330, 7429). Root components are registered in module 0. [confirmed]

| Root component (module 0) | Config module | What it contains (route enum, module) | ui-flows.md tie-in |
|---|---|---|---|
| `RemoteConfig` | 7990 | Device settings: `EPage` (module 7818, about 330 pages) such as `Stream`, `StreamType`, `Ptz`, `CruiseSettings`, `Record`, `RecordScheduleList`, `Storage`, `VideoExport`, `PrivacyMask`, `Audio_ReplyAudio`, `Audio_DefaultReply`, `Audio_MyAudio`, `Network`, `DeviceInfo`, `Upgrade`, `TimeLapse*`, `DetectionAlarm*`, `WebhookTool`. Routes are partly server-driven ("slot schema", see section 6). | Header gear icon (section 2). Not needed for priorities 1-3. |
| `DeviceProfile` | 11943 | `EPage` (module 9586): `NvrHome`, `NVRChannelContent`, `HubHome`, `ChannelListPage`, `EventLogsQuery`, `EventLogsQueryByText`, `WeeklyReportScreen`, `AiSummary`, light/chime/repeater pages. | NVR/Hub home pages; event-log list opens the native `EventLogPlayer` (section 4.6). |
| `Cloud` | 7927 | `ECloudPage` (module 7929): `AiSearch`, `SearchResult`, `AiSearchIntroduction`, `VideoDonation`, `VideoDonation_UploadVideo`, `CloudVideoDownload`. | Cloud only. Out of scope. |
| `MessageCenter` | 12460 | `MessageCenter`, `SystemMessage` (module 12463). | Out of scope (notifications). |
| `Login` | 12571 | `ELoginPage` (module 12574): account login, MFA, reset password. | Cloud account. Out of scope. |
| `DeviceAdd` | 12610 | `ERouteNames` (module 12617): QR/Wi-Fi/Bluetooth setup, `UidInput`, `NearbyDevices`, `DeviceList`. | Device add. Not in ui-flows. |
| `SmartHome` | 13185 | `ESmartHomePage` (module 13187): Alexa / Google Home linking. | Out of scope. |
| `CloudLinkage` | 13211 | `ELinkageRouteNames` (module 13212). | Out of scope. |
| `Tools` | 13253 | `DecryptQrCode`. | Out of scope. |
| `CloudDeviceShareInMe` | 13260 | `EDeviceShareRouteNames` (module 13261). | Out of scope. |
| `TestTool` | 755 | Developer tools (`DevToolsApp`). | - |

### 2.1 What is native, with evidence

| ui-flows.md item | Where | Evidence |
|---|---|---|
| 1. Multi-camera grid | Native | No RN route for a grid; RN jumps to native `HomePage` (36 call sites). [confirmed] |
| 2. Single live view, toolbar, Clear/Balanced/Fluent menu | Native | RN jumps to native `PreviewPage` with `{handleId, channelId, subFunction}` (modules 9271, 9272, 10929). The labels exist in Android resources (`common_clarity_stream_*` in `jadx/resources/res/values/strings.xml`). [confirmed] |
| 2. Doorbell "Quick Reply" button | Native button; RN only for the reply-audio settings pages | `smart_bell_quick_reply_title` is in Android resources; RN pages `Audio_ReplyAudio` etc. (modules 8978, 9050, 11250) use `common_quick_reply_*` keys. Out of scope. [confirmed] |
| 3. Playback, "Loading video info...", "Start playback..." | Native | `remote_playback_getting_files` and `remote_playback_cell_status_opening` occur only in i18n tables, never in a code module (0 hits in `agent-rn/mods`). The keys exist in `jadx/resources/res/values/strings.xml`. [confirmed] |
| 4. Download screen, "up to 120 seconds" | Native | Only in Android resources: `remote_playback_menu_download_time_tip` with a `%s` placeholder for the limit. No RN key contains "120 seconds". [confirmed] So the 120 s limit is a native setting, value filled at run time. [inferred] |
| Event list -> play the event clip | RN list, native player | Module 12281: `jumpToPage({handle, infos:[{...event, id, channelId, offset:-1}]}, 'EventLogPlayer')`. [confirmed] |

Other native pages RN jumps to: `StoragePage`, `PlayerModeSettings`, `CloudPlayer`, `DeviceInit`,
`DeviceLogin`, `DeviceUpgrade`, `HubSetup`, `HomeKit` (all via `nativeApi.jumpToPage(params, name)`). Some
settings pages exist in both worlds and a cloud feature flag picks one (`app_rn_switch_control`, module 12274:
RN `Storage` vs native `StoragePage`). [confirmed]

## 3. The bridge: native modules called from JS

All custom modules are created in `jadx: com/manager/NativeLibPackage.java` (`createNativeModules`,
`createViewManagers`). [confirmed]

| JS name | Java class (`jadx: com/manager/...`) | Use in RN |
|---|---|---|
| `NativeLib` | `NativeLibModule` (`NAME = "NativeLib"`, 135 `@ReactMethod`s) | Everything device-related: JSON API, live, device list, open/close device, navigation, tokens, analytics. |
| `NativeInterfaceModule` | `NativeInterfaceModule` | Brightness, keep-awake, open URL, user agent, `saveMediaToAlbum`, audio record. |
| `CloudVideoDownloader` | `CloudVideoDownloaderModule` | Cloud clip download (`startCloudVideoDownload(id, url, keyMapJson)`, pause/continue/abort, `decryptWith25519`). Cloud only. |
| `CalendarPickerModule` | `CalendarPickerModule` | Native date pickers: `showCalendarPicker(paramsJson, cb)`, `showSingleCalendarPicker`. |
| `AppConfigModule` | `AppConfigModule` | `getAppConfig(key)`, `getAppVersionInfo()`. |
| `OnDemandResource` | `OnDemandResourceModule` | `checkResourcesState`, `requestResource`. |
| View `BCNativePlayer` | `com/components/player/NativePlayerViewManager` | RN-embedded live view (section 4.2). |
| View `EventLogCoverView` | `com/components/coverview/EventLogCoverViewManager` | Event thumbnail. |

Third-party TurboModules (`RNPermissions`, `ReactNativeBlobUtil`, `RNSkiaModule`, `ReanimatedModule`, ...) are
standard libraries and have no camera role. [confirmed]

### 3.1 NativeLib methods relevant to the priorities

| JS call (wrapper module) | Java (`NativeLibModule`) | What it does |
|---|---|---|
| `jsonApiPost(url, json)` (5964) | `jsonApiPost(String, String, Promise)` | `BCSDK_JsonApiRequest(url, utf8(json))`; resolves the SDK return code. Section 4.1. [confirmed] |
| `startLive(handleId, channelId, streamType)` (1321) | `startLive(int,int,int,Promise)` | Posts to the device thread, then `BCSDK_LiveOpen(handle, channel, streamType, 0, RenderFrameCallBackManager.getStreamCallBack(...), null)`. Resolves 0 on success. [confirmed] |
| `stopLive(handleId, channelId, streamType)` (1321) | `stopLive` | `BCSDK_LiveClose(handle, channel, streamType)`. [confirmed] |
| `openDevice(handleId)` (1231) | `openDevice(int, Promise)` | `Device.openDeviceAsyncForRN` (login). Timeout wrapper 120 s. [confirmed] |
| `closeDevice(handleId)` | `closeDevice` | `BCSDK_DeviceForceClose(handle, 1)`. [confirmed] |
| `addDevice(uid, username, password)` (via `platformAPI.addDevice`, 5964) | `addDevice` | Native device manager adds a device; resolves the new handle (>= 0). [confirmed] |
| `getDeviceList()` | `getDeviceList` | JSON list of devices built from `DeviceManager.getAllOrderDeviceList()`. [confirmed] |
| `getDeviceStates(handleId)` | `getDeviceStates` | Device/login state; RN compares it with `EDeviceCode` (module 1307). [inferred] |
| `getResolution(handle, channel, streamType)`, `getDeviceChannelCover(...)`, `getSnapFilePath(...)` | same names | Helpers for the embedded player and thumbnails. [confirmed in Java; JS shapes not checked] |
| `jumpToPage(name, json)` | `jumpToPage` | Opens a native page (section 2.1). [confirmed] |
| `getStartUpFeatures()` | `getStartUpFeatures` | Cloud feature flags as JSON (section 6). [confirmed] |
| `trackEvent(type, id, pageId+'_rn', json, uploadNow)`, `submitTrackEventLogs(json)` | same | Analytics through native. [confirmed] |

Device identity in RN is always the native **handle** (`handleId`, an int from the native device manager), plus
`channel` (0-based), optional `subChannel` and `channelType`. RN never sees the camera IP or password after
`addDevice`. [confirmed]

## 4. Device operations from RN

### 4.1 The JSON API channel (all device commands)

Request path (module 5964 `PlatformAPI.post` -> `_handlePost`; module 1232 `buildPostOptions`): [confirmed]

1. The caller gives `{url:'<group>/<cmd>', data:{cmd, channel?, subChannel?, channelType?, param?}, handleId,
   params?, timeout?}`.
2. Before sending, RN calls `openDevice(handle)` if the device state is not `DEVICE_OPENSUCCESS` (2).
3. Final URL: `/json_api/<group>/<cmd>?device=<handle>[&cmdIdx=<n>]` (query built with `qs.stringify`). Body: the
   `data` object as JSON. Example: url `/json_api/encode/getEncodeCfg?device=3`, body
   `{"cmd":"getEncodeCfg","channel":0}`.
4. `jsonApiPost` resolves a send code. Accepted: `10000` SUCCESS, `10008` NEED_WAIT, `-113` BUSY. Anything else
   fails the call at once (`EJsonApiPostCode`, module 1307).
5. The answer arrives asynchronously. Native side: `BCSDK_JsonApiRegister()` at app start
   (`jadx: com/android/bc/global/GlobalApplication.java`), a loop calling `BCSDK_JsonApiRespond(buffer, len)`
   (`jadx: com/reolink/devices/JsonApiDispense$job$1.java`), a Kotlin flow, then
   `NativeLibPackage.sendMessage(str, "data")`, which emits RN event `Callback` with `{data: "<json>"}`
   (`jadx: com/manager/NativeLibModule$initialize$1.java`, `NativeLibPackage.java`).
6. RN matches the answer by `device` + `cmd` + `channel` + `subChannel` + `channelType` + `cmdIdx`. Response
   fields: `cmd`, `device`, `channel`, `subChannel`, `channelType`, `cmdIdx`, `statusInfo.code`, `value`.
   `statusInfo.code == 0` is success; other codes are in `EJsonCallbackCode` (module 1307), for example
   `10` PASSWORD_ERROR, `1008` CMD_NOT_SUPPORT, `1103` MAIN_STREAM_BUSY, `1105` REC_KEY_DISMATCH.
7. Default timeout 120 s (`DEFAULT_POST_TIMEOUT_120S`); `startDownloadByTime` uses 3,600,000 ms;
   `eventLogSearchOnce` uses 30 s.

The same JSON API is used by a few native Kotlin screens (`jadx: com/reolink/devices/JsonApiRepository.java`,
11 files reference `/json_api/`). [confirmed]

### 4.2 Live view inside RN (settings editors only)

- Component: `requireNativeComponent('BCNativePlayer')` (module 5985). Java: `NativePlayerViewManager`
  (`getName() = "BCNativePlayer"`), `@ReactPropGroup(customType="playArguments", names={"handleId","channelId",
  "streamType","isRender"})` on an `RNBCTextureView`. [confirmed]
- Start/stop: module 5997 `PhysicalStreamRegistry.acquire`: `openDevice(handle)`, then
  `startLive(handle, channel, streamType)`. Streams are reference-counted and keyed by handle/channel/stream type.
  The default strategy is `single-per-handle` (module 5995): starting a second stream type on the same device
  stops the first. [confirmed] This hints that one live stream per device per client is the safe default.
  [inferred]
- `streamType` numbers (module 5993 `EPlayerStreamType`): `0` main, `1` sub, `2` mobile, `4` extend. They match
  `BC_STREAM_TYPE_E` (`E_BC_STREAM_MAIN=0, SUB=1, MOBILE=2, EXTERN=4, TALK=5, FEATURE_TRACK=6`). [confirmed]
- Used by: `ImmersionModePlayer` (9472), install-guide preview (9404, 9614, 10658), bino-stitch (11187),
  horizontal tracking range (11275), privacy-mode position (11351), privacy/track mask with zoom/focus drawer
  (9749, 9762), `LivePreviewPlayer` (13034). [confirmed]

### 4.3 Stream quality: Clear / Balanced / Fluent

| UI label (i18n key) | JSON stream key | SDK stream type |
|---|---|---|
| Clear (`common_clarity_stream_clear`) | `mainStream` | 0 |
| Balanced (`common_clarity_stream_balanced`) | `extendStream` (device may report `externStream`) | 4 |
| Fluent (`common_clarity_stream_fluent`) | `subStream` | 1 |

Source: module 10471 `STREAM_TYPE_I18N`; module 7091 maps `externStream` to `extendStream`; module 7727
`streamTypeMap = {0:'mainStream', 1:'subStream', 2:'mobileStream', 4:'extendStream'}`. [confirmed]

Encoding commands (module 7091), all with `channel` and optional `subChannel`: [confirmed]

- `encode/getEncodeCfg` -> `value` has `mainStream`, `subStream`, `extendStream`, each with `width`, `height`,
  `frameRate`, `bitRate` (kbps), `gop`, `encType` (`vbr`/`cbr`), `videoEncType` (`h264`/`h265`), `audio`,
  `encodeProfile`. Shape from the mock in module 7366 `streamConfig`.
- `encode/setEncodeCfg` with `param` = the same structure.
- `encode/getNewEncodeTable` -> `value.encCapList[]` of `{type, resolution:{width,height}, framerateTable[],
  bitrateTable[], defaultGop, defaultBitrate, defaultFramerate, videoEncType, videoEncTypeList[]}`.
- `encode/getEncodeTable` (older form).

### 4.4 Download a time range to a file (`download/startDownloadByTime`)

Module 7213 (API) and module 7726 `downloadDeviceVideoFile` (only caller, video-donation flow): [confirmed]

1. Subscribe to SDK report `downloadByTimeProgress` (`{device, value:{progress: 0..100}}`).
2. Call `download/stopDownloadByTime` first (clears a stale task; errors ignored).
3. Call `download/startDownloadByTime` with `param`:
   `{startTime:'YYYY-MM-DD HH:mm:ss', endTime:'YYYY-MM-DD HH:mm:ss', streamType:'mainStream'|'subStream'|'extendStream',
   logicChnBitmap, dstFile:'<app cache>/<name>', tempFolder:'<app cache>', needMotionTrajectory:false, uid, channel}`,
   timeout 1 h. The call returns when the download ends.
4. Call `download/stopDownloadByTime` again; `value.items[0].dstFile` is the finished MP4 path.

Native side: `BCSDKDownloader::startDownloadByTime(int, const char*, uint64, BC_TIME, BC_TIME, BC_STREAM_TYPE_E,
const char*, const char*, int)` (mangled symbol in `.ai_local/tmp/native/libBCSDKWrapper.so.strings.txt`) and JNA
`BCSDK_StartDownloadByTime(int, int, String, long, BC_TIME, BC_TIME, int, String, String, int)`
(`jadx: com/android/bc/jna/BCSDKWrapperLibrary.java`). The JSON fields map onto these arguments. [inferred]
The 64-bit `logicChnBitmap` suggests NVR channel selection by bitmap. [inferred]

The native playback "Download" screen probably uses the same SDK downloader (`BCSDK_StartDownloadByTime` or
`BCSDK_StartDownloadFile`), not this JSON command. [open; see the Java-layer document]

### 4.5 Zoom, focus and PTZ (module 7067)

| url | data | Notes |
|---|---|---|
| `ptz/getZoomAndFocusCfg` | `{cmd, channel}` | `value` holds current positions keyed by action name (store sets `value.<action> = pos`, module 7083). [confirmed] |
| `ptz/operateZoomAndFocus` | `{cmd, channel, param:{action, pos}}`, `params:{cmdIdx:0}` | `action` comes from the slider type: `zoom` or `focus` (module 9756 labels `common_Zoom`/`common_Focus`). Exact action strings sent: [open], see section 8. |
| `ptz/ptzControl` | `{cmd, channel, subChannel, param:{action, speed}}` | Actions seen: direction names (`leftUp`, `stop`, ...), `startCruise`/`stopCruise` with `patrolId` (modules 9271, 11351). Guarded by `guardPtzCommand` (module 7068). [confirmed] |
| `ptz/getCurPosition` | `{cmd, channel, subChannel}` | [confirmed] |
| `ptz/getAutoFocusCfg`, `ptz/setAutoFocusCfg`, `ptz/getAutoFocusAlgoCfg`, `ptz/setAutoFocusAlgoCfg` | `channel`, `param` | Autofocus settings. [confirmed] |
| `ptz/getPtzControlAbility`, `ptz/getPtzCruiseCfg`, `ptz/setPtzCruiseCfg`, `ptz/getPtzRatioModeCfg`, `ptz/setPtzRatioModeCfg`, `ptz/getPtzTaskStatus` | | [confirmed] |

The SDK also registers `ptz/setPtzManualFocus`, `ptz/getZoomMultipleCfg`, `ptz/setZoomMultipleCfg`,
`ptz/moveToPosition`, `ptz/ptz3DLocation`, `ptz/getPtzPresetCfg` (not used by RN). [confirmed in
`agent-rn/native_json_api_urls.txt`]

### 4.6 Event-log search (alarm events)

Module 7172 / 7092; used by `EventLogsQuery` pages (DeviceProfile) and cross-camera features: [confirmed]

- `eventLog/getEventLogAbility`, `eventLog/getEventTypeList`.
- `eventLog/eventLogSearchOpen` with `param` like `{startTime:{year,month,day,hour,minute,second},
  endTime:{...}, desc, notSearchVideo, logTypeBits, alarmType:[...], mode, chnBit, ...}` -> `value.searchHandle`.
- `eventLog/eventLogSearchOnce` with `{searchHandle, ...}` -> `value:{searchHandle, finished, eventLog:[...]}`;
  repeat until `finished`.
- `eventLog/eventLogSearchClose` with `{searchHandle}`.
- `eventLog/eventLogBrief` with `{logTypeBits:1, startTime, endTime}` (weekly report counts, module 12283).
- Each event has `hasRecFile`; tapping opens native `EventLogPlayer` with `{handle, infos:[{...event, id,
  channelId, offset:-1}]}` (module 12281).

This is an **event** list, not the SD-card file list. It may still help a "day with events" view. [inferred]

### 4.7 Recording search commands that RN does not use

`libBCSDKWrapper.so` registers these JSON commands, which RN never calls: `record/getRecFileDay`,
`record/recordFilesSearchZip`, `record/alarmVideosSearch`, `record/alarmVideosSearchZip`,
`record/getPlayerAbility`, `record/getPreviewReplayLimitCfg`. [confirmed: strings] Their names fit the playback
calendar (days with recordings) and the day's file list. Native Java mentions `getRecFileDay` and
`getPlayerAbility` only in `DeviceBean`, `IDeviceBean` and `PlayerOnlineTimeTip`. [confirmed] What Baichuan
messages they produce: [open].

### 4.8 SDK report events seen by RN

`sdkReportListener.on(...)` (module 7044): `channelStatusReport`, `connectionStateChange`, `netInfoReport`,
`sleepStateReport`, `downloadByTimeProgress`, `timelapseDownloadProgress`, `ptzTaskStatusReport`,
`floodlightStatReport`, `getAbilityCallback`, `sportRecordStatusReport`, `dingDongScanListReport`,
`textVersionConflictReport`. They arrive on the same `Callback` event. [confirmed]

### 4.9 JSON API inventory

- RN: about 450 distinct `cmd` values in about 26 groups (`alarm`, `surveillance`, `audio`, `net`, `battery`,
  `display`, `ptz`, `eventLog`, `encode`, `record`, `storage`, `system`, `download`, `timelapse`, ...).
  Full url/cmd/module list: `.ai_local/tmp/agent-rn/urls.tsv`.
- SDK: 500 URLs in `libBCSDKWrapper.so`; 266 of them are not used by RN.
- Useful for the new app as a feature map: `system/getChannelStatus`, `system/getSystemVersionInfo`,
  `ability/getAbility`, `device/getDeviceAuthStatus`, `display/snap`, `display/getOsdCfg`,
  `record/getRecordCfg`, `storage/getStorageHardDiskCfg`. [confirmed names; shapes per module in urls.tsv]

## 5. Does RN talk to cameras directly?

No. [confirmed]

- 0 hits for `api.cgi`, `cgi-bin`, `rtsp://`, `rtmp://`, `:9000` in the code modules (`agent-rn/mods`). Positive
  control: the same search tool finds `jsonApiPost` in modules 1307, 5964, 6496.
- `WebSocket` appears only in React Native core polyfills; there is no `new WebSocket(` in app code.
- `fetch` is used only for cloud/CDN URLs, remote-config files and media `HEAD` checks (modules 6004, 7423, 7743,
  5925, 5930).
- Every device call goes through `platformAPI.post` (module 5964) or `invokeSDK` (module 1026, injected in module
  7986 as a thin wrapper around `platformAPI.post`), and then `NativeLib.jsonApiPost`.
- Live video in RN is a native view fed by `BCSDK_LiveOpen`.

## 6. Cloud, analytics and feature flags (summary)

- HTTP client: `RNFetch` (module 5957, `BaseFetch` in module 6004) over `fetch`. It picks a base URL by
  `baseUrlType` (`DEFAULT_API`, `PUSH`, `REOLINK_API`, `OFFICIAL`, ...) from env configs (module 6141 prod,
  6096 dev, 6142 review). It sets `User-Agent` from native `getRequestUserAgent()` and refreshes tokens on expiry.
- Analytics: no JS SDK (no Firebase/Amplitude/Sentry code); events go to native `trackEvent` and
  `submitTrackEventLogs`.
- Feature flags: native `getStartUpFeatures()` (keys in module 7407, for example `app_rn_switch_control`,
  `remote_config_strategy`, `text_encoder`). `remote_config_strategy.bundles.v1.downloadUrl` is fetched by JS and
  drives the server-defined settings layout ("slot schema", modules 7423, 7425, 7798).
- Full host and path list: `docs/official-app/cloud-endpoints.md`, section "React Native layer".

None of this is needed for a LAN-only app.

## 7. What this means for the new app

1. Live, playback and download logic must come from the native layer and Baichuan research, not from RN.
2. Use the RN-confirmed quality mapping: Clear = main (0), Balanced = extend (4, "extern"), Fluent = sub (1).
3. Treat the JSON API names and shapes as a feature catalogue and as a guide to which Baichuan messages exist.
4. A download job needs: start/end local time, stream type, channel (NVR: channel bitmap), output file, progress
   events, and an explicit stop that returns the file. Model the app's download API the same way.
5. Zoom/focus: one "operate" call with `{action, pos}` and one "get config" call that returns current positions.
6. Plan for one live stream per device per client by default (RN's `single-per-handle` strategy).

## 8. Open questions / what to verify dynamically

Use frida on the owner's rooted phone. Suggested hooks:

| Goal | Hook |
|---|---|
| Log every JSON command from RN and native | Java `com.manager.NativeLibModule.jsonApiPost(String,String,Promise)`; also `com.android.bc.jna.BCSDKWrapperLibrary.BCSDK_JsonApiRequest` (JNA interface: hook the native export `BCSDK_JsonApiRequest` in `libBCSDKWrapper.so`, args `char* url`, buffer). |
| Log every JSON answer and report | Native `BCSDK_JsonApiRespond(buf, len)` (read `buf` on return), or Java `com.manager.NativeLibPackage$Companion.sendMessage(String,String)`. |
| Exact zoom/focus `action` strings and `pos` ranges | Same hooks while moving the zoom/focus sliders in Settings -> privacy mask. Compare with what native live view sends (hook `BCSDK_*Zoom*`/`BCSDK_*Focus*` exports). |
| Which Baichuan message ids each JSON command produces | Capture TCP 9000 while calling `encode/getEncodeCfg`, `ptz/operateZoomAndFocus`, `download/startDownloadByTime`; decrypt with the method in `docs/research/baichuan-protocol.md`. |
| How native playback searches files | Hook `BCSDK_JsonApiRequest` and other `BCSDK_*Search*`/`BCSDK_*Rec*` exports while opening Playback; check whether `record/getRecFileDay` or `record/recordFilesSearchZip` are used. |
| Native download and the 120 s limit | Hook `BCSDK_StartDownloadByTime` and `BCSDK_StartDownloadFile` while using the Download screen; log stream type, times, path. |
| Live stream type numbers | Hook `BCSDK_LiveOpen(handle, channel, streamType, ...)` while switching Clear/Balanced/Fluent; expect 0/4/1. |

Other open points:

- Is `logicChnBitmap` required for single cameras, and what value does the app send? [open]
- Do `eventLog` results include SD-card file names or only times? [open]
- The server-driven settings layout (`remote_config_strategy`) can change RN routes without an app update. [inferred]
