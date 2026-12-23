# Official Reolink Android app — Java/Kotlin layer (static analysis)

App: `com.mcu.reolink` 4.65.4.20261130 (versionCode 801). Method: static reading of the jadx output only.
Nothing was run. No phone, camera or network was touched.

**Path alias.** `J/` = `.ai_local/tmp/apk/jadx/sources/` (relative to the repository root).
Native libraries are in `.ai_local/tmp/apk/unz/v7a/lib/armeabi-v7a/`. Scratch lists made for this report:
`.ai_local/tmp/agent-java/jna-sigs.txt` (all 1,255 JNA signatures) and `jna-consts.txt` (all constants).

**Tags.** **[code]** = confirmed in code. **[inferred]** = my reading, not proven. **[open]** = open question.

Related: `docs/official-app/ui-flows.md` (screens), `docs/official-app/cloud-endpoints.md` (hosts),
`docs/research/baichuan-protocol.md` (wire protocol).

---

## Key findings

1. **The Java side talks to the Reolink SDK through JNA, not JNI.** `J/com/android/bc/jna/BCSDKWrapperLibrary.java`
   is a `com.sun.jna.Library` interface loaded with `Native.loadLibrary("BCSDKWrapper", …)`. It declares
   **1,255 methods whose Java names are exactly the C export names** (`BCSDK_*`) of `libBCSDKWrapper.so`.
   There is no RegisterNatives table. The ~700 `J/com/android/bc/jna/*.java` classes are JNA `Structure`s with
   `getFieldOrder()`, i.e. a typed C header of the SDK. [code]
2. All protocol work (login, local/P2P/relay choice, Baichuan framing, decode, MP4 muxing) is **inside the native
   SDK**. Java only fills structs, calls `BCSDK_*`, and receives results in callbacks. [code]
3. **Calls are asynchronous.** Most `BCSDK_Remote*` calls return 0 at once. The answer arrives later in
   `OnDeviceStatusCallback(hDevice, BC_CMD_DATA, user)` with `bcCmd` (an `E_BC_CMD_*` id), `bcRspCode` and a
   pointer to the reply struct. [code]
4. **Add by IP needs no cloud.** `DeviceAddFragment.saveDeviceInfo()` (login type 1) creates a device with
   IP + port (default 9000) and an **empty UID**, then calls `BCSDK_AddDevice` with `iAuthMode = 0` (password).
   [code] After login the app asks the camera for its UID (`E_BC_CMD_GET_UID`, 2122) and stores it. [code]
   From then on the SDK gets host **and** UID, so it may fall back to P2P. [inferred]
5. **Clear / Balanced / Fluent = stream type 0 / 4 / 1** (`E_BC_STREAM_MAIN=0`, `E_BC_STREAM_EXTERN=4`,
   `E_BC_STREAM_SUB=1`), from `StreamGroup.Companion.getStreamTypeWithClarity()`. [code]
6. **Rendering:** the native SDK decodes (option `BCSDK_SetUseHardwareDecoder`) and hands **YUV planes** to Java in
   `RENDER_FRAME_DESC`. Java copies them into `YUVFrameData` and draws them with OpenGL ES shaders in
   `J/com/android/bc/bcsurface/`. No Java `MediaCodec` is used for video. [code]
7. **Playback:** month calendar = `BCSDK_RemoteGetRecFileDaysByChannel` (one bit per day). Day file list =
   `BCSDK_RecordFilesSearch` or `…Zip` (results in batches of up to 200). Playback is either **V1 by file name**
   (`BCSDK_PlaybackOpen`) or **V2 by time** (`BCSDK_PlaybackOpenV2` with the day's time ranges), chosen by the
   device ability `IsSupportPlaybackV2`. [code]
8. **Download = `BCSDK_StartDownloadByTime`** (time range, stream type), output **.mp4**, progress via
   `E_BC_CMD_DOWNLOAD_CUT_PROGRESS` (2148). `BCSDK_StartDownloadFile` is declared but **never called**. [code]
   The **120 s limit is only a UI rule** (`DownLoadPicker`: ±60 s around a midpoint). [code]
9. **Zoom/focus:** absolute position via `BCSDK_RemoteStartZoomFocus` (`cmd` 0 = zoom, 1 = focus, `iPos`),
   range from `BCSDK_RemoteGetZoomFocusInfo`; continuous moves via `BCSDK_PTZControl` (`PTZ_ZOOMINC=12`,
   `PTZ_ZOOMDEC=11`, `PTZ_FOCUSDEC=13`, `PTZ_FOCUSINC=14`, `PTZ_STOP=0`). [code]
10. **No Reolink account is needed** for local devices: `GlobalApplication` logs "application onCreate, not login"
    and continues; cloud-only paths are gated by `AccountManager.isLogin()` or `Device.getIsCloudDevice()`. [code]
    But the app still makes many HTTPS calls at start-up (see section 9). [code]
11. **Device passwords** are stored in the app's local database. The new app must have its own design for this: a key in
    Android Keystore. [code]
12. Many settings screens are React Native, but they are **switched on by a server flag**
    (`AppRnSwitchControlManager`). Live, playback, download and PTZ are **native Android**. [code]

---

## 1. Architecture

### 1.1 Layers

| Layer | Where | Notes |
|---|---|---|
| Native UI (Activities/Fragments, Kotlin+Java) | `J/com/android/bc/` (`player/`, `player/playerv2/`, `playback/`, `deviceconfig/`, `deviceList/`, `remoteConfig/`) | Live view, playback, download, PTZ console, device list, IP/UID add. [code] |
| React Native screens | `J/com/rnclient/*Activity.java`, bundle `assets/index.android.bundle` | Login (`RNLoginActivity`), cloud (`RNCloudActivity`), device add for some models (`DeviceAddActivity`), settings (`RemoteConfigActivity` → component "RemoteConfig"), message center, smart home, device profile, tools. [code] |
| RN ↔ native bridge | `J/com/manager/NativeLibModule.java` (+ `NativePlayerViewManager`) | `@ReactMethod`s such as `addDevice`, `openDevice`, `startLive`, `stopLive`, `jsonApiPost` call the same SDK. [code] |
| Device/stream managers | `J/com/android/bc/global/`, `J/com/android/bc/devicemanager/`, `J/com/reolink/devices/` | See 1.4. |
| SDK binding (JNA) | `J/com/android/bc/jna/BCSDKWrapperLibrary.java` + structs in the same package | 1,255 `BCSDK_*` methods. [code] |
| Small JNI helpers | `J/com/reolink/sdk/BCSDKWrapperJni.java`, `J/com/bc/library/api/JniAPI.java`, `JniAudio.java` | See 1.3. |
| Native | `libBCSDKWrapper.so` (SDK), `libJniAPI.so`, `libJniAudio.so`, ffmpeg libs | Other agents cover these. |

### 1.2 Native vs React Native features

| Feature | Implementation | Evidence |
|---|---|---|
| Device list, live view, quality switch | Native | `BCPlayerFragment`, `player/playerv2/*`, `StreamManager` [code] |
| Playback (calendar, list, timeline, seek) | Native | `player/playerv2/playbackpage/PlaybackViewModel`, `PlaybackV2Fragment`, `ConsolePlaybackFragment` [code] |
| Download | Native | `player/consolefragment/ConsoleDownloadFragment`, `playback/PlaybackDownloadHelper` [code] |
| PTZ / zoom / focus | Native | `player/consolefragment/ptz/PtzRepository`, `PtzControlUseCase` [code] |
| Add by IP / by UID | Native, with an RN path for some models | `deviceconfig/DeviceAddFragment`; RN when `AppConfig.getForceRnDeviceAdd()` (debug only) or when the cloud device profile says `initFlowVersion == 1` [code] |
| Settings pages | RN **only if** the server enables the feature | `global/startup/AppRnSwitchControlManager.isRnEnable(RNFeature)`; the feature list (`RNFeature`: wifi, pir, display, storage, …) comes from the start-up response. [code] Without network the switch lists are empty → native pages. [inferred] |
| Account, cloud, notifications | RN + native | `RNLoginActivity`, `account/cloud/*`, `pushmanager/*` [code] |

### 1.3 The native bridge

**JNA interface** `BCSDKWrapperLibrary` [code]
- Line ~530: `JNA_LIBRARY_NAME = "BCSDKWrapper"`, `INSTANCE = Native.loadLibrary(…)`.
- Method name = C symbol name. Java `int` = C `int`; `ByteBuffer`/`IntBuffer` = out-pointers;
  `Structure` = pointer to struct; `Structure.ByValue` = struct passed by value (e.g. `BASE_CONTEXT_T.ByValue`,
  `BC_TIME.ByValue`, `DEVICE_OPEN_CTX.ByValue`).
- Struct layout = `getFieldOrder()` order plus the array sizes set in each constructor (natural ARM alignment).
  Example: `DEVICE_LOGIN_DESC` order `iAuthMode, port, uidPort, name[256], host[1024], uid[128], username[32],
  password[32], authCode[64]`.
- Callback interfaces (inner interfaces of `BCSDKWrapperLibrary`, around line 3027–3120):

| Interface | C signature (from Java) | Use |
|---|---|---|
| `OnDeviceStatusCallback` | `void (int hDevice, BC_CMD_DATA byValue, void* user)` | All async replies and reports. |
| `ConnectDataCallback` | `void (void*)` | Raw connect data (`SDKDeviceManager.sdk_dataCallback`). |
| `OnRenderFrameCallback` | `void (int hDevice, int channel, int streamType, RENDER_FRAME_DESC*, void*)` | Decoded live/playback frames. |
| `OnDeviceFoundCallback` | `void (DEVICE_LOCATION_DESC*, void*)` | LAN discovery. |
| `OnDataFrameCallback`, `OnSDKDataFrameCallback` | raw `DATA_FRAME_DESC` (undecoded media) | Declared; not used for live/playback in Java. [code] |
| `OnLogPrintFn` | `void (int level, char* tag, char* msg)` | SDK log into app log. |

`BC_CMD_DATA` field order: `bcCmd, cmdIdx, bcRspCode, channelId, subChannelId, channelType, hdevice, pRspData, dataLen`. [code]

**JNI class `com.reolink.sdk.BCSDKWrapperJni`** (also in `libBCSDKWrapper.so`, standard `Java_…` exports) [code]
`getTlvDataAiRects`, `getTlvDataPicType`, `getTlvDataRotate`, `getTlvDataSmartAiItems`, `getTlvDataSmartAiState` —
they parse the AI-box TLV attached to frames. Not needed for the new app.

**JNI class `com.bc.library.api.JniAPI`** (`libJniAPI.so`, `Java_com_bc_library_api_JniAPI_*`) [code]
`nativeCreateBuffer`, `nativeFreeBuffer`, `nativeMemCopy`, `nativeYUVTORGB32` (snapshots),
`nativeEncodeUDPPacket` / `nativeDecodeUDPPacket` (used only by `Device.UDPRemovePushFromServer()` to talk to
`push.reolink.com:9504`). `JniAudio` = AAudio player/recorder.

### 1.4 Manager classes above the bridge

| Class | Role | Key methods → SDK |
|---|---|---|
| `J/com/android/bc/global/GlobalApplication.java` | App start, SDK init, network change | `initSdk()` → `BCSDK_SetStatMode(1,2)`, `BCSDK_Open(SDK_INIT_CTX)`, `BCSDK_RegisterLogFuc`, `BCSDK_LoggerInit/Open`, `BCSDK_JsonApiRegister`, `BCSDK_SetClientModel(Build.MODEL)`; network receiver → `BCSDK_P2PSwitchNet`, `BCSDK_SetNetworkType` [code] |
| `J/com/android/bc/global/DeviceManager.java` | Device list, add to SDK | `addDeviceToSdk()` → `BCSDK_AddDevice`; `modifyDevice` → `BCSDK_ModifyDevice` [code] |
| `J/com/reolink/devices/deviceManager/SDKDeviceManager.java` | Newer Kotlin variant; owns the global callbacks | `addDevice(DBDevice)`, `sdk_callback` dispatches `BC_CMD_DATA` to `DeviceConfigStorage`/`ChannelConfigStorage` and to `AppRouterService.sdkCallback` [code] |
| `J/com/android/bc/global/GlobalAppManager.java` | DB + list, LAN discovery | `BCSDK_StartDevicesAutoOpen(10)`, `BCSDK_StartDeviceSearchLoop(10)`, device-found auto-add [code] |
| `J/com/android/bc/devicemanager/Device.java` (~10k lines) | One NVR/camera | `sdkOpenDevice()` → `BCSDK_DeviceForceOpen`; `handleSdkCallback()` (line ~716, big `switch` on `bcCmd`); `remoteGetRecordFileDays`; `startDownloadSdk`; `getDeviceConnectType` [code] |
| `J/com/android/bc/devicemanager/Channel.java` (~8k lines) | One channel | `remoteFileSearchStart`, `remoteSetZoomOrFocus`, `remotePtz*`, `handleSdkCallback()` (line ~911) [code] |
| `J/com/android/bc/devicemanager/stream/StreamManager.java` | Creates stream groups per channel | `createLiveStreamGroup`, `createPlaybackStreamGroup` [code] |
| `…/stream/LiveStreamGroup.java`, `LiveStream.java` | Live | `BCSDK_LiveOpen/LiveClose/LiveMute/GetIsLiveOpen` [code] |
| `…/stream/PlaybackStreamGroup.java`, `PlaybackWrapperStream.java`, `PlaybackV1Stream.java`, `PlaybackV2Stream.java`, `PlaybackStream.java` | Playback | `BCSDK_PlaybackOpen/OpenV2/Start/Pause/Stop/Close/CloseV2/Seek/SeekV2` [code] |
| `J/com/android/bc/playback/PlaybackDownloadHelper.java` | Download | → `Device.startDownloadSdk` → `BCSDK_StartDownloadByTime` [code] |
| `J/com/android/bc/player/consolefragment/ptz/PtzRepository.java` | PTZ/zoom/focus | → `Channel.remotePtz*`, `remoteSetZoomOrFocus`, `remoteGetZoomAndFocusInfo` [code] |
| `J/com/bc/library/util/subscriptionCenter/CmdSubscriptionCenter` | Pub/sub of callback results by `E_BC_CMD_*` id | `subscribe(cmd, device, delegate, …)`, `publish(…)` [code] |

**Async pattern** (used everywhere): `device.postAsync(command, E_BC_CMD_X, delegate, timeoutSeconds)` runs the
`BCSDK_*` call on the device thread, then waits for the matching `E_BC_CMD_X` callback. [code]

---

## 2. SDK initialisation

- `GlobalApplication.initSdk()` fills `SDK_INIT_CTX` (`uid_type, area, trans, p2p_log_path[128], p2p_log_max_file_size,
  user_config_path[256]`) from `J/com/bc/library/base/AppConfig.java`. In the production build `getSdkArea()`,
  `getTrans()` and `getP2pType()` all return **0**; other values exist only in test builds (MMKV keys
  `KV_SETTINGS_SDK_AREA`, `KV_SETTINGS_SDK_TRANS`, `KV_SETTINGS_P2P_VERSION`). [code] Meaning of the values: [open].
- `BCSDK_SetUseHardwareDecoder(byte)` from a user setting. [code]
- On network change: `BCSDK_P2PSwitchNet()` then `BCSDK_SetNetworkType(BC_NET_TYPE)`
  (`NONE=0, ETHER=1, WIFI=2, 3G4G=3`). [code]
- `GlobalAppManager`: `BCSDK_StartDevicesAutoOpen(10)` and `BCSDK_StartDeviceSearchLoop(10)` (LAN search,
  probably every 10 s). [code] [inferred: unit]

---

## 3. Adding a device

### 3.1 By IP address (local)

Flow [code]:
1. `J/com/android/bc/deviceconfig/DeviceAddFragment.java` `saveDeviceInfo()`, `mLoginType == 1`: reads IP and port,
   rejects duplicates (`GlobalAppManager.getDeviceByIP`), sets `uid = ""`, `ip`, `port`,
   `DBDevice.isManualIpAddDevice = true`, then `loginDeviceUseCase.login(device, 1)`.
2. `LoginDeviceUseCaseKt.tryAddDevice()` → `DeviceManager.addDeviceToSdk()` + `GlobalAppManager.addDeviceToDbAndDeviceList()`.
3. `DeviceManager.addDeviceToSdk(device, false, false)` fills `DEVICE_LOGIN_DESC`:

| Field | Value | Note |
|---|---|---|
| `iAuthMode` | 0 | `BC_DEVICE_AUTH_MODE_PASSWORD=0`, `SIGNATURE=1`, `AUTHCODE=2` |
| `port` | device port, **9000** if empty | `ProductRelatedInfo.DEFAULT_DEVICE_PORT = "9000"` |
| `uidPort` | **2018** (mains) / **2015** (battery) | `Device.NORMAL_DEVICE_UID_PORT`, `BATTERY_DEVICE_UID_PORT` |
| `name`, `host`, `uid`, `username`, `password`, `authCode` | from the device record | default user `admin` (`DEFAULT_DEVICE_USER_NAME`) |

   `DEVICE_CALLBACK_DESC`: `func = SDKDeviceManager.sdk_callback`, `connectDataCallback`, `userData = NULL`,
   **`jsonApiEnable = 1`**. `BCSDK_AddDevice(login, callbacks, IntBuffer err)` returns the **device handle**
   (`hDevice`); `err == -112` means "already added".
4. Then `BCSDK_SetDeviceNeedAutoOpen(h, 1)` for mains devices, and `BCSDK_DeviceStatOpen(h)` if
   `IsSupportPreviewWithLogin`.
5. Login = `BCSDK_DeviceForceOpen(h, DEVICE_OPEN_CTX{async, autoPreviewCtx, quickOpenCtx})`. The state arrives as
   `E_BC_CMD_CONNECTION_STATE_CHANGE` (9001) / `BCSDK_GetDeviceState`:
   `NOTREADY=0, OPENING=1, OPENSUCCESS=2, OPENFAILED=3, OPENTIMEOUT=4, NOTONLINE=5, PASSWORDERROR=6, CLOSING=7,
   CLOSED=8, ABANDON=9`.
6. In the login callback (`Device`, around line 8445) the app calls `remoteGetUidInfo()` → `BCSDK_RemoteGetUidInfo`
   **when the stored UID is empty**. The
   `E_BC_CMD_GET_UID` (2122) handler stores `cUid` into the DB **if the stored UID is empty**
   (`Device.handleSdkCallback`, around line 1250).

### 3.2 By UID (P2P)

- Same fragment, `mLoginType == 2` (or QR scan in `Zxing/CaptureFragment`): `uid` set, `ip = ""`, `port = "9000"`,
  password = default, then the same `addDeviceToSdk` (`iAuthMode = 0`). [code]
- `BCSDK_GetP2PType(uid)` classifies a UID: `BC_P2P_TYPE_NONE=0, IOTC=1, BC=2, SONG=3`
  (`Device.getIsSongP2PDevice()`). [code]
- Before the native add flow, the app may fetch a **device profile from the cloud**
  (`DeviceProfileManager`, `POST …/v2/devices/profile`) to pick an RN or native init flow. It falls back to the native
  flow when no profile is available. [code] [inferred: offline behaviour]

### 3.3 Other add paths

- **LAN discovery auto-add**: `GlobalAppManager` device-found callback (`DEVICE_LOCATION_DESC`: `eDVRType, iChanNum,
  ip[…], isSongDevice, mac, name, port, uid`) auto-adds a new device with IP, port and UID if the user enabled
  auto-add. [code]
- **RN**: `NativeLibModule.addDevice(uid, name, password)` → `AppRouterServiceImpl.addDevice()` (UID only). [code]
- **Cloud devices** (`DBDevice.isCloudDevice`, bound to a Reolink account): `addDeviceToSdk(device, false, true)` uses
  `iAuthMode = 1` (signature) with only the UID; before each login the app gets a token from
  `apis.reolink.com/v2/devices/access-authorization/` (`DeviceListRepository.openDevice`) and passes it with
  `BCSDK_DeviceSetLoginCache(h, "v3", token)`. "Share" devices use `iAuthMode = 2` + `authCode`. [code]
  **Not needed for the new app.**

### 3.4 Storage of devices and credentials

| What | Where | Evidence |
|---|---|---|
| Device list (current) | SQLite **`reolink_new.db`**, greenDAO, table `DBDEVICE` (columns incl. `DEVICE_IP`, `DEVICE_PORT`, `DEVICE_UID`, `USER_NAME`, `PASSWORD`, `IS_ENCRYPT_PASSWORD`, `PASSWORD_ENCRYPT_VERSION`, `I_AUTH_CODE`, `IS_CLOUD_DEVICE`, `IS_MANUAL_IP_ADD_DEVICE`), plus `DBCHANNEL`, `DBDEVICE_ABILITY`, `DBCHANNEL_ABILITY`, `DBPROFILE` | `J/com/reolink/db/greendao/DBDeviceDao.java`, `J/com/android/bc/info/AppClient.getNewDBName()` [code] |
| Device list (legacy) | SQLite `reolink.db` (`J/com/bc/greendao/DBDeviceInfoDao`), migrated | `AppClient.getDBName()`, `ConvertDeviceUtils` [code] |
| Settings | MMKV | `J/com/bc/library/base/Global.java` [code] |
| Some flags | SharedPreferences (`Utility.getShareFileData`) | e.g. `SHARE_FILE_KEY_IS_AGREE_JOIN_IMPROVEMENT` [code] |

The storage format of passwords is not described here, because the new app does not need it. The new app encrypts
credentials with a key in Android Keystore.

### 3.5 Can it work with no account and no internet?

- Yes for local devices. [code] Start-up: `lambda$onCreate$5` → "application onCreate, not login"; cloud status and
  account device sync run only when `AccountManager.isLogin()`. The device list shows a "NotLogin" state only for
  cloud features (`DeviceListViewModel.GetCloudState.NotLogin`). [code]
- But the app still calls the internet at every start, without account: `StartUpManager.startUp()`
  (`/v2/app/startup`), `getEventJsonData`, `RedDotGetRequest`, `getCloudCountries`, `getProducts`,
  `UserFeedbackManager.getSurveyConfig`, `syncHttpPushWhitV2Language`, `DeviceProfileManager.updateMissingDeviceProfiles`,
  FCM token (`FirebaseMessaging.getToken()`, 10 tries), telemetry when the user opted in
  (`BCEvent.openEvent(isCurrentClientSupportTrack())`). [code] The app does not appear to block on them. [inferred]
- First-run privacy-contract dialog (`component/privacy/GetContractInNotLogin`, `/v2/user/contracts/editions`):
  behaviour when offline [open].

---

## 4. Connection selection (local / P2P / relay)

- **Java does not choose.** It passes `host`, `port`, `uid` and `uidPort` in `DEVICE_LOGIN_DESC`; the native SDK
  decides. [code] Java only reads the result: `Device.getDeviceConnectType()` → `BCSDK_GetDeviceConnectionType`:
  `BCSDK_CONNECTION_TYPE_UNKNOW=0, LOCAL=1, P2P=2, RELAY=3`; `Device.isRelayType()` = 3 (used for battery-camera
  timeouts). [code]
- With `uid = ""` only the IP path is possible. [inferred] After the first login the UID is learned and stored
  (3.1 step 6), so later sessions give the SDK both. [code] Whether the SDK then tries P2P/relay servers in parallel or
  only as a fallback is decided in native code. [open] → see the native report.
- `uidPort` 2018/2015 is passed for every device. It is likely the UDP port for P2P/BcUdp. [inferred]
- `BCSDK_P2PSwitchNet()` on every network change. [code]
- Things that force cloud contact, all outside local live/playback: cloud devices (token), share devices (auth code),
  push registration (`pushx.reolink.com`, UDP `push.reolink.com:9504`), device profile, firmware check, RN switch list. [code]
- For a VPN set-up: the official app would treat a VPN address like any IP; nothing in Java checks for a private subnet
  before connecting. [inferred] (`util/smartConfig/NetworkUtil.isInner` exists, used for Wi-Fi set-up.)

---

## 5. Live view

### 5.1 Call chain [code]

1. UI: `BCPlayerFragment` / `player/playerv2/PlayerV2ViewModel` gets a group with
   `StreamManager.getPreviewStreamWithType(channel, StreamGroup.Type.NORMAL)`.
2. `LiveStreamGroup.openStream(type)`: checks device state (password error → status -4), opens the device if needed
   (`withDeviceOpened`, optionally with an **auto-preview context**: login and stream start in one step when the device
   supports `IsSupportPreviewWithLogin`, `Device.buildAutoPreviewCtx(channel, streamType)` → `AUTO_PREVIEW_CONTEXT{enable,
   size, previewInfo[2]}`).
3. `LiveStream.openStream()` → `BCSDK_LiveOpen(hDevice, channel, streamType, 0, callback, NULL)`
   (4th argument 1 = "attach to the stream already opened at login"). Returns 0 = opening.
4. Frames arrive in `OnRenderFrameCallback(h, ch, streamType, RENDER_FRAME_DESC, user)`.
5. Close: `BCSDK_LiveClose(h, ch, streamType)` (−104 tolerated). Mute: `BCSDK_LiveMute(h, ch, st, 0/1)`.
   Status: `BCSDK_GetIsLiveOpen`. The kbps figure in the header comes from `BCSDK_GetTotalBitrates(LongBuffer)`
   (`component/BitRateBar`). [code] Per-stream stats exist (`BCSDK_LiveGetStreamPlayInfo` → `BC_STREAM_PLAY_INFO`) but
   have no Java caller. [code]

### 5.2 Stream types and the quality menu [code]

`E_BC_STREAM_*`: `MAIN=0, SUB=1, MOBILE=2, EXTERN=4, TALK=5, FEATURE_TRACK=6`.

| UI label (`StreamGroup.ClarityType`) | Group `NORMAL` | Group `SUB` (second lens / multi-stream group) |
|---|---|---|
| Clear | 0 (main) | 4 |
| Balanced | 4 (extern) | 4 |
| Fluent | 1 (sub) | 2 |

- `StreamManager.createLiveStreamGroup()` builds the NORMAL group with: 1 if `getIsSupportPreviewSubStream`, always 0,
  4 if `getIsSupportExtendStream`, 2 if `getIsSupportClip`, 6 for feature tracking. A second SUB group (2, 4, 6) exists
  only when `isSupportMultiStreamGroup()` (dual-lens). [code] Abilities come from `BCSDK_GetSupportPreviewSubStream`,
  `BCSDK_GetSupportExtenStream` etc. [inferred: exact mapping]
- Default: `Channel.getPreviewStreamType()` reads `DBCHANNEL.NORMAL_STREAM_SEL`; if unset (−1) → sub (1) when
  supported, else main. [code]
- **Switching** (`LiveStreamGroup.switchStream`): opens the new stream type while the old one keeps playing; when the
  first frame of the new type arrives (`onFrameDataChange`), the old one is closed. This avoids a black gap. [code]

### 5.3 Frame delivery and rendering [code]

- `RENDER_FRAME_DESC`: `version, type, pts, utc, delay, video{format, width, height, frameRate, plane[3]{address,
  bufLen, width, height, stride}, tlvData}, audio{…}`. `type & 1` = video, `type & 8` or `& 16` = audio
  (`MEDIA_FRAME_TYPE_VIDEO=1, KEY=2, AUDIO=8, AUDIO_AAC=16`).
- Video is **already decoded YUV**. `YUVFrameData` copies plane 0 into a Y buffer and planes 1(–2) into a UV buffer;
  `format` 2 or 3 = two planes (NV12/NV21), 4 = UV size w·h, others = three planes (I420). [code] [inferred: names]
- Drawn by `J/com/android/bc/bcsurface/` (`GLSurface`, `GLCommonYuvProgram`, fisheye programs, `BCTextureView`). No
  `MediaCodec` for video in Java. Decoding happens in native code (ffmpeg or, with `BCSDK_SetUseHardwareDecoder(1)`,
  probably Android MediaCodec via NDK). [inferred]
- Audio: `BCAudioData` (PCM, `sampleRate`, `channels`) → `JniAudio` AAudio player. [code]
- Record live to phone: `BCSDK_StartLiveRecord/StopLiveRecord(h, ch, st)` (`LiveStream.java` ~line 369). [code]

---

## 6. Playback (SD card / NVR disk)

### 6.1 Calendar (days with recordings) [code]

`Device.remoteGetRecordFileDays(channels, CalendarDay, sdRecord)` → `BCSDK_RemoteGetRecFileDaysByChannel(h,
BC_RECORD_FILE_DAYS_BY_CHN)`:
- `startTime` = first day of month 00:00:00, `endTime` = last day 23:59:59 (`BC_TIME{iYear, iMonth(1-12), iDay,
  iHour, iMinute, iSecond}`).
- `items[64]` indexed **by channel id**: `cUID[32]` (= `Channel.getBaseOrHomeBaseRequestUid()`, empty for a
  standalone camera [inferred]), `iUsed = 1` for each requested channel.
- `remoteChn` = channel id when playing a camera's own SD card behind an NVR (`RecordMode.Channel`), else −1.
- `fileType` left 0.
- Reply: `E_BC_CMD_GET_RECFILEDATE` (2102), same struct. `items[ch].iRecType[i] != 0` ⇒ day `i+1` has recordings
  (`BC_RECORD_FILE_DAYS_BEAN.getCalendarsForMonth`).

### 6.2 Day file list [code]

`Channel.remoteFileSearchStart(start, end, streamType, logicChn, sdRecord)` (via `playback/SearchPlaybackFileTask`,
120 s timeout):
- `BC_RECORD_FILE_SEARCH_PARAM` (order: `uid[32], logicChnBitmap, bNotSearchVideo, streamType, fileType, seq, start,
  end, eAlamInType, bsearchAITrack, remoteChn, mode, needFeature, textFeatureInfo, category, subTypeList,
  extensionAlarmTypeList, bNotSearchAllAlarmType`). Java sets `uid`, `start`, `end`, `streamType`, `seq`,
  `remoteChn`.
- `BCSDK_RecordFilesSearchZip` when ability `IsSupportEvtFileFaster`, else `BCSDK_RecordFilesSearch(h, ch, param)`.
- Replies: `E_BC_CMD_SEARCH_RECFILES` (2113) or `…_ZIP` (2639) with `BC_FIND_REC_FILES{fileNum, fileType, iFinished,
  recFile[200], seq, streamType}`, possibly several times. Each `BC_FIND_REC_FILE`: `cFileName[256]`, `cIdentity`,
  `struStartTime`, `struStopTime`, `iFileSize`, `eStreamType`, `recordType` (alarm bit mask, `BC_ALARM_IN_*`),
  `iChannel`, `bEncrypted`, `iContainsAudio`, `iAnimalType`, AI track info.
- `Channel.onPlaybackFilesCallback`: drops batches whose `seq` does not match; the search ends when a batch has
  **fewer than 40 files**, or (Zip variant) when `iFinished`. Then `E_BC_CMD_SEARCH_RECFILES_FINISHED` is published.
- `BCSDK_PaginationSearchOpen/Once/Close` + `BCSDK_PaginationDownload` exist too; Java uses them for photos
  (`player/photo/PaginationDownloadHelper`, max 10 items). [code]

### 6.3 Timeline

Built in Java from the file list (`player/playerv2/playbackpage/PlaybackTimelineDataMapper`, `PlaybackTimelineView`).
No separate timeline API. [code] [inferred: no other source]

### 6.4 Opening playback — V1 (by file) [code]

`PlaybackV1Stream.openStream`:
`BCSDK_PlaybackOpen(h, ch, uid, fileId(cIdentity), fileName(cFileName), cacheFile, streamType, speed(float),
callback, NULL, remoteChn)` then `BCSDK_PlaybackStart(h, ch, st)`. `cacheFile` = `<app>/…/playback/cache_<dev>_<ch>_<st>`.
Seek: `BCSDK_PlaybackSeek(h, BC_TIME, remoteChn)` (no channel argument; skipped if `getCanNotSupportPlaybackSeek`).
Stop: `BCSDK_PlaybackStop` + `BCSDK_PlaybackClose(h, ch, st, remoteChn)`. Pause: `BCSDK_PlaybackPause(h, ch, st)`
(`PlaybackStream.java` ~line 250); `BCSDK_PlaybackStep` is declared, no Java caller found.

### 6.5 Opening playback — V2 (by time) [code]

Chosen when `DBDeviceAbility.isSupportPlaybackV2` (`PlaybackWrapperStream` constructor). `PlaybackV2Stream.openStream`:
- `BC_PLAYBACK_BY_TM_INFO{startTime, endTime, durations, iMultiple(speed), iStartTimeSecondOffset,
  iEndTimeSecondOffset, remoteChn, cacheFile(char*)}`.
- `durations` = `BC_PLAYBACK_DURATIONS{iYear, iMonth, iDay, iChannelsNum, channels[4]}`; each channel
  `BC_PLAYBACK_BY_TM_CH{cUID, iChannel, streamType, logicChnBitmap, iItemsNum, items[100]}`; each item
  `BC_PLAYBACK_DURATION{iStart/EndHour/Minute/Second, iStart/EndTimeOffset (days)}` — i.e. **the client sends the list
  of recorded time ranges it got from the search** (`playback/PlaybackPlayHelperV2.getDurationsOfTime`, clipped to the
  active day).
- `BCSDK_PlaybackOpenV2(h, info, callback, NULL)`; seek: `BCSDK_PlaybackSeekV2(h, BC_SEEK_BY_TM_INFO{durations,
  remoteChn, to})`; close: `BCSDK_PlaybackCloseV2(h, {remoteChn})`. Up to 4 channels can play in sync.
- Speed is set at open (`speed` / `iMultiple`); there is no separate speed call. [code] [inferred: re-open to change]
- Stream type for playback: `DBCHANNEL.NORMAL_PLAYBACK_STREAM_SEL`; Clear/Fluent → 0/1 (Balanced 4 only if
  `GetSupportReplayExternStream`). [inferred]
- Encrypted recordings: `PlaybackStreamGroup.EncryptInfo`, `BCSDK_RemoteRecTryDec`. [code] Out of scope.

---

## 7. Download

### 7.1 UI limit [code]

- `J/com/android/bc/component/DownLoadPicker.java`: `MAX_DURATION = 60.0f`; if the clip is ≥ 120 s, the range is
  ±60 s around the picked time; shorter clips use the whole clip. Help text `remote_playback_menu_download_time_tip`
  is formatted with "120" (`ConsoleDownloadFragment.findView`).
- `ConsoleDownloadFragment.startDownload()`: if fewer than 5 s (sub stream) or 3 s (other) remain in the file, it moves
  the start back. Then `PlaybackDownloadHelper.startDownload(group, file.streamType, logicChn=0, start, end)`.

### 7.2 SDK call [code]

`Device.startDownloadSdk(start, end, dstFile, streamType, channel, logicChn, withTrajectory)` →
`BCSDK_StartDownloadByTime(hDevice, channel, uid, (long)logicChnBitmap, BC_TIME start (by value), BC_TIME end (by value),
streamType, tempDir, dstFile, withTrajectory)`.
- `uid` = `getBaseOrHomeBaseRequestUid()` of the channel; `tempDir` = `<appdata>/temp/download_temp_file/`;
  `dstFile` = `<appdata>/temp/download_dest_file/<deviceName>[_<channel>_<group>]_<millis>_<UID>.mp4` on
  Android ≥ 10 (or directly the public folder on older Android).
- No 120 s check in `Device.startDownloadSdk` or `PlaybackDownloadHelper`. Whether the SDK or firmware caps the
  length: [open].
- Stop: `BCSDK_StopDownload(h)` (also via `E_BC_CMD_DOWNLOAD_CUT_STOP` async). Status: `BCSDK_GetIsDownloading`.

### 7.3 Progress and result [code]

- `E_BC_CMD_DOWNLOAD_CUT` (2145): start result (non-zero = failure).
- `E_BC_CMD_DOWNLOAD_CUT_PROGRESS` (2148): `BC_DOWNLOAD_BY_TIME_INFO{cUID, iChannel, logicChnBitmap, streamType,
  startTime, endTime, cSaveFileName[1024], fileSize, curSize, processed}`; percent = `curSize*100/fileSize`; done when
  `curSize >= fileSize` (or `processed >= fileSize` with trajectory).
- `E_BC_CMD_DOWNLOAD_CUT_STOP` (2146): `DOWNLOAD_RESULT_DESC{items[16]{dstFile[1024], hasMotionTrajectory, …}, len}`:
  the SDK may write **several files** for one range. [code] [inferred: when]
- `E_BC_CMD_CONNECTION_STATE_CHANGE` while downloading → fail and delete.
- Finish: files are moved to **`Movies/Reolink/download/`** via MediaStore (`FileUtils.moveSandboxFileToMediaFile`,
  `LocalFilesManager.getDownloadFolder()`), then a media scan. Container: MP4 (file name; `BC_FILE_TYPE_MP4=1`).
  [code] [inferred: muxing done natively]

### 7.4 Download by file

`BCSDK_StartDownloadFile(int, String, String, String, int, int, String, String)` and `BC_DOWNLOAD_BY_NAME_INFO
{cUID, iChannel, streamType, cSourceFileName[256], cFileId, cTempFileName, cSaveFileName, fileSize, curSize, processed}`
exist but have **no Java caller**. [code] Parameter meaning: [inferred] uid, source file name, file id, channel,
stream type, temp, save path.

---

## 8. Zoom and focus

All take `BASE_CONTEXT_T.ByValue{hDevice, channel, channelType, subChannel, cmdIdx, routeType}`
(`Channel.createParams(subChannel, cmdIdx)`, subChannel −1 for a single-lens camera). [code]

| Action | Java | SDK | Reply |
|---|---|---|---|
| Ability | `Channel` DB ability `IS_SUPPORT_ZOOM_AND_FOCUS`, `…_SLIDER`, `IS_SUPPORT_AUTO_FOCUS`, `IS_SUPPORT_MANUAL_FOCUS`, `IS_SUPPORT_ZOOM_MULTIPLE` | `BCSDK_GetSupportZoomAndFocus`, `…SliderCfg`, `BCSDK_GetSupportAutoFocus`, `BCSDK_GetSupportManualFocus`, `BCSDK_GetSupportZoomMultiple` | sync |
| Read positions | `remoteGetZoomAndFocusInfo(sub)` | `BCSDK_RemoteGetZoomFocusInfo(ctx)` | `E_BC_CMD_GET_ZOOM_FOCUS_INFO` (2237): `BC_ZOOM_FOCUS_INFO{iZoomCurPos, iZoomMinPos, iZoomMaxPos, iFocusCurPos, iFocusMinPos, iFocusMaxPos}` |
| Move to absolute position (slider) | `remoteSetZoomOrFocus(sub, isZoom, pos)` | `BCSDK_RemoteStartZoomFocus(ctx, BC_START_ZOOM_FOCUS{cmd, iPos})`, `cmd`: `BC_ZF_CMD_START_ZOOM=0`, `BC_ZF_CMD_START_FOCUS=1` | `E_BC_CMD_START_ZOOM_FOCUS` (2238) |
| Continuous zoom/focus (buttons) | `remotePtzZoomIn/Out`, `remotePtzFocusNear/Far`, `remotePtzStop` | `BCSDK_PTZControl(ctx, BC_PTZ_CONTROL_PARAM{cmd, iSpeed, iPatrolId, iPatternId, channel, subChannel, hasTag, tag[129]})` | sync 0 = OK (`E_BC_CMD_PTZ_CONTROL` 2108) |
| Auto focus on/off | no Java caller (probably RN settings via JSON API) | `BCSDK_RemoteGetAutoFocus(h, ch)` / `BCSDK_RemoteSetAutoFocus(h, ch, {iDisable})` | 2177 / 2178 |
| Tap-to-focus | `ChannelRepository` | `BCSDK_RemoteSetPtzManualFocus(ctx, BC_PTZ_MANUAL_FOCUS{xPos, yPos, width, height})` (floats) | 2580 |
| Zoom factor list (×1, ×2 …) | — | `BCSDK_RemoteGetZoomMultiple` → `BC_ZOOM_MULTIPLE_INFO{currentZoomMultiple, maxZoomMultiple, zoomMultipleCount, zoomMultiples[128]}`; `BCSDK_RemoteSetZoomMultiple(ctx, {zoomMultiple})` | 2646 / 2647 |

`PTZ_CMD_E` values [code]: `STOP=0, LEFT=1, RIGHT=2, UP=3, DOWN=4, LEFT_UP=5, LEFT_DOWN=6, RIGHT_UP=7, RIGHT_DOWN=8,
IRISDEC=9, IRISINC=10, ZOOMDEC=11, ZOOMINC=12, FOCUSDEC=13, FOCUSINC=14, SETPOS=15, TOPOS=16, DELPOS=17, AUTO=18, …`.
Note the Java names: `remotePtzFocusFar` sends 13 and `remotePtzFocusNear` sends 14. [code]
Speed: user/ability dependent (`BCSDK_GetSupportPtzSpeed`); presets and cruise use 32
(`PtzAddPresetHelper.DEFAULT_SPEED`, `PtzCruiseConstants.CRUISE_DEFAULT_SPEED`). [code] Default speed for zoom
buttons: [open].
Digital zoom (`BCSDK_GetSupportDigitalZoom`) is client-side scaling of the GL texture. [inferred]

---

## 9. Cloud and telemetry (summary)

Full host list with purpose: `docs/official-app/cloud-endpoints.md`, section "Java layer". In short [code]:
- Account/cloud API `apis.reolink.com` (+ `/v1.0/…`, `/v2/…`); push `pushx.reolink.com` (HTTPS) and
  `push.reolink.com:9504` (UDP); telemetry `telemetric-apis.reolink.com/v1/telemetric/app/events` (opt-in);
  web/CDN `m.reolink.com`, `cloud.reolink.com`, `my.reolink.com`, `home-cdn.reolink.us`, `cdn.reolink.com`,
  S3 `reolink-storage`; Google FCM, Firebase installations, data transport, ML Kit, Maps.
- **No P2P or relay server hostnames are in the Java layer.** They must be inside `libBCSDKWrapper.so`. [code: absence
  in `J/com/android`, `J/com/reolink`, `J/com/bc`, `J/com/rnclient`, `J/com/manager`, `J/com/mcu`]

---

## 10. What this means for the new app

- Model the API after the SDK, not after the app: **device handle → login (host, port 9000, user, password) → channel
  → stream type 0/1/4**. Leave `uid` out to stay off P2P. [inferred]
- Live: request main/extern/sub; switch by opening the new stream first, then closing the old one. Decode with
  `MediaCodec` yourself; the official app's YUV-to-GL path is only one option. [inferred]
- Playback: month bitmap → day search (batches, stop on short batch/finished) → play by time ranges (V2) or by file
  (V1) depending on device. [code]
- Download: by time range; any length is a client choice; plan for several output files. [code] [inferred]
- The protocol behind each `BCSDK_*` call (Baichuan command ids and XML) is described in
  `docs/research/baichuan-protocol.md`; the `E_BC_CMD_*` ids above are SDK-internal enum values, not wire command ids. [inferred]

---

## 11. Open questions / what to verify dynamically

Use frida on the owner's rooted phone. JNA calls go straight to the C exports, so hook the **native exports of
`libBCSDKWrapper.so`** (`Module.getExportByName("libBCSDKWrapper.so", …)`) and decode the structs with the field orders
above. Java hooks on the JNA interface are awkward (it is a dynamic proxy); hook the Java wrappers instead when needed.

| # | Question | Hook target | What to log |
|---|---|---|---|
| 1 | Does an IP-added device ever use P2P/relay once the UID is known? | `BCSDK_AddDevice` (dump `DEVICE_LOGIN_DESC`), `BCSDK_GetDeviceConnectionType` (out value), plus a traffic capture | host/uid/uidPort, connection type 1/2/3, UDP to non-LAN hosts |
| 2 | Meaning of `SDK_INIT_CTX.area/trans/uid_type` = 0 | `BCSDK_Open` | struct bytes |
| 3 | Which Baichuan messages each call sends | `BCSDK_LiveOpen`, `BCSDK_RecordFilesSearch(Zip)`, `BCSDK_RemoteGetRecFileDaysByChannel`, `BCSDK_PlaybackOpenV2`, `BCSDK_StartDownloadByTime`, `BCSDK_RemoteStartZoomFocus`, `BCSDK_PTZControl` + capture on TCP 9000 | args + the cmd ids on the wire |
| 4 | Is there a length cap in `StartDownloadByTime`? | same, with a 10-minute range | result, number of files in `DOWNLOAD_RESULT_DESC` |
| 5 | Is MP4 muxed by the SDK from the raw stream (no re-encode)? | `BCSDK_StartDownloadByTime` + file inspection | codec/bitrate equal to source |
| 6 | Do the cameras report `IsSupportPlaybackV2` and `IsSupportEvtFileFaster`? | Java: `com.android.bc.devicemanager.Device.getIsSupportPlaybackV2`, `Channel.remoteFileSearchStart` | return values |
| 7 | Do the cameras support the extern stream (Balanced)? | `BCSDK_GetSupportExtenStream` | out byte |
| 8 | Async reply flow and error codes | `com.reolink.devices.deviceManager.SDKDeviceManager.sdk_callback$lambda$2` (Java) or the C callback pointer stored by `BCSDK_AddDevice` | `bcCmd`, `bcRspCode`, `dataLen` |
| 9 | YUV format values in `RENDER_FRAME_DESC.video.format` | Java `com.android.bc.bcsurface.YUVFrameData.<init>` | `format`, plane strides |
| 10 | Default zoom-button speed; slider position units | `BCSDK_PTZControl`, `BCSDK_RemoteStartZoomFocus` | `iSpeed`, `iPos` vs `BC_ZOOM_FOCUS_INFO` |
| 11 | Offline first run: does the privacy dialog block? | run in airplane mode after clearing data | UI only |
| 12 | Which internet calls happen with no account | capture DNS/TLS SNI at app start | host list vs section 9 |
