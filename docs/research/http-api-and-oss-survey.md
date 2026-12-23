# A — Reolink HTTP(S) API, standard streams, and open-source clients

Research date: 2026-12-21. Method: passive static reading of cloned repositories and public docs only. No code was run, and no device or network was contacted.

## Conventions

- **OSS** = `.ai_local/tmp/oss`. Every repository below was cloned there with `git clone --depth 1`. Home Assistant core and Scrypted are sparse checkouts.
- **GUIDE** = `OSS/reolink_api_wrapper/docs/api_guide.txt`. This is a text extraction of Reolink's official *Camera HTTP API User Guide, Version 8 (2023-4)*. The same PDF is at `OSS/reolink_api_wrapper/docs/reolink-camera-http-api-user-guide-v8.pdf` and at `OSS/reolink-api-docs-mnpg/official/Camera HTTP API User Guide_v8.pdf`. The v7 PDF is at `OSS/reolink_aio/doc/Camera HTTP API User Guide_v7.pdf`. No PDF renderer is installed here, so I cite the text extraction by line and the PDF by section number.
- **AIO** = `OSS/reolink_aio` (commit e1a67f0, 2026-12-20). **HA** = `OSS/ha-core/homeassistant/components/reolink` (commit 948bd98, 2026-12-21, pins `reolink-aio==0.24.0`).
- **HA-OLD** = `OSS/../research/ha-old/2026.6.0-*.py`. These are the HA 2026.6.0 `views.py` and `media_source.py`, fetched with `gh api` to show the HTTP VOD path that HA has since replaced.
- Evidence tags: **[code]** = confirmed in code; **[doc]** = documented by Reolink, a project README, or an issue (field report); **[inf]** = my inference.

---

## 1. The Reolink HTTP API (`/cgi-bin/api.cgi`)

### 1.1 Transport and envelope

- **Endpoint.** The endpoint is `http(s)://HOST[:PORT]/cgi-bin/api.cgi?cmd=<Cmd>&token=<T>[&extra query params]`. **[doc]** GUIDE 357-365; **[code]** AIO `reolink_aio/api.py:1289-1293`. Scrypted calls `/api.cgi` without the `cgi-bin/` prefix, and that form evidently works too. **[code]** `OSS/scrypted/plugins/reolink/src/probe.ts:28,77`.
- **Defaults.** HTTPS is on by default and HTTP is off. HTTP has to be enabled under Settings → Network → Advanced → Port Settings. **[doc]** GUIDE 357-359. A camera that gets an HTTP request when it expects HTTPS can answer HTTP 300. **[code]** AIO `api.py:6370-6375`.
- **Self-signed certificate.** Every client disables certificate verification: AIO uses `CERT_NONE` with `set_ciphers("DEFAULT")` (**[code]** `api.py:116-119`), and Scrypted uses `rejectUnauthorized: false` (**[code]** `probe.ts:38-39`). HA-OLD used `verify_ssl=False` with `SSLCipherList.INSECURE` (**[code]** HA-OLD `views.py:52-56`). On Android you need a per-host TrustManager (TOFU / pinned self-signed cert), and possibly legacy cipher suites. **[inf]**
- **JSON request and response.** The request body is a JSON **array** of `{"cmd", "action", "param"}`. The response is an array of `{"cmd", "code", "value" | "error"}`. `action: 1` additionally returns `initial` and `range`. **[doc]** GUIDE 371-403, 424-425.
  - The camera labels JSON responses `Content-Type: text/html`. **[code]** AIO `api.py:6387-6389`.
  - Batches of more than about 35 commands fail with rspCode -16. **[code]** AIO `api.py:94, 6173-6187`.
- **POST and GET.** The guide says "only support the POST method" (GUIDE 361), but clients issue binary commands as GET with query parameters: Snap, Download and Playback in AIO `api.py:6300-6311`, and GetDevInfo in Scrypted `probe.ts:27-40`. JSON commands are POSTed (AIO `api.py:6318-6320`). **[code]**
- **Error object.** Errors have the form `"error": {"rspCode": int, "detail": str}`. Codes: -1 missing param, -4 param error, **-5 max session**, **-6 please login first**, -7 login failed, -8 timeout, **-9 not support**, -12/-13 get/set config failed, -16 send failed, -17 receive failed. **[doc]** GUIDE 20206-20330.
  - AIO detects auth failures by these strings: `"please login first"`, `"invalid user"`, `"login failed"`, `"password wrong"`, and `"Login has been locked"`. **[code]** `api.py:6335-6368`.

### 1.2 Login and token flow

There are two modes: a long session with a token, and a short session with `user=…&password=…` on every URL. **[doc]** GUIDE 429-434, 713-722.

Login request:
```http
POST /cgi-bin/api.cgi?cmd=Login&token=null
[{"cmd":"Login","action":0,"param":{"User":{"Version":"0","userName":"admin","password":"…"}}}]
```
Login response:
```json
[{"cmd":"Login","code":0,"value":{"Token":{"leaseTime":3600,"name":"42da7586d7b82a6"}}}]
```

- **Request fields.** `Version` 0 means no private encryption. 1 is a private protocol that is "not provided externally". `userName` and `password` are 1–31 characters each. **[doc]** GUIDE 444-478, 4872-4964.
- **Token query parameter.** AIO sends `token=null` on Login, and `token=<name>` on every other call. **[code]** `api.py:1344-1376, 6254-6257`.
- **Token lifetime and renewal.** The token lasts `leaseTime` seconds, normally 3600. **[doc]** GUIDE 405-409. AIO re-logs in 300 s before expiry, behind a mutex. **[code]** `api.py:1318-1333`.
- **Session limit.** Devices allow only a few sessions (-5 "max session"). AIO therefore always logs out before logging in. **[code]** `api.py:1335`.
- **Logout.** The request is `[{"cmd":"Logout","action":0,"param":{}}]` with the token. **[doc]** GUIDE 4966-4990; **[code]** `api.py:1624-1636`.
  - Known firmware bug: a Logout *without* a token breaks later logins for about one hour, so never send a tokenless Logout. **[code]** comment at `api.py:1642-1651`.
- **Short-session first (Scrypted).** Scrypted first tries the short session (`GetDevInfo&user=&password=`), then Login, then falls back to basic credentials. **[code]** `probe.ts:57-123`. Short sessions avoid the session limit, at the cost of a password in every URL. **[inf]**
- **Password encoding by protocol.** RTSP URLs need a **percent-encoded** password. RTMP and FLV URLs need it **unencoded** in the query. **[code]** AIO `api.py:3427, 3446, 3588`.

### 1.3 Device discovery: GetDevInfo, GetAbility, GetChannelstatus, GetNetPort

**GetDevInfo**

- Request: `[{"cmd":"GetDevInfo","action":0,"param":{}}]`.
- Response `value.DevInfo` contains: `model`, `type`/`exactType` ("IPC" | "NVR" | "WIFI_NVR" | "HOMEHUB"), `channelNum`, `firmVer`, `hardVer`, `diskNum`, `serial`, `wifi`, and others. **[doc]** GUIDE 2887-2953.
- AIO derives `is_nvr` when the type is NVR, WIFI_NVR or HOMEHUB, and `is_hub` when it is HOMEHUB. **[code]** `api.py:3920-3922`.

**GetAbility**

- Request: `[{"cmd":"GetAbility","action":0,"param":{"User":{"userName":"<user>"}}}]`.
- Response: `value.Ability` holds host-level keys, each shaped `{"permit":n,"ver":n}`, plus `abilityChn[]`, one entry per channel. `ver == 0` means unsupported. **[doc]** GUIDE 1052-1104; **[code]** AIO `api_version()` `api.py:2021-2038`.

Abilities that matter for this app **[doc]** (GUIDE line given for each):

| Ability | Meaning | GUIDE line |
|---|---|---|
| `abilityChn[].live` | 1 = main/extern/sub, 2 = main/sub | 1893-1897 |
| `recDownload` | supports downloading record files | 1934-1938 |
| `recReplay` | supports online playback | 1940-1944 |
| `ptzType` | 0 none, 1 AF (zoom/focus only), 2 PTZ, 3 PT, 5 PTZ without speed | 1946-1956 |
| `ptzCtrl` | 1 zoom; 2 zoom and focus with slider | 1957-1962 |
| `mainEncType` | 0 H.264, 1 H.265 main stream | 2053-2056 |
| host `rtsp` / `rtmp` / `httpFlv` | protocol support | 2284-2292, 2359-2362 |

How clients use these abilities:

- AIO sets `replay` only when `recReplay > 0`. It sets `zoom`/`focus` when `ptzType ∈ {1,2,5}` and GetZoomFocus returned a range, and it also sets `zoom` for `supportDigitalZoom`. It sets `RTSP`/`RTMP`/`FLV` from the `rtsp`, `rtmp` and `httpFlv` abilities. **[code]** `api.py:1684-1696, 1757-1806`.
- Scrypted picks its stream list from `live` and `mainEncType`. **[code]** `OSS/scrypted/plugins/reolink/src/main.ts:869-905`.

**GetChannelstatus** (NVR/Hub only)

- Response `value`: `{"count":N,"status":[{"channel":i,"online":0|1,"name":…,"typeInfo":model,"uid":…,"sleep":0|1}]}`. **[code]** AIO `api.py:3816-3854`. The GUIDE spells it `Getchannelstatus` (GUIDE 4687).

**GetNetPort**

- Request: `[{"cmd":"GetNetPort","action":1}]`.
- Response `value.NetPort`: `{"httpEnable":0,"httpPort":80,"httpsEnable":1,"httpsPort":443,"mediaPort":9000,"onvifEnable":1,"onvifPort":8000,"rtmpEnable":0,"rtmpPort":1935,"rtspEnable":1,"rtspPort":554}`. **[doc]** GUIDE 8242-8301.
- **SetNetPort** takes the same object under `param.NetPort`. **[doc]** GUIDE 8352-8380; **[code]** AIO `api.py:4412`. HA uses it to enable RTSP, ONVIF and RTMP automatically. **[code]** HA `host.py:282-325`.

**GetRtspUrl**

- Request: `[{"cmd":"GetRtspUrl","action":0,"param":{"channel":1}}]`.
- Response: `{"rtspUrl":{"channel":1,"mainStream":"rtsp://IP:554/Preview_02_main","subStream":"rtsp://IP:554/Preview_02_sub"}}`. **[doc]** GUIDE 9819-9873.
- AIO prefers this URL when the `rtsp` ability is 3 or higher. **[code]** `api.py:3533-3542, 4180-4185`.

### 1.4 Search: list SD-card recordings

Request (the time is the camera's local wall-clock time, with no timezone):
```json
[{"cmd":"Search","action":0,"param":{"Search":{
  "channel":0, "onlyStatus":0, "streamType":"main",        // "main" | "sub"
  "StartTime":{"year":2020,"mon":12,"day":21,"hour":12,"min":26,"sec":1},
  "EndTime":  {"year":2020,"mon":12,"day":21,"hour":12,"min":34,"sec":1}}}}]
```
Response with `onlyStatus=0`:
```json
[{"cmd":"Search","code":0,"value":{"SearchResult":{"channel":0,
  "Status":[{"year":2020,"mon":12,"table":"0000000000000000111110000000000"}],
  "File":[{"name":"Mp4Record/2020-12-21/RecM01_20201221_122057_202123_6D28C08_E4B0AE.mp4",
           "size":14987438,"type":"main","frameRate":0,"width":0,"height":0,
           "StartTime":{…},"EndTime":{…}}]}}}]
```

- **Search request and response.** **[doc]** GUIDE 12721-13030.
  - With `onlyStatus:1` the response holds only the per-month day bitmap `Status[].table`, where character i is day i+1.
  - `File` is absent when nothing matches.
  - The guide warns that large searches time out.
- **Extra fields in practice.** Real responses also carry `PlaybackTime` (a UTC-based timestamp), and `size` can be a string. **[code]** AIO `typings.py:363-430`.
  - When `name` is missing, AIO synthesises a file name from `PlaybackTime` formatted as `YYYYmmddHHMMSS`. **[code]** `typings.py:418-424`.
  - On dual-lens/TrackMix devices, `iLogicChannel: 1` selects the second lens. **[code]** `api.py:5935-5976`.
- **File-name formats.** File names encode times and trigger flags:
  - `RecM01_YYYYMMDD_HHMMSS_HHMMSS_<hexflags>_<size>.mp4` on cameras;
  - `/mnt/sda/<UID>-<NAME>/Mp4Record/…/RecM02_DST…` on hubs;
  - `.vref` files on Home Hub.
  - Parser: **[code]** AIO `typings.py:455-515`.
- **How AIO searches today.** Current AIO searches files over **Baichuan** first (cmd 14/15, split per day, because ranges that cross midnight return nothing on an E1). It falls back to HTTP `Search` only when Baichuan fails. **[code]** `api.py:5901-5933`; `baichuan/baichuan.py:4800-4830`.
- **NVR batching.** AIO batches month-status queries as several Search entries in one POST. **[code]** `api.py:5946-5976`.

### 1.5 Download: fetch a recording file

The request is a **GET** with no body:
```
GET /cgi-bin/api.cgi?cmd=Download&source=<name from Search>&output=<suggested filename>&token=T
```
Response headers:
```
Content-Type: apolication/octet-stream        <- Reolink typo
Content-Length: 2244776
Content-Disposition: attachment;filename=…
ETag: "5fe0136c-2240a8"
Accept-Ranges: bytes
```

- **Request and headers.** **[doc]** GUIDE 13032-13089. AIO accepts both content types, `application/octet-stream` and `apolication/octet-stream`, and requires `Content-Length` and `Content-Disposition`. **[code]** `api.py:3762-3793, 6390-6392`.
- **Optional `start` parameter.** AIO appends `&start=YYYYMMDDHHMMSS` when the name matches `Rec…_(DST)?YYYYMMDD_HHMMSS`. **[code]** `api.py:3692-3703`.
- **Range support: documented, but unreliable in the field.** The guide advertises `Accept-Ranges: bytes` (**[doc]** GUIDE 13080). HA-OLD forwarded the browser's request headers, including Range, to the camera (**[code]** HA-OLD `views.py:94-117`). Field reports contradict the guide:
  - The Home Hub "ignores HTTP Range requests entirely" and throttles Download/NvrDownload to about 200–250 KB/s. **[doc]** `OSS/reolink-hub-playback-bridge/README.md:12-15`; reolink_aio issue #184.
  - HA PR #192887 (merged 2026-11-22) says Safari/iOS playback "required HTTP range requests" and that the old HTTP path broke seeking in Chrome and Edge. **[doc]** https://github.com/home-assistant/core/pull/192887
  - Plan to probe Range per device and to fall back to sequential download plus a local file. **[inf]**
- **Firmware bugs reported against HTTP Download.**
  - Doorbell D340W and Doorbell PoE: the connection resets on every Download or Playback, while Snap and Search still work. **[doc]** https://github.com/starkillerOG/reolink_aio/issues/227
  - NVR: no response at all to `cmd=Download`. **[doc]** issue #190.
  - Home Hub: HTTP 500 after the first clip. **[doc]** issue #214.
  - Lumus Pro: Download makes the camera prepare a temp file on the SD card, can wedge playback until a power cycle, and sends a malformed header line. **[doc]** https://github.com/starkillerOG/reolink_aio/pull/186
- **NVR download flow.** The NVR needs a prepare step: `NvrDownload` (action 1) with `{channel, iLogicChannel, streamType, StartTime, EndTime}` returns `value.fileList[{fileName:"fragment_01_20201224101100.mp4", fileSize:"2122011"}]`. You then call `Download&source=<fileName>`. **[doc]** GUIDE 13196-13330; **[code]** AIO `api.py:3709-3760, 3775-3782`; reolinkapipy `reolinkapi/mixins/nvrdownload.py:5-54`.

### 1.6 Playback (HTTP): stream a recording

**[doc]** GUIDE 13143-13194 documents the same shape as Download:
```
GET /cgi-bin/api.cgi?cmd=Playback&source=<name>&output=<name>[&start=YYYYMMDDHHMMSS]&token=T
```

- **What it returns varies by device.** Some devices return MP4. Others return **FLV** regardless of the file name:
  - HA-OLD saw `video/x-flv` from `cmd=Playback` and retried with `Download`. **[code]** HA-OLD `views.py:131-158`.
  - The Home Hub "serves the response as raw FLV no matter what the filename says". **[doc]** `OSS/reolink-hub-playback-bridge/README.md:17-19`.
  - Lumus Pro answers `video/x-flv`. **[doc]** reolink_aio PR #186.
- **Performance and seeking.**
  - reolinkapipy notes that Playback "yields much improved download speeds" on TrackMix WiFi. **[doc]** `OSS/reolinkapipy/reolinkapi/mixins/download.py:6-8`.
  - On the Home Hub, Playback is not throttled, and mid-clip seeking works through an undocumented `seek=` parameter by re-requesting. **[doc]** issue #184, comment by the bridge author.
- **Which command to use per device.** HA-OLD media_source chose as follows. **[code]** HA-OLD `media_source.py:76-98`.

  | Recording | Device | Command |
  |---|---|---|
  | `.mp4` or `.vref`, or any recording on a Hub | NVR or Hub | `DOWNLOAD` |
  | `.mp4` or `.vref` | camera | `PLAYBACK` |
  | other | NVR | `NVR_DOWNLOAD` |
  | other | camera | `RTMP` VOD |

**HTTP-FLV and RTMP VOD URLs.** **[code]** AIO `api.py:3632-3707`.
```
http(s)://HOST:HTTPPORT/flv?port=<rtmpPort>&app=bcs&stream=playback.bcs&channel=<ch>&type=<0 main|1 sub|2 lens2-main|3 lens2-sub>&start=<filename>&seek=<seconds>&user=U&password=P
rtmp://HOST:1935/vod/<filename with "/"→"%20">?channel=<ch>&stream=<0|1>&user=U&password=P
```

- These VOD URLs work "only with login/password method, not with token". **[code]** comment at `api.py:3664-3666`.
- RTMP VOD needs the RTMP port enabled. **[code]** `api.py:3676-3683`.
- AIO forces FLV instead of RTMP on NVRs. **[code]** `api.py:3649-3651`.
- Another FLV form exists: `stream=recordchannel<ch>_<0|1>.bcs&starttime=<unix>`. **[code]** `OSS/verheesj-reolink-api/src/stream.ts:255-265`. That library is unverified, and its `PlaybackStart/Stop/Seek` commands (`src/playback.ts:74-183`) look speculative. **[inf]**

### 1.7 Snap

```
GET /cgi-bin/api.cgi?cmd=Snap&channel=0&rs=<random>&token=T          -> image/jpeg
```

- **Request.** **[doc]** GUIDE 13091-13133. AIO adds the undocumented parameters `snapType=main|sub`, `width`/`height` for sub, and `iLogicChannel` for the second lens. **[code]** `api.py:3361-3383`.
- **Fallback.** On error AIO retries the snapshot over Baichuan. **[code]** `api.py:3385-3399`.

### 1.8 PTZ, zoom and focus

**PtzCtrl**

```json
[{"cmd":"PtzCtrl","action":0,"param":{"channel":0,"op":"ZoomInc","speed":32}}]
[{"cmd":"PtzCtrl","action":0,"param":{"channel":0,"op":"Stop"}}]
[{"cmd":"PtzCtrl","action":0,"param":{"channel":0,"op":"ToPos","id":1,"speed":32}}]
```

- **Request and response.** The response is `{"rspCode":200}`.
- **`op` values.** Stop, Left, Right, Up, Down, LeftUp, LeftDown, RightUp, RightDown, IrisDec, IrisInc, ZoomDec, ZoomInc, FocusDec, FocusInc, Auto, StartPatrol, StopPatrol, ToPos. **[doc]** GUIDE 14958-15100.
- **Zoom direction (conflicting labels).** The guide says "ZoomDec: Zoom in" and "ZoomInc: Zoom out". AIO and reolinkapipy treat **ZoomInc = zoom in**. **[code]** AIO `enums.py:143-157`; `OSS/reolinkapipy/reolinkapi/mixins/zoom.py:44-56`. Verify the direction on the device. **[inf]**
- **Continuous moves.** A continuous move runs until `"op":"Stop"` is sent. **[code]** reolinkapipy `zoom.py` `start_zooming_in`/`stop_zooming`.

**GetZoomFocus**

- Request: `[{"cmd":"GetZoomFocus","action":0,"param":{"channel":0}}]`.
- Response: `{"ZoomFocus":{"channel":0,"focus":{"pos":23},"zoom":{"pos":0}}}`. **[doc]** GUIDE 15838-15905.
- With `action:1` the response also carries `range.ZoomFocus.{zoom,focus}.pos.{min,max}`. AIO reads it that way. **[code]** `api.py:2538, 4301-4310`.

**StartZoomFocus** (absolute position)

- Request: `[{"cmd":"StartZoomFocus","action":0,"param":{"ZoomFocus":{"channel":0,"op":"ZoomPos"|"FocusPos","pos":6}}}]`. **[doc]** GUIDE 15916-15983; **[code]** AIO `api.py:4531-4605`.
- AIO's documented ranges are zoom 0..33 and focus 0..223, but the true range comes from GetZoomFocus.

**Other PTZ-related commands**

- `Set3DPos` (area-zoom) **[code]** AIO `api.py:4620-4692`.
- `GetAutoFocus` / `SetAutoFocus{"AutoFocus":{"channel","disable"}}` **[code]** AIO `api.py:4563-4571`.

### 1.9 Debug aid

The web UI prints its own JSON requests at `https://<ip>?debug=1` in the browser console. **[doc]** GUIDE 1044-1048. This is useful for reverse-engineering per-firmware commands on owned devices.

---

## 2. Live stream URLs, ports, and defaults

| Protocol | URL (channel index) | Default port | Codecs |
|---|---|---|---|
| RTSP | `rtsp://U:P@HOST:554/Preview_{NN}_{main\|sub}` (NN = channel+1, 2 digits). Legacy: `h264Preview_NN_main`, `h265Preview_NN_main`, `h264Preview_NN_sub`; `rtsp://U:P@HOST:554/` alone = main | 554 | H.264 + H.265 |
| RTMP | `rtmp://HOST:1935/bcs/channel{N}_{main\|sub\|ext}.bcs?channel={N}&stream={0 main/ext\|1 sub}&user=U&password=P` (N = channel, 0-based); a `token=` variant exists | 1935 | H.264 only |
| HTTP-FLV | `http(s)://HOST/flv?port=1935&app=bcs&stream=channel{N}_{main\|sub\|ext}.bcs&user=U&password=P` | HTTP/HTTPS port; the RTMP port goes in the query | H.264 only |

- **URL sources.** **[doc]** GUIDE 947-1031; **[code]** AIO `api.py:3412-3452, 3512-3606`; go2rtc `internal/streams/README.md:96-109`; reolink-cli `skills/reolink-cli/references/media.md:68-74`.
- **Extra stream names.**
  - `ext` (the middle "balanced" stream) is RTMP/FLV-only on cameras, plus RTSP on most NVRs. **[doc]** reolink-cli `media.md:74`.
  - TrackMix-style cameras expose `Preview_01_autotrack` and second-lens streams `Preview_02_*`. **[code]** AIO `api.py:3546-3551`; Scrypted `main.ts:905-930`.
- **H.265 main streams need RTSP.** On cameras whose main stream is H.265 (4K), RTMP/FLV main does not work. **[doc]** GUIDE 948-950, 987-988, 1011-1012; HA integration docs ("RTSP supports 4K streams (h265) while RTMP and FLV do not", https://www.home-assistant.io/integrations/reolink/); **[code]** Scrypted `main.ts:882-905, 961-968`.
- **Sub stream is H.264.** The sub ("fluent") stream is always H.264. **[doc]** HA integration docs.
- **Port defaults (per the guide).** HTTP 80 off, HTTPS 443 on, RTSP 554 and RTMP 1935 "closed by default", ONVIF 8000, "media" (Baichuan) 9000. **[doc]** GUIDE 357-359, 953-955, 983-985, 8289-8299.
- **Port defaults (field evidence).** Some models have no toggle and ship with the ports on. **[doc]** Reolink support, "Live View via VLC", https://support.reolink.com/hc/en-us/articles/360007010473. AIO assumes `rtspEnable`/`rtmpEnable` default to 1 when the key is absent. **[code]** `api.py:3970-3981`.
  - Defaults per firmware are not consistent. Read `GetNetPort` and set it with `SetNetPort`. **[inf]**
  - When HTTP(S) itself is off, AIO opens the HTTPS, RTSP and ONVIF ports *over Baichuan* (port 9000), then retries the HTTP login. **[code]** `api.py:1395-1520`.
- **NVR quirks.**
  - 4K cameras on NVR hardware H3MB16, H3MB02 and H3MB17 deliver only the fluent (sub) stream over RTSP. **[doc]** Reolink support, "Which Reolink Products Support CGI/RTSP/ONVIF", https://support.reolink.com/hc/en-us/articles/900000617826
  - Some NVRs send SDP with "\n\r" line endings or without `sprop-parameter-sets`. Media3 1.11 rejects those. **[code]** `OSS/nvr-view/app/src/main/java/io/github/codemastervy/nvrview/player/SdpFixer.kt:7-19` (rewrites the SDP), `StreamManager.kt:240-248`.
- **RTSP quality.** "Some camera models have a very awful, unusable [RTSP] stream implementation". **[doc]** go2rtc `internal/rtsp/README.md:30`, `README.md:555`. reostream measured 147/178 corrupted RTSP segments against 0/184 over Baichuan on a Duo 3. **[doc]** https://github.com/VoltTech21/reostream README.
- **FLV quirks.** Reolink FLV has an empty audio/video flag and no stereo key, and sends the audio header after the video keyframe. Demuxers must tolerate this. **[code]** go2rtc `pkg/flv/producer.go:167-170`.

---

## 3. Device classes: HTTP API vs Baichuan only

| Class | HTTP API / RTSP / RTMP | Evidence |
|---|---|---|
| PoE and plug-in Wi-Fi cameras (RLC, Duo, TrackMix wired, E1 Pro, E1 Outdoor, Lumus Pro, D340P/D340W doorbells) | Yes, standalone | **[doc]** Reolink support 900000617826 |
| Battery cameras (Argus, Altas, Battery Doorbell D340B) | No HTTP API standalone; reachable through a Home Hub or NVR. Battery Doorbell 2nd Gen: RTSP/ONVIF in wired-power mode only, no CGI | **[doc]** same article; HA docs; **[code]** AIO `api.py:1460-1465` (error text "does not have a HTTPs API, a Reolink Home Hub or NVR is required"), `api.py:3530-3531` (no RTSP for battery unless wired power) |
| E1, E320/E321, Lumus E430 (IPC_325C7), NVR-kit cameras | Only through a Hub or NVR | **[doc]** support article |
| 4G/LTE (Go, TrackMix LTE) | Not supported at all | **[doc]** support article; HA docs |
| NVR, Home Hub, Home Hub Pro | HTTP API, RTSP and ONVIF **for connected cameras**, addressed by channel | **[doc]** support article |

- **How AIO decides "Baichuan only".** It reads the Baichuan ability `netPort`: `baichuan_only = (netPort & 0x3F) <= 1`. Bit 0x40 means UDP+TCP. **[code]** `baichuan/baichuan.py:2107-2111`.
  - It sets `is_battery = !is_nvr && battery ability > 0`. **[code]** `baichuan.py:2125`.
  - Battery cameras connected directly use UDP and must have all UDP ports open. **[doc]** HA docs.
  - Baichuan-only playback in HA is still in progress. **[doc]** reolink_aio issue #249.
- **Channels on NVRs and Hubs.**
  - HTTP `param.channel` is 0-based.
  - RTSP `Preview_NN` is **1-based**, 2 digits: `Preview_03_main` is the third channel.
  - RTMP/FLV `channelN` is **0-based**.
  - Snap uses `channel=N`, 0-based.
  - Search, NvrDownload and GetZoomFocus all take the channel; PtzCtrl uses `param.channel`.
  - Sources: **[doc]** GUIDE 975-980, 1000-1008, 1024-1031; **[code]** AIO `api.py:3544`.
  - NVR file names are `fragment_*` and must be prepared with NvrDownload. Hub files are under `/mnt/sd[a-b]/<UID>-<name>/Mp4Record/…` and can be `.vref`. **[code]** AIO `typings.py:455-460`; issue #214.
- **Official CLI.** Reolink's own `reolink-cli` talks to every device class via `host:9000` (Baichuan "cmd" numbers), not via the HTTP API. **[doc]** `OSS/reolink-cli/skills/reolink-cli/references/setup.md:163-188`, `recording.md:7-10`. Its source is not published: binaries are under a proprietary EULA; only the skills and docs are Apache-2.0. **[doc]** `OSS/reolink-cli/README.md:27-31`.

---

## 4. Open-source projects

"Last" is the date of the most recent commit or push.

| Project | Language / license | Last | Live | List SD recordings | Play recordings | Download | Zoom/focus | Notes |
|---|---|---|---|---|---|---|---|---|
| **starkillerOG/reolink_aio** | Python, **MIT** | 2026-12-20 | URL builder: RTSP, RTMP, FLV (`api.py:3412-3630`) | Baichuan cmd 14/15, falling back to HTTP Search (`api.py:5879-6026`) | HTTP: `get_vod_source` (FLV, RTMP, Playback, Download). Baichuan: `stream_mp4` / `stream_hls` via cmd 143/144 plus ffmpeg (`baichuan.py:4880-4940`) | HTTP `download_vod` (`api.py:3762-3793`), Baichuan `download_mp4` | StartZoomFocus, PtzCtrl, Set3DPos (`api.py:4522-4762`) | **The reference implementation.** Many firmware quirks are recorded as comments |
| **HA `reolink` integration** | Python, **Apache-2.0** | 2026-12-21 | via HA stream | media_source tree: camera → resolution → day → files (`media_source.py:92-140`) | **Since 2026.12:** Baichuan download remuxed to fMP4/HLS in a temp dir, served by a token proxy (`hls.py:52-78`, `views.py:50-82`). **Before:** an HTTP proxy for Playback/Download (HA-OLD `views.py:38-198`) | indirectly | number entities | PR #192887 explains why HTTP VOD was dropped |
| **koush/scrypted plugins/reolink** | TypeScript, Apache (`package.json:6`; root LICENSE.md: per project) | 2026-12-19 | RTSP and RTMP chosen per `live`/`mainEncType` (`main.ts:869-968`) | – | – | – | PtzCtrl (`src/reolink-api.ts:463-512`) | Login strategy in `probe.ts:57-123` |
| **AlexxIT/go2rtc** | Go, **MIT** | 2026-12-17 | RTSP, RTMP and FLV clients tolerate Reolink quirks | – | – | – | – | Baichuan exists only as out-of-tree PRs (#2413, #2263) run through an `exec:` sub-binary (`website/blog/2026/12/v1.11.0.md:223,242`) |
| **ReolinkCameraAPI/reolinkapipy** | Python, **GPL-3.0** | 2025-06-19 | RTSP via OpenCV | `get_motion_files` (Search) | – | `get_file` (Playback or Download), `get_playback_files` (NvrDownload) | PtzCtrl, StartZoomFocus (`mixins/zoom.py`) | Stale; copyleft |
| **mosleyit/reolink_api_wrapper** | Go, **MIT** | 2025-10-28 | URL builders | Search | – | Download | yes | Useful mainly for the OpenAPI spec and the v8 guide text (`docs/`) |
| **verheesj/reolink-api** | TypeScript, **MIT** | 2025-11-24 | URL builders (`src/stream.ts`) | Search (`src/record.ts:82`) | FLV `recordchannel` URL | `Download` sent as JSON — probably wrong (`record.ts:143-147`) | StartZoomFocus | Low confidence |
| **QuantumEntangledAndy/neolink** | Rust, **AGPL-3.0** | 2025-01-30 | Baichuan → RTSP bridge | – | – | – | PTZ and zoom via MQTT | Battery cameras over UDP |
| **DrieWielRr/Reocom** | Java/Kotlin Android app, **Apache-2.0** | 2026-12-12 | **Native Android Baichuan client** (`…/baichuan/BaichuanClient.java:18-22`) plus its own RTSP client (`media/RtspSession.java`) | – | – | – | – | Doorbell intercom only; the best Apache-licensed Java Baichuan code found |
| **codemastervy/nvr-view** | Kotlin Android TV, **no license** | 2026-12-11 | Media3 1.11.1 RTSP plus SDP fixer for Reolink | – | – | – | digital zoom | Explicitly "doesn't do playback" (README). Read it for knowledge only; do not copy |
| **bahaa-kallas/reolink-tv** | Kotlin, **no license** | 2026-08-29 | Media3 RTSP `h264Preview_01_sub` (`adapters/video-android/…/RtspStreams.kt:10`) | – | – | – | – | UDP discovery on ports 2000/3000 |
| **TodesengelX/reolink-native-linux** | C++/Qt6, **MIT** | 2026-12-05 | Baichuan | yes | synced playback (Baichuan) | ? | yes | Not cloned (README only). Relevant to task B |
| **tombueng/leolink** | C++/Qt6/libmpv, license "Other" | 2026-12-13 | RTSP, FLV, Baichuan | yes | yes | yes | PtzCtrl | README only; license unclear |
| **mfncl9991/reolink-hub-playback-bridge** | Python + JS (HA custom), **MIT** | 2026-08-21 | FLV via mpegts.js | mirrors HA | HTTP `Playback` (FLV) plus `seek=` | – | PTZ | Source of the Hub throttling and FLV findings |
| **codextde/opencctv** | TypeScript server + Expo/React Native app, **MIT** | 2026-11-03 | via the server (go2rtc) | server-side only | server timeline | – | – | Needs a server, so it does not fit the "no server" requirement |
| **reolink/reolink-cli** (official) | binary only (EULA); docs Apache-2.0 | 2026-12-21 | URLs, preview | `vod search` | – | `vod download` | `ptz zoom/focus` | Uses Baichuan on port 9000; docs only |

I found no open-source Flutter app for Reolink. The only Dart hit was a macOS RTSP viewer (`Dev-Miftah/home-cams`).

---

## 5. Recommendation for a native Android app (Kotlin + Media3)

### 5.1 Architecture

1. **Control plane: a Kotlin HTTP API client (OkHttp + kotlinx.serialization).**
   - Port its behaviour from **reolink_aio**, which is MIT: write a clean Kotlin re-implementation with attribution.
   - Handle login, renewal and logout exactly as described in §1.2.
   - Discover devices with GetDevInfo, GetAbility, GetChannelstatus and GetNetPort.
   - Implement Search, Snap, PtzCtrl, GetZoomFocus/StartZoomFocus and SetNetPort.
   - Use a per-host self-signed-certificate trust store.
2. **Live view: Media3 ExoPlayer with `media3-exoplayer-rtsp`.**
   - The protocol is RTSP. Use the sub stream in grids and the main stream full-screen.
   - Media3's RTSP reader factory supports H.264 and **H.265** (Opus/PCMA/AAC audio too), per `RtpPayloadFormat.isFormatSupported` in androidx/media (https://github.com/androidx/media, `libraries/exoplayer_rtsp/.../reader/RtpH265Reader.java`). The public doc page still lists only H264/AAC/AC3 (https://developer.android.com/media/media3/exoplayer/rtsp). **[code]/[doc]**
   - Media3 requires SPS/PPS in the SDP, so budget for an SDP-rewrite shim like nvr-view's. Reimplement it rather than copying it: nvr-view has no license.
   - Use `setForceUseRtpTcp(true)` over the VPN. **[inf]**
   - For H.264-only cameras, HTTP-FLV is an option because Media3 plays progressive FLV, but **FLV is not seekable** in Media3. **[doc]** https://developer.android.com/media/media3/exoplayer/supported-formats
   - RTMP needs `media3-datasource-rtmp`, which depends on LibRtmp-Client-for-Android with a separate license. **[doc]** androidx/media `libraries/datasource_rtmp/README.md`.
3. **Recordings.**
   - **Listing:** HTTP `Search` (with `onlyStatus=1` for the calendar).
   - **Playback and download, first path:** HTTP `Download`, or `Playback` when it answers with MP4. Stream to a local file, and play the growing file or a fully downloaded MP4 with ExoPlayer. If Range works on the device, use progressive HTTP playback with seeking.
   - **When the device returns FLV:** remux FLV to MP4 on the phone with Media3 Transformer/muxer, or play the FLV without seeking. **[inf]**
   - **Fallback, and the only path on Hubs, battery cameras and buggy firmware:** the Baichuan file search (cmd 14/15) and download (cmd 143/144), the path upstream HA switched to in 2026.12 (`baichuan.py:4800-4940`). This belongs to task B. Reocom (Apache-2.0) already has a Java Baichuan login and crypto stack to start from.
4. **Zoom and focus.** StartZoomFocus gives absolute positions with ranges from `GetZoomFocus action:1`. PtzCtrl ZoomInc/ZoomDec/FocusInc/FocusDec plus Stop gives press-and-hold control.

### 5.2 License compatibility

| Source | License | How to use it |
|---|---|---|
| reolink_aio | MIT | Port freely, keep the copyright notice |
| HA core | Apache-2.0 | Port with NOTICE |
| Scrypted reolink plugin | Apache | Port with NOTICE |
| go2rtc | MIT | Port with notice |
| Reocom | Apache-2.0 | Port with NOTICE |
| Media3 | Apache-2.0 | Use as a dependency |
| reolinkapipy | GPL-3.0 | Do not copy; read only |
| neolink | AGPL-3.0 | Do not copy; read only |
| nvr-view, reolink-tv | no license (all rights reserved) | Read only |
| leolink | license unclear | Read only |

- **libVLC** is LGPLv2.1+ (`videolan/vlc/README.md:20-26`, `COPYING.LIB`), and the VLC-Android app is GPL-2.0. LGPL allows linking from an app under another license, but the prebuilt AAR bundles many contrib libraries, so audit them. **[inf]** Choose libVLC only if Media3 cannot handle a camera's RTSP or FLV.

---

## 6. Open questions

1. **Exact models and firmware** of the user's devices. This decides HTTP vs Baichuan per device; read each one's `GetDevInfo` and `GetNetPort`.
2. **Range support** on `Download`/`Playback` for each owned model, and whether `Playback` returns MP4 or FLV on each.
3. **Session limit per device.** The GUIDE gives no number. Decide between short sessions and tokens after testing.
4. **Search time zone.** Search uses camera-local time, and AIO converts it with `GetTime` (`api.py:625-632`, `typings.py:389-411`). Confirm DST handling (`_DST` file names).
5. **Zoom direction.** Does `ZoomInc` mean zoom in on the owned cameras? The GUIDE text contradicts the client libraries.
6. **The undocumented FLV VOD `seek=` parameter.** Confirm its unit (seconds) and its behaviour on cameras as opposed to Hubs.
7. **HEVC hardware decode** on the target phone for 4K main streams. Device-dependent; Media3 relies on MediaCodec.
