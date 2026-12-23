# Official app: cloud endpoints

Cloud, CDN and analytics endpoints used by the official Reolink app 4.65.4 (Android). The new app is LAN-only
and needs none of them; this list helps to recognise and block this traffic in captures. Each section covers one
layer of the app.

## React Native layer

Source: the RN bundle `.ai_local/tmp/apk/unz/base/assets/index.android.bundle` of app 4.65.4, split per Metro
module into `.ai_local/tmp/agent-rn/mods/` (scratch). Full call list: `.ai_local/tmp/agent-rn/http2.tsv`.
Context: `docs/official-app/react-native-layer.md`. None of these endpoints is needed for a LAN-only app.

### Hosts and base-URL types

The JS HTTP client (`RNFetch`, modules 5957 and 6004) prefixes each path with a base URL chosen by
`baseUrlType`. Values per environment: module 6141 (prod), 6096 (dev), 6142 (review/staging). [confirmed]

| baseUrlType | Prod (Reolink app) | Prod when product is "Reolink VMS" | Dev / review |
|---|---|---|---|
| `DEFAULT_API` | `https://apis.reolink.com` | `https://orgs-apis.reolink.com` | `apis.reolink.dev` / `apis.reolink.review` (VMS: `orgs-apis.*`) |
| `PUSH` | `https://pushx.reolink.com` | `https://apis.reolink.com` | `push.reolink.dev` / `push.reolink.review` |
| `BATTERY_OLD` | `https://api.reolink.com/v1.0` | same | `api.reolink.dev/v1.0` |
| `FIRMWARE` | `https://apis.reolink.com/v1.0` | same | `apis.reolink.dev/v1.0` |
| `REOLINK_API` | `https://apis.reolink.com` | same | `apis.reolink.dev` / `apis.reolink.review` |
| `ACCOUNT_CENTER_ORIGIN` | `https://my.reolink.com` | same | `my.reolink.dev` / `my.reolink.review` |
| `CLOUD_ORIGIN` | `https://cloud.reolink.com/` | same | `cloud.reolink.dev/` / `cloud.reolink.review/` |
| `OFFICIAL` | `https://reolink.com` | same | `reolink.dev` / `reolink.review` |
| `CDN_URL`, `CDN_ORIGIN` | `https://home-cdn.reolink.us` | same | dev `CDN_URL` = `apis.reolink.dev` |

Native names for some types (module 6094 `NativeApiMap`): `DEFAULT_API` = `URL_ACCOUNT_API`, `PUSH` = `URL_PUSH`,
`ACCOUNT_CENTER_ORIGIN` = `URL_MY_ACCTOUNT` (sic), `CLOUD_ORIGIN` = `URL_CLOUD`. [confirmed]

Headers: `Content-Type: application/json;charset=utf-8` by default, `User-Agent` from native
`NativeInterfaceModule.getRequestUserAgent()`, user token unless `withUserToken:false`; token refresh and retry on
expiry (module 6004). Push-client calls send `Authorization` from `getTokenByPushClientId` (module 7104). Challenge
headers seen: `X-Api-Challenge-Accept`, `X-Api-Challenge-Downgrade-Ticket`, `X-Verify-Id`, `X-Verify-Code`,
`X-Verify-Scenario`. [confirmed]

### API paths called from JS

Base is `DEFAULT_API` unless the row says otherwise. Where no `baseUrlType` was found next to the call, the
default is assumed. [inferred for those rows]

| Area | Method and path | Module |
|---|---|---|
| Account / OAuth | `POST /v1.0/oauth2/token/`, `DELETE /v1.0/oauth2/token`, `POST /v1.0/oauth2/authorization/`, `GET /v1.0/oauth2/authorization/details/?...`, `GET /v1.0/oauth2/third/{x}`, `GET /v1.0/users/@me/profile/`, `POST /v2/users`, `PUT /v2/user/email`, `PUT /v2/user/password` | 7733-7736, 7111, 8732, 9323 |
| MFA | `GET /v2/auth/mfa/methods`, `POST /v2/auth/mfa/codes`, `POST /v2/auth/mfa/sessions` | 7635 |
| App settings | `GET/PATCH /v2/app/preferences`, `POST /v2/app/cloud-display`, `GET /v2/app/virtual-assets/list`, `POST /v2/app/form-submits`, `POST /v2/app/diagnosis`, `POST /v2/upload/diagnosis`, `PUT /v2/client/config` | 12473, 7046, 8268, 7199, 6625, 7108, 7107 |
| Devices (cloud records) | `GET /v2/devices/`, `DELETE /v2/devices/{uid}`, `GET /v1.0/devices/{x}`, `GET /v2/devices/profile`, `GET /v2/devices/states`, `GET/PUT /v2/devices/online-config`, `GET/PATCH /v2/devices/settings`, `GET /v2/devices/battery`, `GET /v2/devices/battery/usage-summary`, `POST /v2/devices/activation-sessions`, `POST /v2/devices/activation-code-bind`, `GET /v2/videos/usage` | 7938, 8268, 7045, 7058, 8264, 7212, 7098, 13102, 12988, 7108 |
| Firmware | `GET /v1.0/devices/roms/latests/`, `GET /v2/device-ota/devices/roms/latests` | 7219 |
| Sharing | `/v2/devices/shares/invitations` (GET, POST, PUT), `.../invitations/process`, `.../invitations/cancellations`, `/v2/devices/shares/relationships` (GET, PUT, DELETE), `/v2/devices/shares/history` (GET), `.../history/deletion` | 7061-7064 |
| SIM / 4G | `POST /v2/devices/sim-cards/items/list-query`, `GET /v2/devices/sim-cards/data/usage`, `GET /v2/devices/stats/sim-card-traffic` | 7696 |
| Cloud storage plans | `GET /v2/cloud/products`, `GET/POST /v2/cloud/subscriptions`, `GET/PATCH /v2/cloud/subscriptions/devices`, `.../devices/associate`, `.../devices/unassociate`, `PATCH .../devices/retention-days`, `GET /v2/cloud/plans/{id}`, `POST /v2/cloud/device/x-plan/eligibility`, `GET /v1.0/storage/availabilities`, `POST /v2/cloud/devices/items/query`, `POST /v2/cloud/devices/items/list-query` | 7046, 7937, 7060, 12472, 13108 |
| Cloud events and AI search | `POST /v2/cloud/event/items/list-query/`, `POST /v2/cloud/ai/video/query`, `GET /v2/cloud/ai/search/recommendation`, `POST /v2/cloud/ai/feedback`, `GET /v2/cloud/gallery/devices/`, `GET /v2/cloud/gallery/alarm-types/` | 7214, 7938 |
| AI text features | `POST /v2/app/text-encode`, `POST /v2/vms/orgs/translation` | 7178 |
| Cloud linkage | `GET/POST /v2/cloud/linkage/rules`, `PATCH /v2/cloud/linkage/rules/{id}`, `POST /v2/cloud/linkage/rules/deletion` | 13221 |
| Push | `GET/PUT /v2/push/config/rules`, `PUT /v2/push/device/status`; base `PUSH`: `/v2/client/listening-devices/states` (GET, PUT), `/v2/client/listening-devices/config` (GET, PUT), `POST /v2/client/listening-devices/deletion`, `GET/PATCH/DELETE /devices/{x}` | 7104, 7106, 7107 |
| Message center | `POST /v2/message-center/devices/msgs/query`, `POST /v2/message-center/system/msgs/query`, `GET /v2/message-center/stats` | 12470, 12471, 12473 |
| Smart home (Alexa / Google) | `POST /v2/smarthome/auth-session`, `.../auth-session/finalization`, `GET /v2/smarthome/link-status`, `GET/PUT /v2/smarthome/device-features`, `POST /v2/smarthome/unlinking` | 9323 |
| Video donation (opt-in clip upload) | `POST /v2/app/review/media-samples/upload-sessions`, `PUT /v2/app/review/media-samples`; the clip itself is a `PUT` with `Content-Type: video/mp4` to a URL from the session (module 7726 `uploadVideoFile`). The clip is cut from the camera with JSON command `download/startDownloadByTime`. | 7707, 7726 |
| Shop / warranty (base `REOLINK_API`) | `GET /v2/shop/app/product/warranties`, `POST /v2/shop/app/warranties/preview`, `POST /v2/shop/product/warranties` | 6630 |
| Website (base `OFFICIAL`) | `POST /wp-json/reo-v2/subscriptions/` | 7733 |
| Static JSON | `GET /wp-content/assets/app/variable-status/Event.json` (base not checked) | 7111, 7734 |

### CDN and static URLs (no API)

| URL prefix | Use | Module |
|---|---|---|
| `https://cdn.reolink.com/wp-content/assets/app/message-template/{lang}.json` | Message templates | 12470 |
| `https://cdn.reolink.com/wp-content/assets/app` | `CDN_BASE_URL` | 6094 |
| `https://home-cdn.reolink.us/wp-content/assets/app/model-images/` | Device pictures | 6094, 7047 |
| `https://home-cdn.reolink.us/wp-content/assets/app/variable-status/scanhelp.html?...` | Help pages | 12636, 12718 |
| `https://reolink-storage.s3.us-east-1.amazonaws.com/website/uploads/assets/app/Video/Function/...mp4` | Tutorial videos | 9783 |
| `https://support.reolink.com/...`, `https://support-d.reolink.com/...`, `https://m.reolink.com/...` | Help articles | many |

Cloud clip download (module 7726 `downloadCloudVideoFile`): a signed download URL from the cloud API, with optional
SSE-C headers `X-Amz-Server-Side-Encryption-Customer-Key`, `-Key-Md5`, `-Algorithm`, or Azure
`x-ms-encryption-key`, `-key-sha256`, `-algorithm`, and `X-Access-Key`. [confirmed]

### Analytics and feature flags

- Analytics: no JS analytics SDK in app code. Events go to native `NativeLib.trackEvent(type, id, pageId + "_rn",
  json, uploadNow)` and `submitTrackEventLogs(json)` (modules 1370, 1420). The upload endpoint is native.
  [confirmed for JS; endpoint open]
- Feature flags: native `NativeLib.getStartUpFeatures()` returns JSON (module 1358). Keys (module 7407):
  `icons_above_device_list`, `sim_card_service`, `smart_home_device_model_white_list`, `text_encoder`,
  `banner_above`, `product_warranty_text`, `product_service_text`, `battery_last_24_hours`,
  `app_rn_switch_control` (+ `_gray_release`), `remote_config_strategy`, `app_rn_device_add_switch_control`
  (+ `_gray_release`). [confirmed]
- Remote UI config: `remote_config_strategy.bundles.v1.downloadUrl` (+ `updatedAt`) is downloaded with plain
  `fetch` and defines the settings layout ("slot schema", modules 7423, 7425, 7798). The host comes from the
  feature-flag response. [confirmed; host open]

## Java layer

Source: jadx output `.ai_local/tmp/apk/jadx/sources/` (alias `J/`) and `.ai_local/tmp/apk/jadx/resources/` of app 4.65.4.
Sweep: every `http(s)://` literal and every quoted `"*.com|net|us|cn|io|dev|review"` string in `J/com/android`,
`J/com/reolink`, `J/com/bc`, `J/com/rnclient`, `J/com/manager`, `J/com/mcu`, plus base-URL constants. Lists:
`.ai_local/tmp/agent-java/urls-app.txt`, `hosts-all.txt` (scratch). Context: `docs/official-app/java-layer.md`.
**None of these is needed to add a device by IP, view live, search, play back or download from a camera on the LAN.**

### Base URLs (production) [confirmed]

Defined in `J/com/bc/library/api/BaseUrl.java` and `J/com/bc/library/base/AppConfig.java` (per environment
PRODUCTION / TEST = `*.reolink.review` / DEVELOPMENT = `*.reolink.dev`; production builds always use PRODUCTION).

| Host | Constant / class | Purpose | Cloud account only? |
|---|---|---|---|
| `https://apis.reolink.com` | `BaseUrl.URL_ACCOUNT_API`, `AppConfig.urlAccountApi`, `BaseRequest.URL_ACCOUNT_API` | Main REST API: OAuth (`/v1.0/oauth2/token/`), profile, devices, cloud plans, push clients, firmware check, device profile, start-up config, warranty, geo labels, panorama | Mostly yes. **Also called without login**: `/v2/app/startup` (`global/startup/StartUpRequest`), `/v2/devices/profile` (`devicemanager/DeviceProfileManager`), `/v2/user/contracts/editions` (`component/privacy/GetContractInNotLogin`), `/v1.0/devices/roms/latests` (`URLRequest/EmergencyUpdateBoard/GetLatestRomRequest`, `reolink/init/ui/InitDeviceViewModel`), `/v2/device-ota/devices/roms/latests`, `/v2/app-review/survey-judgment` [confirmed: class names; inferred: which run without a token] |
| `https://apis.reolink.com/v2/devices/access-authorization/` | `account/cloud/cloudService/request/DeviceListRepository.openDevice` | Login token for **cloud-bound** devices, handed to the SDK with `BCSDK_DeviceSetLoginCache(h, "v3", token)` | Yes |
| `https://apis.reolink.com/v2/devices/{uid}/server-binding` | `devicemanager/GetServerListRequest` | Server binding per UID (with user token) | Yes |
| `https://pushx.reolink.com` | `BaseUrl.URL_PUSH`, `AppConfig.urlPush` | Push client registration (`/v2/client/token`, `/v2/client/config`, `/v2/client/listening-devices…`; `J/com/reolink/push/PushInterfaceService`) | Push only |
| `push.reolink.com` **UDP 9504** | `info/ProductRelatedInfo.UDP_PUSH_SERVER`, `devicemanager/Device.UDPRemovePushFromServer()` | Legacy push cancel: XML `<pms>…<action>cancel</action>…` packet, encoded by `JniAPI.nativeEncodeUDPPacket` | Push only |
| `https://api.reolink.com/v1.0` | `AppConfig.urlBatteryOld` | Old battery-camera API | Battery cameras |
| `https://cloud.reolink.com/` | `AppConfig.urlCloud`, `BaseUrl.URL_CLOUD` | Cloud web pages | Yes |
| `https://my.reolink.com/` | `AppConfig.urlMyAccount`, `explore/ExploreFragment` | Account centre web | Yes |
| `https://m.reolink.com` | `ProductRelatedInfo.URL_WEB`, `AppConfig.urlWeb` | Mobile web: terms, privacy, help, deals, offline-help pages | No (web views) |
| `https://reolink.com`, `https://www.reolink.com/wp-json/reo-v2` | `AppConfig.urlWebNew`, `urlWp` | Website, WordPress API (subscriptions/news) | No |
| `https://telemetric-apis.reolink.com` → `/v1/telemetric/app/events` | `J/com/reolink/event/EventRepository.getEventUrl()` | **App telemetry** (`BCEvent`), enabled when `BuildConfig.SUPPORT_USER_TRACK` and the user agreed to "join improvement" (`GlobalApplication.isCurrentClientSupportTrack`). Test builds use `telemetrics.reolink.dev` or an internal RFC 1918 address (redacted). | No (opt-in) |
| `https://home-cdn.reolink.us/wp-content/…` | `ProductRelatedInfo.ASSETS_URL`, `MODEL_IMAGES_URL`, `global/feedback/SurveyConfigRequest.URL` | Model pictures, tutorial assets, survey config JSON | No |
| `https://cdn.reolink.com/wp-content/assets/app/` | `ProductRelatedInfo.APP_VIDEO_RESOURCE_URL`, `MODEL_VIDEOS_URL` | Tutorial videos | No |
| `https://reolink-storage.s3(.us-east-1).amazonaws.com/website/uploads/…` | `ProductRelatedInfo.MODEL_IMGAGES_S3_URL`, `SurveyConfigRequest.TEST_URL` | Model pictures, survey config (fallback/test) | No |
| `https://support.reolink.com/hc/…`, `https://support-d.reolink.com/hc/…` | `ProductRelatedInfo.*_URL` (about 40) | Help articles in a web view | No |
| `https://reolink.club/APP-*`, `https://community.reolink.com/`, `fb://…` | `ProductRelatedInfo.FOLLOW_US_*` | Social links | No |
| `https://store.reolink.com`, `https://reolink.com/warranty-and-return/` | `ProductRelatedInfo` | Shop / warranty | No |
| `r1.reolink.review`, `reolink.com` | `login/UlinkPlayerLauncher` | Deep-link host check (`ulink`), not a request | — |
| `http://www.baidu.com` | `J/com/bc/library/util/NetworkUtil.url` | Connectivity probe in `NetworkUtil.connectionNetwork()`; no caller of that method found | — |
| `https://fiber.google.com/speedtest/` | `remoteConfig/wifi/WifiSpeedTestFragment` | Speed-test web page | No |
| `smtp.qq.com`, `smtp.163.com`, `smtp.126.com`, `smtp.mail.me.com`, `smtp.zoho.com`, `live.com` | `bean/device/BC_EMAIL_CFG_BEAN`, `remoteConfig/email/RemoteEmailSettingFragment` | Presets written **into the camera's** e-mail alert config; the phone does not connect | — |
| Internal test lab `http://<RFC 1918 address>:9988` | `testtools/DeviceLabApi.DEFAULT_URL` | Vendor test tools only (address redacted) | — |

### Google / third-party SDKs [confirmed from manifest and packages]

| Service | Evidence | Purpose |
|---|---|---|
| Firebase Cloud Messaging, Firebase Installations, `firebaseinstallations.googleapis.com` | `AndroidManifest.xml` (`FirebaseMessagingService`, `FcmListenerService`, registrars), `GlobalApplication.lambda$onCreate$3` (token fetch, 10 tries) | Push notifications |
| Firebase data transport (CCT) | `TransportRegistrar`, `JobInfoSchedulerService` | Firebase/ML Kit internal logging |
| Firebase project config | `res/values/strings.xml`: `google_app_id`, `gcm_defaultSenderId`, `google_api_key`, `project_id`, `firebase_database_url` (`*.firebaseio.com`), `google_storage_bucket` | Values are the vendor's; not reproduced here |
| ML Kit (barcode, language id, translate) | registrars in the manifest; `firebaseremoteconfig.googleapis.com`, `dl.google.com` in `com/google/android/gms/internal/mlkit_translate` | QR scan (on-device); translation model download |
| Google Maps | `com.google.android.geo.API_KEY` meta-data, `com.android.bc.MapsActivity`, `maps/request/*` (`/v2/devices/geo/labels/`) | Device location map (cloud feature) |
| Play asset delivery, install referrer | manifest | Store plumbing |

No Firebase Analytics or Crashlytics registrar is declared in the manifest (the `com.google.firebase.analytics`
classes are present, but only as a connector). [confirmed: manifest; inferred: inactive]

### Not in the Java layer

- **P2P, relay and UID-lookup servers**: no hostname, IP or port in Java. They are in `libBCSDKWrapper.so` (see the
  native sections). Java only passes `uidPort` 2018 (mains) / 2015 (battery) in `DEVICE_LOGIN_DESC`. [confirmed]
- The RN bundle's `baseUrlType` names map to the Java constants above (`URL_ACCOUNT_API`, `URL_PUSH`,
  `URL_MY_ACCTOUNT`, `URL_CLOUD`); see the React Native section. [confirmed]

## Native layer

Source: `libBCSDKWrapper.so`, `libJniAPI.so`, `libconntest.so` (armeabi-v7a) of app 4.65.4, read statically.
String dumps with addresses: `.ai_local/tmp/agent-native/<lib>.ro.txt` (scratch). Details:
`docs/official-app/native-bcsdk.md` §4. A LAN-only client needs none of these except the camera's own TCP port.

### Host names and formats

| Name or format | Where | Used for | Tag |
|---|---|---|---|
| `p2p%d.reolink.com` | `p2p_dns_init`, `p2p_dns_mgr_init` (rodata 0x1cf5d2) | P2P query/register servers, area 0 (global), up to 16 region indices | [confirmed] |
| `p2p%d.reolink.com.cn` | `p2p_dns_init` (0x1c7dc1) | same, area 2 (China) | [confirmed] |
| `p2p%d.reolink.review` | `p2p_dns_init` (0x1bf15e) | same, area 1 (review/staging) | [confirmed] |
| `p2p1.reolink.com`, `p2p2…`, `p2p3…`, `p2p6…`, `p2p7…`, `p2p8…`, `p2p9.reolink.com` | default server-list JSON (0x1ce37d, `BCSDK_GetDefaultServerListJson`) | per-region P2P server; regions 1 NA-East, 2 EU-Germany, 3 Asia-HK, 6 Middle East, 7 EU-France, 8 EU-UK, 9 NA-West | [confirmed] |
| `apis.reolink.com` | same JSON (`cloud`, `roms_ota`) | cloud API and firmware OTA | [confirmed] |
| `pushx.reolink.com` | same JSON (`alarm_push`) | push service | [confirmed] |
| `push.reolink.com` UDP 9504 | Java `ProductRelatedInfo.UDP_PUSH_SERVER` + `Device.java`, payload encoded by libJniAPI `Encrypt_bcv1` | push registration/removal over UDP | [confirmed] |
| `127.0.0.1`, `0.0.0.0` | rodata | local binds | [confirmed] |

No literal IPv4 address of a Reolink server, no NTP host and no STUN/TURN host appears in the three libraries
(searched the rodata strings for dotted quads, `ntp`, `pool.`, `time.`, `stun`). libcurl's DNS-over-HTTPS code is
present (`%s?dns=%s`, `application/dns-message`) but no DoH server name is embedded. [confirmed for strings;
addresses received at run time from the servers above are [open]]

### Ports

| Port | Where | Meaning | Tag |
|---|---|---|---|
| TCP 9000 | `BCSDKDeviceManager::addDevice`, default when the device port is 0 | BC media/control port of the camera/NVR | [confirmed] |
| 2015 | same function, default when `uidPort` is 0 | UID / UDP port of the device (matches the BcUdp port 2015 in the OSS clients) | [confirmed default; UDP use inferred] |
| 2018 | `BCSDKDevicePolicyTransP2P::deviceOpenWithoutLogic` | port string passed to `deviceOpen` on the relay ("trans P2P") path | [confirmed]; meaning [open] |
| UDP 9504 | Java (see above) | push server | [confirmed] |

### UID prefixes (decide the P2P flavour)

`net_get_p2p_type`: `9527`, `9526`, `BLAZ` → type 2; `BCPTP`, `XCPTP` → type 1; others by length. "XC" UIDs are
converted with `BCAPI_XCUID2SongUID`. [confirmed]

### Other native-side constants (not endpoints, listed for recognition)

| Constant | Use | Tag |
|---|---|---|
| 8-byte ASCII constant built on the stack in `Encrypt_bcv1` (libJniAPI 0xcc3a–0xcc4c; value not reproduced) | XOR key of libJniAPI's "bcv1" UDP codec | [confirmed] |
| `1F 2D 3C 4B 5A 69 78 FF` | BC XOR key | [confirmed] |
