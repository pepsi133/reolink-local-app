# Official app: native SDK (libBCSDKWrapper.so, libJniAPI.so, libconntest.so)

Static analysis of the native libraries in the official Reolink Android app 4.65.4 (package `com.mcu.reolink`,
versionCode 801), ABI `armeabi-v7a`. Nothing was run. No device or network was touched.

Source tree used (relative to the repository root):

| What | Path |
|---|---|
| Native libs | `.ai_local/tmp/apk/unz/v7a/lib/armeabi-v7a/` |
| Earlier nm/strings dumps | `.ai_local/tmp/native/` |
| Scratch for this report (scripts, tables) | `.ai_local/tmp/agent-native/` |
| JNA binding (Java side) | `.ai_local/tmp/apk/jadx/sources/com/android/bc/jna/BCSDKWrapperLibrary.java` and the structure classes next to it |

Scratch artefacts worth reusing: `netcmd-joined.tsv` (the full command-ID table, see
`docs/protocol/bc-message-catalog.md`), `xmlseq_all.txt` (the XML element sequence each request builder emits),
`xmltag-ids.txt`, `bcdis.py` (a small Capstone Thumb disassembler that resolves PIC string loads and PLT names),
`sweep.srefs` / `sweep.calls` (string references and call sites over the whole `.text`).

Tags: **[confirmed]** read in code or data of the binary; **[inferred]** my reading of indirect evidence;
**[open]** not settled statically. Addresses are virtual addresses in `libBCSDKWrapper.so` (armeabi-v7a, Thumb
code). The phone may load an `arm64-v8a` build of the same library, where addresses differ; hook by symbol name.

## Key findings

1. **The SDK keeps its symbols.** About 1,250 exported `BCSDK_*` functions, 101 `BCAPI_*`, and thousands of C++
   symbols (`BaichuanDevice`, `BaichuanPreviewer`, `BaichuanReplayer`, `BaichuanDownloader`, `BaichuanEncryptor`,
   `NetMsgIpDomain`, `NetMsgSong`, `p2p_*`, `bc_mp4_*`). The Java side calls `BCSDK_*` through **JNA**
   (`com.android.bc.jna.BCSDKWrapperLibrary`), so every parameter structure has a Java mirror with field names.
   [confirmed]
2. **The complete command-ID table is embedded.** `g_net_cmd_map` (707 entries, 60 bytes each: u32 wire ID,
   48-byte name such as `NET_PREVIEW_V20`, i32 internal SDK command, u32 "device push" flag) and `g_bc_cmd_map`
   (675 entries: SDK command → `E_BC_CMD_*` name). Every wire ID in the research report is confirmed by name. Full
   table: `docs/protocol/bc-message-catalog.md`. [confirmed]
3. **Request XML is built by small lambdas** (TinyXML, `InsertChildToXmlElement_int/string/ulonglong`). The element
   order of every request our app needs was read from them (Preview, ReplaySeek, ReplayByTimeV2, FileInfoList
   search/play/download, DayRecords, findAlarmVideo, PtzControl, StartZoomFocus, CoverPreview, LoginUser). [confirmed]
4. **Encryption matches the research report, with one addition.** XOR key `1F 2D 3C 4B 5A 69 78 FF`
   (symbol `netXmlEncryptionV1::key`), byte = in ^ key[(off+i)&7] ^ off. AES-128-CFB128, IV `0123456789abcdef`,
   cipher restarted per call, key = first 16 chars of `MD5_HEX_UPPER(nonce + "-" + password)`. User name and
   password hashes are 31 upper-case hex chars. **New:** the binary Extension supports `encryptPos` (offset of the
   encrypted region), `compressType`/`rawSize` and `checkPos`/`checkValue` besides `encryptLen`. [confirmed]
5. **Transport:** direct TCP to IP/host with default port **9000** (`NetMsgIpDomain`), Reolink "Song" P2P over
   UDP (`NetMsgSong`, `p2p_*`, UDP magic `0x2a87cf3a`/`0x2a87cf10`/`0x2a87cf20`, the same magics as the BcUdp
   layer in the OSS clients), and a relay path. Default UID port **2015**. P2P servers `p2p%d.reolink.com`
   (also `.com.cn` and `.reolink.review`). [confirmed]
6. **Media:** the SDK demuxes BcMedia itself, decodes video with FFmpeg (software, optional hw device) and renders
   with OpenGL ES; the app receives decoded YUV frames through `OnRenderFrameCallback`. **Download to MP4 is done by
   Reolink's own muxer `bc_mp4_*`** (ISO and fragmented MP4, avcC/hvcC built from SPS/PPS/VPS), not by FFmpeg.
   FFmpeg's muxer is used only for audio-file export. [confirmed]
7. **No CGI/HTTP API use** in the native lib: no `api.cgi` string anywhere in the three libs. libcurl + OpenSSL
   1.1.1t are linked for a `BCHTTP` wrapper that `NetMsgClient::httpSend` uses for frames with a second magic
   `0x0abcabc0` (purpose [open]). [confirmed / open]
8. **The official app's default live request asks the camera for `<policy>newestIFrame</policy>`** and optional
   `<preRec>`. Stream names are an indexed table: 0 `mainStream`, 1 `subStream`, 2 `mobileStream`,
   4 `externStream`, 6 `featureTrack`. [confirmed]

## 1. Library structure

### 1.1 Files and dependencies

| Library | Size | Role | Notes |
|---|---|---|---|
| `libBCSDKWrapper.so` | 8.9 MB | The whole BC SDK: device manager, Baichuan protocol, P2P, media pipeline, renderer, JSON-API router, MP4 muxer | NEEDED: `libavcodec`, `libavformat`, `libavutil`, `libswscale`, `libswresample`, `libSoundTouch`, `libonnxruntime`, GLES2/3, EGL, `libandroid`, `libz`. Statically contains OpenSSL 1.1.1t (string "OpenSSL 1.1.1t  7 Feb 2023" at 0x1fd8ac), libcurl, TinyXML, rapidjson, nlohmann::json. [confirmed] (`.ai_local/tmp/native/libBCSDKWrapper.so.needed.txt`) |
| `libJniAPI.so` | 155 KB | Small JNI helpers for `com.bc.library.api.JniAPI`: YUV→RGB, buffers, and a "bcv1" UDP packet codec | Exports `Encrypt_bcv1`, `Decrypt_bcv1`, `Java_com_bc_library_api_JniAPI_native{Encode,Decode}UDPPacket`. Depends on `libBCSDKWrapper.so`. [confirmed] |
| `libconntest.so` | 95 KB | Connection self-test tool (exports `conntest_run`, `conntest_search`, `conntest_log_*`) | Runs `BCSDK_DeviceForceOpen`/`ForceClose` rounds and prints a table per mode: `local`, `p2p_cn`, `p2p_us`, `p2p_review`, `relay`, `(TCP)`, `(UDP)`, "4g up/down". Contains a developer contact e-mail (omitted here). [confirmed] (`.ai_local/tmp/agent-native/libconntest.so.ro.txt`) |

Source-file names in log strings show the internal layout (paths shortened):
`BCSDKWrapper/Device`, `BCSDKWrapper/Channel`, `BCSDKWrapper/Download`, `BCSDKWrapper/Player`, `BCAPI/src/*Session.cpp`,
`Extension/Baichuan/src` (protocol), `Extension/Baichuan/src/net` (`net_msgqu.cpp`, `net_msgqu_ip_domain.cpp`,
`net_msgqu_song.cpp`, `netCmdman_v20.cpp`), `Extension/Baichuan/src/xml/*`, `Extension/Baichuan/session`,
`Media/src`, `MediaCodec/src` (`FFmpegVideoDecoder.cpp`, `FFmpegAACDecoder.cpp`, `VideoFrameDecoder.cpp`),
`JsonAPI/src`. [confirmed]

### 1.2 Layers

| Layer | Main classes / functions | What it does |
|---|---|---|
| Public C API | `BCSDK_*` (≈1,250), `BCAPI_*` (101) | Handle-based API used by Java (JNA). Device handle from `BCSDK_AddDevice`. |
| JSON API router | `JsonAPI_Request_*` / `JsonAPI_Respond_*` (≈600), routes `/json_api/<area>/<verb>` (501 strings) | Used by the React Native layer. Example routes: `/json_api/download/startDownloadByTime`, `/json_api/record/getRecFileDay`, `/json_api/record/recordFilesSearchZip`, `/json_api/ptz/operateZoomAndFocus`, `/json_api/tool/mp4FileMerge`. |
| Device / channel | `BCSDKDeviceManager`, `BCSDKDevice`, `BCSDKChannel`, `BCSDKDeviceConfigurator`, `BCSDKChannelConfigurator`, state machine `BCSDKDeviceState*` (Opening, LoginSuccess, PasswordError, …) | Device lifecycle, auto-open, login retry. Connection policies `BCSDKDevicePolicyIP`, `BCSDKDevicePolicyP2P`, `BCSDKDevicePolicyTransP2P`. |
| Baichuan protocol | `BaichuanDevice` (login, send/receive, `handleResponseV20`), `BaichuanPreviewer`, `BaichuanReplayer`, `BaichuanDownloader`, `BaichuanPaginationExecutor`, `BaichuanPTZ`, `BaichuanTalker`, `BaichuanConfigurator`, `BaichuanEncryptor`, `BCNetSession`/`BCNetSessionQueue` | Builds XML with lambdas passed to `xmlSndFunc`, `xmlSndFuncCH`, `xmlSndFuncCH2`, `xmlSndFuncRt`, `simpleSndFunc`; parses replies with `net_*_x2s` (XML→struct) and builds config bodies with `net_*_s2x`. |
| Transport | `NetMsgClient`, `NetMsgIpDomain` (TCP), `NetMsgSong` (P2P), `p2p_*` | Framing, magic check, P2P/relay. |
| Media | `BaichuanStreamDelegate`, `BaichuanLiveStreamDelegate`, `BaichuanFileStreamDelegate`, `AssembleBuffer`, `MediaDecoder`, `FFmpegVideoDecoder`, `FFmpegAACDecoder`, `ImaAdpcmDecoder`, `Player`, `PlayerCenter`, `GlesRenderer` | Reassembly, decode, render. |
| Files | `BCSDKDownloader`, `BCSDKMP4FileMaker`, `BCSDKRecorder`, `bc_mp4_*`, `mp4Muxer` | Download and local recording to MP4. |

### 1.3 Public API by feature (counts from `.ai_local/tmp/native/bcsdk.api.txt`)

| Group | Count | Functions (all of the group unless marked "e.g.") |
|---|---:|---|
| SDK lifecycle, logging | 19 | `BCSDK_Open(SDK_INIT_CTX)`, `BCSDK_Close`, `BCSDK_LoggerInit/Open/Close`, `BCSDK_PlayerLoggerInit`, `BCSDK_SetLogLevel`, `BCSDK_SetNetworkType`, `BCSDK_GetDefaultServerListJson`, `BCSDK_Encrypt/Decrypt(Ex)` (local credential storage, see §3.5) |
| Device add / open / login / state | 31 | `BCSDK_AddDevice`, `BCSDK_ModifyDevice`, `BCSDK_RemoveDevice`, `BCSDK_DeviceForceOpen`, `BCSDK_DeviceForceClose`, `BCSDK_GetDeviceState`, `BCSDK_GetDeviceInfoXML`, `BCSDK_GetDeviceAbilityXML`, `BCSDK_GetDeviceSupportXML`, `BCSDK_GetDeviceEncProfileXML`, `BCSDK_GetIsIPC/NVR/WifiIPC/Battery/BASE`, `BCSDK_GetP2PType`, `BCSDK_GetDeviceConnectionType`, … |
| Discovery / P2P | 8 | `BCSDK_AddSearchCallback`, `BCSDK_DeviceSearchOnce`, `BCSDK_StartDeviceSearchLoop`, `BCSDK_SongP2PDeviceSearchOnce`, `BCSDK_SongP2PGetDetail/GetDebug`, `BCSDK_P2PSwitchNet` |
| Live view | 14 | `BCSDK_LiveOpen`, `BCSDK_LiveClose`, `BCSDK_SetLiveCallback`, `BCSDK_LiveMute`, `BCSDK_LiveGetStreamPlayInfo`, `BCSDK_GetIsLiveOpen`, `BCSDK_CutLiveRecord` (local recording), AI overlays (`LiveSetDrawAIRect`, …) |
| Playback | 19 | `BCSDK_PlaybackOpen` (by file), `BCSDK_PlaybackOpenV2` (by time), `BCSDK_PlaybackSeek`, `BCSDK_PlaybackSeekV2`, `BCSDK_PlaybackPause/Start/Stop/Step`, `BCSDK_PlaybackClose(V2)`, `BCSDK_PlaybackMute`, `BCSDK_PlaybackGetStreamPlayInfo` |
| Record search / calendar | 16 | `BCSDK_RemoteGetRecFileDaysByChannel`, `BCSDK_RecordFilesSearch`, `BCSDK_RecordFilesSearchZip`, `BCSDK_AlarmVideosSearch(Zip)`, `BCSDK_PaginationSearchOpen/Once/Close`, `BCSDK_EventLogSearch*`, `BCSDK_RemoteGetCovers`, `BCSDK_RemoteGetCoverFileData`, `BCSDK_DeleteRecFiles`, `BCSDK_RemoteDeleteRecordByTime` |
| Download / MP4 | 9 | `BCSDK_StartDownloadByTime`, `BCSDK_StartDownloadFile`, `BCSDK_StopDownload`, `BCSDK_GetIsDownloading`, `BCSDK_PaginationDownload`, `BCSDK_Mp4FileMerge`, `BCSDK_Mp4FileInfo`, timelapse variants |
| PTZ / zoom / focus | 24 | `BCSDK_PTZControl`, `BCSDK_RemoteGetZoomFocusInfo`, `BCSDK_RemoteStartZoomFocus`, `BCSDK_RemoteGet/SetZoomMultiple`, `BCSDK_RemoteSetPtzManualFocus`, `BCSDK_RemoteGet/SetAutoFocus`, presets, cruises, `BCSDK_RemoteGet/SetPtzPostion` (sic), `BCSDK_RemoteSetPtz3DLocation` |
| Talk / audio (out of scope) | 9 | `BCSDK_AudioTalkOpen(2)/Close/SendStream`, `BCSDK_DecodeAudio`, `BCSDK_EncodeAudio` |
| Capability getters | 461 | `BCSDK_GetSupport*` (e.g. `GetSupportCoverPreview`, `GetSupportRecMaxTime`, `GetSupportPreviewWithLogin`); they read the 151/199 ability replies |
| Remote config | 534 | `BCSDK_RemoteGet*/RemoteSet*`, one or two per configuration command |
| Other | 110 | helpers (YUV drawing, counts, `GetDiskFreeSize`, …) |

### 1.4 The subset our app needs, with parameters

Parameters come from the JNA interface (`BCSDKWrapperLibrary.java`) and the structure classes in
`com/android/bc/jna/`; names of plain `int` arguments are inferred from the Java callers. [confirmed signatures;
inferred argument meaning]

| Function | Java signature (JNA) | Meaning of arguments | Wire commands it drives |
|---|---|---|---|
| `BCSDK_Open` | `(SDK_INIT_CTX)` | `uid_type, area, trans, p2p_log_path, p2p_log_max_file_size, user_config_path`; `area` selects the P2P domain family (§4.3) [inferred] | none |
| `BCSDK_AddDevice` | `(DEVICE_LOGIN_DESC, DEVICE_CALLBACK_DESC, IntBuffer outHandle)` | `DEVICE_LOGIN_DESC` = `iAuthMode, port, uidPort, name, host, uid, username, password, authCode`. Port 0 → "9000", uidPort 0 → "2015" (`BCSDKDeviceManager::addDevice`, string refs at 0x2b4f0a and 0x2b4f34) [confirmed] | none until open |
| `BCSDK_DeviceForceOpen` | `(handle, DEVICE_OPEN_CTX)` | `async, autoPreviewCtx, quickOpenCtx` (login can carry an auto-preview: log "deviceLogin with preview channel=%d, streamType=%d") | 1 (login), 199, 151, 146, … |
| `BCSDK_LiveOpen` | `(handle, channel, streamType, 0, OnRenderFrameCallback, Pointer)` | streamType index as in §2.4 [inferred from `BaichuanPreviewer`] | 3, then media on the same message number; 4 to stop |
| `BCSDK_RemoteGetRecFileDaysByChannel` | `(handle, BC_RECORD_FILE_DAYS_BY_CHN)` | `startTime, endTime, items[], fileType, remoteChn` | 142 |
| `BCSDK_RecordFilesSearch` | `(handle, channel, BC_RECORD_FILE_SEARCH_PARAM)` | `uid, logicChnBitmap, bNotSearchVideo, streamType, fileType, seq, start, end, eAlamInType, bsearchAITrack, remoteChn, mode, …` | 14, 15 (repeat), 16 |
| `BCSDK_AlarmVideosSearch` | same parameter struct | event (trigger) search | 272, 273, 274 |
| `BCSDK_PlaybackOpen` | `(handle, channel, uid, fileId, fileName, ?, streamType, float speed, callback, Pointer, channelId)` | play one recorded file | 13 (file info, inferred), 5; 7 to stop |
| `BCSDK_PlaybackOpenV2` | `(handle, BC_PLAYBACK_BY_TM_INFO, callback, Pointer)` | `startTime, iStartTimeSecondOffset, iEndTimeSecondOffset, endTime, iMultiple (speed), cacheFile, durations, remoteChn` | 381; 382 stop |
| `BCSDK_PlaybackSeek` | `(handle, BC_TIME, channelOr-1)` | seek inside a by-file playback | 123 |
| `BCSDK_PlaybackSeekV2` | `(handle, BC_SEEK_BY_TM_INFO)` | `to, durations, remoteChn` | 383 |
| `BCSDK_StartDownloadByTime` | `(handle, channel, uid, long logicChnBitmap, BC_TIME start, BC_TIME end, streamType, tempPath, dstPath, int)` | time-range download to MP4 | 143; 144 stop |
| `BCSDK_StartDownloadFile` | `(handle, ?, ?, ?, int, int, String, String)` | whole-file download | 13 then 8 (inferred); 9 stop |
| `BCSDK_StopDownload` | `(handle)` | | 144 or 9 (`BaichuanDownloader::__stopDownloadingSession(tag_NET_CMD_V20_E)`) |
| `BCSDK_PTZControl` | `(BASE_CONTEXT_T, BC_PTZ_CONTROL_PARAM)` | `cmd, iSpeed, iPatrolId, iPatternId, channel, subChannel, hasTag, tag` | 18 |
| `BCSDK_RemoteGetZoomFocusInfo` | `(BASE_CONTEXT_T)` | | 294 |
| `BCSDK_RemoteStartZoomFocus` | `(BASE_CONTEXT_T, BC_START_ZOOM_FOCUS{cmd, iPos})` | | 295 |
| `BCSDK_RemoteGet/SetZoomMultiple` | `(BASE_CONTEXT_T[, BC_SET_ZOOM_MULTIPLE])` | optical zoom factor (float, `<zoomInfo><zoomMultiple>`) | 812 / 813 [inferred from the names `NET_GET_ZOOM_INFO_V20` / `NET_SET_ZOOM_V20`] |
| `BCSDK_Mp4FileMerge` | `(MergeFiles{num, files}, String out, int, int)` | joins MP4 parts with `bc_mp4_open/getinfo` | none |

## 2. Wire protocol as implemented

### 2.1 Header

| Item | Finding | Tag / source |
|---|---|---|
| Magic | `0x0abcdef0` built with `movw #0xdef0; movt #0xabc` in every sender (e.g. 0x2faf34 login, 0x384ed8, 0x3900c2) | [confirmed] |
| Reverse magic | `0x0fedcba0` is accepted on receive in `NetMsgIpDomain::netRecvCmdV20` (0x3a0e36) and `NetMsgSong::netRecvCmdV20` (0x3a204e) | [confirmed] |
| Third magic | `0x0abcabc0`: `BaichuanDevice::sessionSendData` (0x2f4826, compare at 0x2f48f4) routes such frames to `NetMsgClient::httpSend` (libcurl) | [confirmed]; purpose [open] |
| Header length | 20 bytes, or 24 when the protocol version is 2 or the encryption version is 2 (`sessionSendData`, 0x2f482e–0x2f4846) | [confirmed] |
| Class + status word (offset 16) | Login "version detect" request: u32 `0x6514dc12` (status `0xdc12`, class bytes `14 65`) at 0x2faf20; modern requests `0x64140000` (class `14 64`, status 0) in all senders; device login reply class `0x6614` checked at 0x2f346e | [confirmed]; matches research §1.2 |
| Encryption version | On the login reply with class `0x6614` the SDK takes the **low byte of the status field** and calls `BaichuanEncryptor::setXmlEncryptVersion` with it (`BaichuanDevice::handleResponseV20`, 0x2f346c–0x2f3584). So `0xdd00`/`dd01`/`dd02`/`dd12` → version 0/1/2/0x12 | [confirmed] |
| Login decrypt | While logging in, replies to cmd 1 are XOR-decrypted even when the version is 2 (forced mode 1 at 0x2f354c) | [confirmed]; matches research §1.3 note |

### 2.2 Commands

The ID↔name mapping, the request templates and the cross-check against the research report and reolink_aio are in
`docs/protocol/bc-message-catalog.md`. Lookups: `get_sdk_cmd(int)` (0x307718), `bc_get_netcmd_str(int)` (0x307770),
`bc_get_cmd_str(int)` (0x3077b8) scan `g_net_cmd_map` (0x8697f8) and `g_bc_cmd_map` (0x860edc). [confirmed]

### 2.3 Extension (binary data header)

`Net_get_query_from_xml` (0x39e674) parses these Extension children: `channelId`, `streamType` (names
`mainStream`/`subStream`/`mobileStream`/`externStream`/`featureTrack`), `inputId`, `outputId`, `rfId`,
`binaryData`, `rawSize`, `compressType`, `encryptPos`, `encryptLen`, `checkPos`, `checkValue`, `userName`,
`token`. [confirmed]

`BaichuanDevice::handleResponseV20` (around 0x2f34b8–0x2f365e) then, for binary payloads of commands 3, 5, 8 and
298/326/327 (bitmask test), decrypts **`encryptLen` bytes starting at `encryptPos`** (not only at offset 0), and
if `checkPos` is set compares the u32 at `payload[checkPos]` with `checkValue`. [confirmed control flow; field
semantics inferred from names]. The OSS clients only know `encryptLen` at offset 0; a client should honour
`encryptPos` when present. `compressType`/`rawSize` suggest zlib-compressed payloads (`libz` is linked) [inferred].

### 2.4 Stream type names

Table at 0x836df8 (index → string), used by the Preview, FileInfoList and CoverPreview builders: 0 `mainStream`,
1 `subStream`, 2 `mobileStream`, 3 empty, 4 `externStream`, 5 empty, 6 `featureTrack`. Out-of-range → empty
string. [confirmed] This matches nvrview's tiers (main 0, sub 1, mobile 2, extern 4). The app's "Clear / Balanced /
Fluent" map to `mainStream` / `externStream` / `subStream` [inferred, UI mapping is in
`docs/official-app/ui-flows.md` and the Java/RN docs].

### 2.5 XML element-name table

A second table at 0x873df4 (363 entries of {u32 id, 2×u32, char[32] name}, terminated by id `0xffffffff`) lists
known XML root elements with internal IDs (`LoginUser`=1, `LoginNet`=2, `Preview`=401, `FileInfoList`=1401,
`DeviceInfo`=1801, `ReplaySeek`=5401, `DayRecords`=5701, …). The IDs are SDK-internal, **not** wire command IDs.
Full list: `.ai_local/tmp/agent-native/xmltag-ids.txt`. [confirmed table; meaning of IDs inferred]

## 3. Encryption and login

### 3.1 `BaichuanEncryptor`

| Method | Behaviour | Source |
|---|---|---|
| `encrypt(char*, int len, int offset, int mode)` / `decrypt` | mode 0 → no-op; mode 1 → XOR: `b ^= KEY[(offset+i) & 7] ^ (offset & 0xff)`, `KEY` = `1F 2D 3C 4B 5A 69 78 FF` (`netXmlEncryptionV1(char*,int,int)::key` at 0x873dac); mode 2 or `(mode & 0xf0) == 0x10` → AES-128-CFB128 (`AES_set_encrypt_key` 128 bit + `AES_cfb128_encrypt`, `num` reset to 0 and IV copied fresh on every call) | 0x382d7c, 0x382f38 [confirmed] |
| default IV | 16 bytes at 0x1ddbd8: ASCII `0123456789abcdef`; a per-session IV can be set with the 2-argument `setXmlAesEncryptKey(key, iv)` | [confirmed] |
| `setXmlAesEncryptKey(const char*)` | copies 16 bytes of the given string as the AES key | 0x382bcc [confirmed] |
| `aesEncrypt(char*, int, key, iv)` | same CFB128 primitive with explicit key/IV (used for other features) | 0x382a94 [confirmed] |
| `hmac256`, `rsaEncrypt/Decrypt`, `randomString` | used by the newer login variants (signature login v3, auth-code login, ECDHE fields in `get_ecdhe_from_xmlnode`) | [confirmed names; flow open] |

The research report's description (§1.3) is **confirmed**: XOR as stated, AES-CFB128 with IV `0123456789abcdef`
restarted per unit, `dd12`-style "full AES" handled by the `0x1X` branch.

### 3.2 Password login (`BaichuanDevice::deviceLogin`, lambda at 0x2fad08)

Step order read from the lambda: [confirmed unless marked]

1. Step "version detect": header word `0x6514dc12`, logs "send version detect" / "recv version detect". The reply
   carries `<Encryption>` with `type`, `nonce`, and possibly `sigVer` (`net_encryption_x2s` reads `md5`,
   `nonce`, `sigVer`). The SDK logs `sha256(nonce)` and `sha256(p2p sid)` for diagnostics only (`SHA256` call,
   0x2faedc).
2. `userName` = `Md5_string_encrypt(sprintf("%s%s", user, nonce))` (0x2fb12c–0x2fb138).
3. `password` = `Md5_string_encrypt(sprintf("%s%s", plainPassword, nonce))`, where the stored password is first
   decrypted with `BCSDK_Decrypt` (0x2fb17a–0x2fb1a8).
4. If the negotiated encryption version is 2: AES key = `Md5_string_encrypt(sprintf("%s-%s", nonce, plainPassword))`
   → `setXmlAesEncryptKey` (first 16 chars) → `setXmlEncryptVersion(2)` (0x2fb212–0x2fb24a).
5. Body (0x2fb2de–0x2fb3c6):

```xml
<body>
  <LoginUser version="1.1"><userName>H</userName><password>H</password><userVer>1</userVer>[<authType>authLogin</authType>]</LoginUser>
  <LoginNet version="1.1"><type>LAN</type><udpPort>0</udpPort></LoginNet>
</body>
```

`Md5_string_encrypt` (0x398f24): MD5, each byte formatted with `"%02X"`, the first **31** characters copied and
NUL-terminated (16+15 bytes stored at 0x398fa6–0x398fb0). So H(x) = upper-case hex MD5 truncated to 31 chars.
**Confirms** the research report (§1.4), including the 31-character quirk. [confirmed]

Other login variants exist: `BaichuanDevice::signatureLoginV3` ("signature v3", needs a cloud UID/`cUID`) and
`BaichuanDevice::authCodelogin` (V2 with `nonceLen` check). They serve cloud-bound "account devices"; not needed
for local login with a user and password. [confirmed names]

`authCodelogin` works locally and gives access to a camera on which the owner can only create a share link. Confirmed
with a Duo 3 PoE:

1. The handshake is the same as in a normal login. Then the client sends `LoginUser` with `authType` =
   `getAccesskey` and `AuthInfo` (`authCode` = H(code + nonce), `phoneModel` = a free label).
2. The reply (status 200) has `accessInfo` with `userName` and `accesskey`. Both are Base64 of AES-128-CFB, with the
   key made from `nonce-code` in the same way as the session key.
3. A code works once. The second try gets status 414.
4. All later logins use this account with `authType` = `authLogin`. Without `authType` the camera answers 401.

Login error strings: "login failed rspCode(%d), token out of time", "token out of client time"; reply parser
`net_login_error_info_x2s` reads `remainTimes` (lockout counter). [confirmed]

### 3.3 Logout, keepalive

`BaichuanDevice::deviceLogout` sends cmd 2. Keepalive: `NET_HEART_BEAT_V20` = 0 and `NET_HEARTBEAT_PC_V20` = 234
exist in the table, and `NET_GET_LINKTYPE_V20` = 93 (`<LinkType version="1.1"><type/></LinkType>` built by
`net_link_type_s2x`). Which one the app uses as idle keepalive was not traced. [open]

### 3.4 libJniAPI "bcv1" codec (not BC)

`Encrypt_bcv1` (libJniAPI 0xcc24): rotate the whole buffer right by 3 bits, then XOR with an 8-byte ASCII constant built on the
stack (0xcc3a–0xcc4c; value not reproduced here). `Decrypt_bcv1` reverses it. Java uses it only in `JniAPI.nativeEncodeUDPPacket` /
`nativeDecodeUDPPacket` for a UDP exchange with `push.reolink.com:9504` (`com/android/bc/devicemanager/Device.java`
around line 5767, `ProductRelatedInfo.UDP_PUSH_SERVER`). Irrelevant for LAN use. [confirmed]

### 3.5 Local credential storage

`BCSDK_Encrypt`/`BCSDK_Decrypt` serve the local storage of device passwords. This is not a wire format, and the new app
does not need it, so it is not described here. [confirmed]

## 4. Connection layer

### 4.1 Paths

| Path | Classes | Facts |
|---|---|---|
| Direct TCP (IP or host name) | `BCSDKDevicePolicyIP`, `NetMsgIpDomain` (`netConnect`, `netSend`, `netRecvCmdV20`) | Default port string "9000" when the device port is 0 (`addDevice`). Log: "device is in LAN!! host:%s". [confirmed] |
| Song P2P (UDP, by UID) | `BCSDKDevicePolicyP2P`, `NetMsgSong`, `p2p_*` | XML control messages `<P2P>…</P2P>` such as `<P2P><C2D_S><to><port>%d</port></to></C2D_S></P2P>`; packet magic `0x2a87cf3a` (13 uses, e.g. `p2p_scan`, `p2p_make_cmd`), `0x2a87cf10` (7) and `0x2a87cf20` (9) — the "connect / data / ACK" magics that reolink_aio documents for BcUdp. Default UID port "2015". [confirmed] |
| Relay ("trans P2P") | `BCSDKDevicePolicyTransP2P::deviceOpenWithoutLogic` | Opens with the port string "2018" (0x2ba16a); log strings "p2p_make_c2d_try_relay … relay=%s:%d", "no tcp relay". [confirmed]; whether 2018 is a relay port or a local proxy port [open] |
| HTTP | `NetMsgClient::httpSend/httpReceive`, `BCHTTP_*` | Only for frames with magic `0x0abcabc0`. [confirmed]; use [open] |

P2P command names (table at 0x87b684, 92-byte entries; C = client, D = device, M = main/query server,
R = register server, RLY = relay): `C2D_S`, `D2C_S_R`, `D2M_Q`, `M2D_Q_R`, `C2M_Q`, `M2C_Q_R`, `D2R_R`,
`R2D_R_R`, `R2D_C`, `D2R_C_R`, `C2D_C`, `D2C_C_R`, `C2D_DISC`, `D2C_DISC`, `C2R_C`, `R2C_T`, `R2C_C_R`,
`D2C_HB`, `D2R_HB`, `R2D_HB_R`, `C2D_HB`, `D2C_T`, `D2C_CFM`, `C2D_T`, `C2D_A`, `C2R_CFM`, `C2R_DISC`,
`D2R_DISC`, `D2RLY_RQ`, `RLY2D_RQ_R`, `C2RLY_RQ`, `RLY2C_RQ_R`, `C2R_RQ`, `R2C_RQ_R`. [confirmed names;
expansion of the letters inferred]

### 4.2 UID classes (`net_get_p2p_type`, 0x39ef0c)

UID prefix `9527`, `9526` or `BLAZ` → type 2; `BCPTP` or `XCPTP` → type 1; otherwise the type depends on the UID
length (shorter than 20 → 2, else 0). `BCAPI_XCUID2SongUID` / `p2p_uid_xc2bc` convert "XC" UIDs to the Song form.
[confirmed comparisons; meaning of the type numbers open]

### 4.3 Server names

`p2p_dns_init` (0x6e0bb8) picks a format by `ctrl->area`: 0 → `p2p%d.reolink.com`, 1 → `p2p%d.reolink.review`,
2 → `p2p%d.reolink.com.cn`, for up to 16 region indices, resolved in threads named `p2p_dns_%d`. A default region
list (JSON, `BCSDK_GetDefaultServerListJson`) names `p2p1/2/3/6/7/8/9.reolink.com`, `apis.reolink.com`,
`pushx.reolink.com`. Full list: `docs/official-app/cloud-endpoints.md`, section "Native layer". [confirmed]

### 4.4 Implication for our app

A LAN/VPN client needs only the direct TCP path on port 9000. Nothing in the native connection code requires a
cloud round trip for an IP-addressed device: the IP policy opens a TCP socket to host:port and logs in. [inferred
from `BCSDKDevicePolicyIP` and `NetMsgIpDomain`; verify dynamically that no P2P query is sent when the device is
added by IP]

## 5. Media

### 5.1 Receive pipeline

`BaichuanPreviewer/Replayer/Downloader::handleBinaryDataResponse` → `BaichuanStreamDelegate::write` (logs "Drop
Frame Type: %d") → `AssembleBuffer` → `BaichuanLiveStreamDelegate` (memory ring) or `BaichuanFileStreamDelegate`
(file-backed buffer for playback/download) → `MediaDecoder` → renderer. [confirmed call chain names]

The BcMedia record parser itself (the `1001`/`00dc`/`01dc`/`01wb`/`05wb` markers) is in non-exported code; I did
not find the markers as literal constants or strings. The talk sender writes `0x62773130` = ASCII `01wb` for ADPCM
(`BaichuanTalker::audioTalkSendStream`, 0x3933f0), which confirms the record naming. Codec strings: `H264`, `H265`,
`HEVC`, `adpcm`, `g711`, AAC. [confirmed strings; BcMedia layout taken from the research report, not re-derived]

### 5.2 Decode and render

* Video: `FFmpegVideoDecoder` (`avcodec_find_decoder`, `avcodec_send_packet`, `av_hwframe_transfer_data`,
  `av_hwdevice_get_type_name`); no `AMediaCodec` imports. `VideoFrameDecoder::parseNalus` handles Annex-B NAL units
  (`bc_avc_annexb_demux`). [confirmed]
* Audio: `FFmpegAACDecoder`, `ImaAdpcmDecoder`, resampling via `swr_*`, `SoundTouch` for speed changes.
  [confirmed]
* Render: OpenGL ES 3 shaders (YUV planar and NV12), fisheye models (`RenderModelFish*`). [confirmed]
* What Java gets: `OnRenderFrameCallback` with `RENDER_FRAME_DESC{version, type, pts, utc, delay, video, audio}`;
  `video` = `RENDER_VIDEO_FRAME_DESC{format, frameRate, height, plane[], tlvData, width}` (decoded planes),
  `audio` = `RENDER_AUDIO_FRAME_DESC{channels, hasAAC, length, media, profile, sampleRate}`. [confirmed from JNA
  classes] The `utc` field carries the camera's wall clock per frame, which the timeline uses. [inferred]

For our app: do the same in Kotlin with `MediaCodec` (the official app uses FFmpeg in software; we do not need to).

### 5.3 Download to MP4

* `BCSDKDownloader::startDownloadByTime` / `startDownloadFile` create a `BCSDKMP4FileMaker` (0x2bd606, 0x2bd048)
  and download into a temporary folder (`__makeTempleFolder`, `getTempleDownloadFile`, `getTempleConvertFile`).
* `BCSDKMP4FileMaker::startFileMakerWidthFrameDesc` parses SPS (`bc_avc_parse_sps`, `hvcc_parse_sps`), detects
  HEVC (`getIsHevc`) and multi-slice frames, sets rotation (`bc_mp4_set_rotate`); `writeFrameWithDesc` calls
  `bc_mp4_write_ex`. Getters: width, height, frame rate, `getMP4HasAAC`, sample rate, AAC profile, duration.
* `bc_mp4_*` writes ftyp/moov/mdat (`bc_mp4_iso_*`) or fragmented MP4 (`bc_mp4_fragment_*`, `styp`, `moof`,
  `sidx`), builds avcC (`bc_mp4_write_avc_sps/pps`) and hvcC (`bc_mp4_write_hvcc_nalunit`), and can embed a
  TLV metadata box (`bc_mp4_write_moov_tlv`, used for AI/motion trajectory data).
* `BCSDK_Mp4FileMerge` (0x28be28) opens each part with `bc_mp4_open`/`bc_mp4_getinfo` and writes one file;
  `BCSDK_Mp4FileInfo` fills three integers (JNA: three `IntBuffer`s; meaning [inferred]: duration, size, codec-like info). FFmpeg's muxer (`avformat_alloc_output_context2`,
  `av_interleaved_write_frame`) is only referenced from `EncodeAudio`. [confirmed]

For our app: Android `MediaMuxer` plays the role of `bc_mp4_*`; csd-0/1/2 from the first keyframe's parameter sets.

### 5.4 Encrypted recordings

The SDK knows record encryption: `NET_SET_RECORD_DECRYPT_KEY_V20` (508), `NET_GET/SET_RECORD_ENC_CFG_V20`
(507/506), capability `supportEncryptRecord`, string "key dismatch cmd %d" (`rec_dec_key_dismatch_handle`). If a
user enables SD-card encryption, playback/download will need command 508 with a key first. [confirmed existence;
flow open]

## 6. HTTP / CGI inside the native libs

* No `api.cgi`, `cgi-bin` or `.cgi` string in `libBCSDKWrapper.so`, `libJniAPI.so` or `libconntest.so`
  (`grep -a`, count 0). The native SDK never uses the camera's HTTP CGI API. [confirmed]
* libcurl is linked (DoH support strings, cookie file, proxy). Its only caller found is `BCHTTP::Call`
  (`curl_easy_handler`, `curl_post_easy_handler`, header `Content-Type:application/json`), reached through
  `BCHTTP_RegisterClient/CreateCall/EnqueueCall` from `NetMsgClient::httpSend` and `httpReceive`. No caller of
  `BCHTTP_SetRequestUrl` was found in the native code, so the URL comes from outside the library (JNA or a
  non-exported path). [confirmed calls; purpose open]
* The JSON API (`/json_api/...`) is an in-process router for the React Native layer, not HTTP. [confirmed]

## 7. Open questions and what to verify dynamically

Hook targets are exported symbols of `libBCSDKWrapper.so` unless noted (Frida: `Module.getExportByName`).

| # | Question | Suggested dynamic check |
|---|---|---|
| 1 | Full XML of every request and reply, including the parts the static extractor missed (FileInfoList search open: time range and record-type element names; ReplaySeekV2 `durationList`) | Call `BCSDK_SetLogLevel` with the most verbose level, or hook `_Z7SDK_LOGjPKcS0_z` / `_Z8DEBUGMSGPKcS0_z`: the SDK already logs "net_send host:%s net_cmd(%-4d) sdk_cmd(%-4d) … send xml: %s" and "receive xml". Alternatively hook `TiXmlDocument::Accept` / `TiXmlPrinter` output. |
| 2 | Plain bytes before encryption | Hook `_ZN17BaichuanEncryptor7encryptEPciii` and `…7decryptEPciii` (args: buffer, length, offset, mode); dump on entry/exit. |
| 3 | Which keepalive the app sends (0, 93, 234) and how often | Hook `_Z10xmlSndFunci17tag_NET_CMD_V20_E…`, `_Z13simpleSndFunci17tag_NET_CMD_V20_E` and the `…CH`/`…CH2`/`…Rt` variants; log arg 2 (command ID). |
| 4 | Header bytes 12–15 (message number / channel) as the app fills them | Hook `_ZN14NetMsgIpDomain7netSendEPci` and log the first 24 bytes. |
| 5 | Purpose of magic `0x0abcabc0` and of `NetMsgClient::httpSend` | Hook `_ZN12NetMsgClient8httpSendEi17tag_NET_CMD_V20_Ei` and `BCHTTP_SetRequestUrl`. |
| 6 | `encryptPos`, `compressType`, `checkPos` in real replies on the user's cameras | Hook `_Z22Net_get_query_from_xmlPcP18netc_query_param_t`; print the Extension text. |
| 7 | Does adding a device by IP ever trigger P2P DNS / UDP | Traffic capture; hook `_Z12p2p_dns_initP10p2p_ctrl_t` and `_Z11p2p_dns_addPc9P2P_DNS_Ei`. |
| 8 | Raw BcMedia as received (to build test fixtures) | Hook `_ZN22BaichuanStreamDelegate5writeEPhjbb` (buffer, length) and save to a file. |
| 9 | MP4 produced by the app (reference output for our muxer) | Hook `BCSDK_StartDownloadByTime` args, then pull the file from the app's download folder; hook `bc_mp4_write_ex` for per-frame timing. |
| 10 | Login variant chosen per device (password, auth code, signature v3) | Hook `_ZN14BaichuanDevice11deviceLoginEPv`, `…16signatureLoginV3EP13BC_LOGIN_INFO`, `…13authCodeloginEP13BC_LOGIN_INFO`. |
| 11 | Meaning of P2P types 0/1/2 from `net_get_p2p_type` and of port "2018" | Hook `_Z16net_get_p2p_typePKcPi` and `BCSDKInternalDevice::deviceOpen` (args protocol, host, port). |
| 12 | 806/807: used by reolink_aio, absent from `g_net_cmd_map` | Capture whether the official app ever sends them. |
