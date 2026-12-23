# Research B — Reolink "Baichuan" (BC) protocol, TCP 9000

Date: 2026-12-21. Method: passive static reading of cloned source and docs only. Nothing was built, run or installed; no device or network was contacted.

**Source root.** Every path below is relative to
\`.ai_local/tmp/oss/\`. Line numbers refer to these shallow clones:

| Short name | Repository | Commit (date) | License |
|---|---|---|---|
| \`neolink/\` | github.com/QuantumEntangledAndy/neolink (master) | 6e05e78 (2025-01-30) | AGPL-3.0-or-later (\`neolink/Cargo.toml:7\`, \`neolink/LICENSE\`) |
| \`neolink-sdcard/\` | same repo, branch \`feature/sd_card\` | 78a6401 (2023-06-09, "Begin documenting SD reading") | AGPL-3.0-or-later |
| \`neolink-33f/\` | github.com/thirtythreeforty/neolink | 186d580 (2024-04-30) | AGPL-3.0 (\`neolink-33f/LICENSE\`) |
| \`reolink_aio/\` | github.com/starkillerOG/reolink_aio | e1a67f0 (2026-12-20) | MIT (\`reolink_aio/LICENSE\`, \`setup.py:21\`) |
| \`nvrview/\` | github.com/brianmaxon/nvrview | 3161188 (2026-10-16) | MIT OR Apache-2.0 (\`nvrview/LICENSE-MIT\`, \`LICENSE-APACHE\`) |
| \`reolink-native-linux/\` | github.com/TodesengelX/reolink-native-linux | b136fa6 (2026-12-05) | MIT |
| \`neolink.net/\` | github.com/borexola/neolink.net | — | AGPL-3.0 |
| also cloned, only skimmed | reolinkproxy (Go, MIT), xannor-reolink_baichuan (MIT), swift-baichuan (Apache-2.0), ReoBridge (MIT), reostream (AGPL), bairelay (AGPL), Reoling (AGPL), reolink-aio-ts (MIT per its \`package.json:5\`), mkcfdc-reolink-baichuan (MIT) | | |

The repository list came from \`gh search repos baichuan reolink\` on 2026-12-21. There is a lot of recent activity (2026) around BC.

Claim tags: **[code]** confirmed in code. **[doc]** documented in a project's protocol notes or a vendor or third-party web page. **[inferred]** my own inference.

The single most useful source for a clean-room implementation is **\`nvrview/docs/protocol.md\`** (1487 lines, MIT/Apache). It is a written specification with a per-fact provenance tag: "observed" on hardware, "reported" from other projects, or "reported (client)" from static analysis of the official desktop client. Its own clean-room rules are in \`nvrview/docs/CLEAN-ROOM.md\`. Most of its observations come from **NVRs**, not from standalone cameras. Keep that in mind wherever this report cites it.

---

## 1. Protocol basics

### 1.1 Transport
- TCP port 9000 by default; one TCP connection is one session; the official client multiplexes every channel of an NVR over one session. [doc] \`nvrview/docs/protocol.md:24-29\`
- Battery cameras can also use a **UDP transport ("BcUdp")**. It is a reliable-UDP layer with its own magics (\`3acf872a\` connect, \`10cf872a\` data, \`20cf872a\` ACK), connect port **2015**, MTU 1350, ACK/resend windows, a CRC32 and a separate XOR key table. [code] \`reolink_aio/reolink_aio/baichuan/udp_protocol.py:40-51\`, \`reolink_aio/reolink_aio/baichuan/util.py:19-22,75-121\`; neolink \`neolink/crates/core/src/bcudp/*\`, \`neolink/dissector/udp.md\`.
- reolink_aio sends the UDP connect **unicast to host:2015** (\`udp_protocol.py:83,122,187\`). [code] So it should work over a routed VPN without broadcast. [inferred]
- reolink_aio opens TCP and UDP at the same time and keeps whichever connects first. [code] \`reolink_aio/reolink_aio/baichuan/baichuan.py:260-304\`
- Some battery firmware uses a newer "UDP_TCP V3" framing with an LCG-keystream XOR. [code] \`reolink_aio/reolink_aio/baichuan/util.py:97-104\`; it is selected by bit 0x40 of \`netPort\` in the 199 reply (\`baichuan.py:2110-2111\`).

### 1.2 Message header
All integers are little-endian except where noted. [code] [doc]

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 4 | magic \`f0 de bc 0a\` (LE u32 0x0abcdef0) | A reversed magic \`a0 cd ed 0f\` / 0x0fedcba0 is also accepted. neolink says it appears on snapshot (109) payloads; reolink_aio says the same. [code] \`neolink/crates/core/src/bc/model.rs:7-11\`, \`reolink_aio/.../baichuan/util.py:15-16\`. The neolink doc calls it device↔device (NVR↔IPC). [doc] \`neolink/dissector/protocol.md:46-50\` |
| 4 | 4 | command / message ID ("cmd_id") | |
| 8 | 4 | body length (bytes after the header: extension + payload) | |
| 12 | 4 | "encryption offset" / message number | neolink parses this as channel_id u8, stream_type u8, msg_num u16 [code] \`neolink/crates/core/src/bc/de.rs:224-255\`. reolink_aio writes ch_id u8 plus a 24-bit counter [code] \`baichuan.py:356-359\`. nvrview treats it as an opaque u32 message ID that replies echo [doc] \`nvrview/docs/protocol.md:40\`. **The XOR key offset is byte 12** (de.rs:104 uses \`header.channel_id\`; reolink_aio \`_decrypt\` reads \`data[12:13]\`, baichuan.py:571). |
| 16 | 2 | status / encryption flag | Requests: 0. Replies: an HTTP-like status (200, 300, 400, 401 …). In the login handshake it is \`0xdcXX\` (client) or \`0xddXX\` (device). [doc] \`neolink/dissector/protocol.md:98-124\` |
| 18 | 2 | message class (**big-endian** byte pair) | \`14 65\` = legacy/handshake (20-byte header), \`14 66\` = device handshake reply (20 bytes), \`14 64\` = client modern (24 bytes), \`00 00\` = device modern (24 bytes). The neolink dissector also lists \`0x6482\` "modern (file download)", 24 bytes. [doc] \`nvrview/docs/protocol.md:42-50\`, \`neolink/dissector/baichuan.lua\` (message_classes table, about lines 202-216) |
| 20 | 4 | payload offset (only for the 24-byte classes) | When non-zero, the body is that many bytes of **Extension XML** followed by the payload. When zero, the whole body is the payload. [doc] \`nvrview/docs/protocol.md:52-54\`; [code] \`reolink_aio/.../baichuan.py:360-367\` |

**Replay exception:** in command-5 (recorded play) media messages, bytes 16–19 hold a u32 \`seq\` taken from the preceding command 123, not status+class. The header is always 24 bytes. A parser that picks the header length from bytes 18–19 will misframe the stream. [doc, observed] \`nvrview/docs/protocol.md:56-72\`; [code] \`nvrview/crates/bc-protocol/src/header.rs:11-14\`.

**Body structure.** Most bodies are XML (\`<?xml …?><body>…</body>\`). Binary streams (video, snapshots, downloads) carry an Extension XML such as \`<Extension version="1.1"><binaryData>1</binaryData>[<encryptLen>N</encryptLen>][<channelId>N</channelId>]</Extension>\` followed by binary data. [doc] \`neolink/dissector/messages.md:9-19\`; [code] \`reolink_aio/.../baichuan/xmls.py:25-42\`.

### 1.3 Encryption modes
Negotiation happens in the first login message: the client puts \`0xdcXX\` in the status field and the device answers \`0xddXX\` with the chosen mode. [doc] \`neolink/dissector/protocol.md:98-117\`; [code] \`neolink/crates/core/src/bc/codex.rs:113-131\`.

| Reply byte | Mode | Detail |
|---|---|---|
| \`dd00\` | Unencrypted | Old cameras. [code] codex.rs:119 |
| \`dd01\` | **BCEncrypt** (XOR) | \`out[i] = in[i] ^ KEY[(offset + i) % 8] ^ (offset & 0xFF)\`, \`KEY = 1F 2D 3C 4B 5A 69 78 FF\`, where offset = header byte 12. The key is the same for every camera. Encrypt and decrypt are the same operation. [code] \`neolink/crates/core/src/bc/crypto.rs:10,65-74\`, \`reolink_aio/.../baichuan/util.py:18,49-72\`; [doc] \`neolink/dissector/protocol.md:64-90\`, \`nvrview/docs/protocol.md:96-98\` |
| \`dd02\` (\`dd03\` seen on an Argus 2) | **AES** (control messages only) | AES-128-**CFB128**, IV = ASCII \`0123456789abcdef\`, key = first 16 characters of the uppercase hex MD5 of \`nonce + "-" + password\`, used as ASCII bytes. **The cipher restarts from the IV for every encrypted unit.** Extension and body are separate units. [code] \`neolink/crates/core/src/bc/crypto.rs:11,50-55,75-81\` (fresh \`dec.clone()\` per call), \`reolink_aio/.../baichuan.py:541-567,832-833\`; [doc] \`neolink/dissector/protocol.md:261-290\`, \`nvrview/docs/protocol.md:124-130\`. The Argus 2 \`dd03\` sample is in \`neolink/crates/core/src/bc/de.rs:300-329\` [code] |
| \`dd12\` | **Full AES** | AES as above, and media payloads are partly encrypted too: if the extension has \`<encryptLen>N</encryptLen>\` (match the name case-insensitively, since reply 298 spells it \`EncryptLen\`), the **first N bytes** of the payload are AES-encrypted as one unit and the rest is plain. [code] \`neolink/crates/core/src/bc/codex.rs:124-126\`, \`reolink_aio/.../baichuan.py:653-656\`; [doc] \`nvrview/docs/protocol.md:131-134\` |

Notes:
- During login (cmd 1) the encryption never goes above BCEncrypt, because the nonce is not yet known. [code] \`neolink/crates/core/src/bc/codex.rs:36-47\`, \`de.rs:153-175\`
- Live view on full-AES firmware uses \`encryptLen\` 1024 on frame-start messages; continuation messages are plain. When the official client played (5) or downloaded (143), \`encryptLen\` was 1024 for keyframes, 32 for P-frames and the whole record for audio. nvrview's own client got \`encryptLen\` 0 on 143. [doc, observed] \`nvrview/docs/protocol.md:132-133\`
- **Discrepancy:** neolink's full-AES path decrypts the whole binary payload and then **keeps only the first \`encrypt_len\` bytes** (\`neolink/crates/core/src/bc/de.rs:182-191\`). reolink_aio decrypts only \`payload[0:encryptLen]\` and **appends the plain remainder** (\`baichuan.py:654-656\`). The reolink_aio and nvrview reading is newer and agrees with the observations. Follow it. [code; judgement inferred]
- Java/Kotlin: use \`Cipher.getInstance("AES/CFB/NoPadding")\`, which is CFB with 128-bit feedback. Do not use "AES/CFB8". Create a new cipher per unit. [inferred]

### 1.4 Login (nonce and MD5)
Sequence: [code] \`neolink/crates/core/src/bc_protocol/login.rs:58-137\`, \`reolink_aio/.../baichuan.py:803-835,1891-1925\`; [doc] \`nvrview/docs/protocol.md:74-98\`

1. The client sends cmd 1, class \`0x1465\` (20-byte header), status \`0xdc12\` (bytes \`12 dc\`, "AES or lower"), with an empty body. (Old clients sent a "legacy" body with MD5(user) and MD5(pass), 32 bytes each, padded; neolink no longer sends it, see the commented-out code in login.rs:51-56.)
2. The device replies with class \`0x1466\` and status \`0xddXX\`, body XOR-obfuscated: \`<Encryption version="1.1"><type>md5</type><nonce>…</nonce></Encryption>\`. [doc] \`neolink/dissector/messages.md\` (section "1: Login Legacy"). A reply containing \`<sigVer>v3</sigVer>\` marks an **"account device"** that may refuse local login. [code] \`reolink_aio/.../baichuan.py:823-830\`
3. The client sends cmd 1, class \`0x1464\`, XOR-obfuscated body:
   \`<LoginUser version="1.1"><userName>H(user+nonce)</userName><password>H(pass+nonce)</password><userVer>1</userVer></LoginUser><LoginNet version="1.1"><type>LAN</type><udpPort>0</udpPort></LoginNet>\`. [code] \`reolink_aio/.../baichuan/xmls.py:3-15\`
   **H(s) = uppercase hex MD5 of s, truncated to 31 characters** (sic). [code] \`neolink/crates/core/src/bc_protocol.rs:452-469\` (test expects \`21232F297A57A5A743894A0E4A801FC\` for "admin"), \`reolink_aio/.../baichuan/util.py:124-130\`
4. The device replies 200 with \`<DeviceInfo>\` (type such as \`wifi_solo_ipc\`, \`nvr\` or \`homehub\`; \`channelNum\`, \`sdCard\`, resolutions, …) and \`<StreamInfoList>\`. [doc] \`neolink/dissector/messages.md\` ("1: Login Modern"); [code] \`reolink_aio/.../baichuan.py:1936-1980\`
5. Failures: 401 means bad credentials and may carry \`<LoginErrInfo><remainTimes>\` (lockout counter); 406 means refused (account device); 409 means too many users. [doc] \`nvrview/docs/protocol.md:100-122\`; [code] \`reolink_aio/.../baichuan.py:1913-1919\`. reolink_aio refuses a new login attempt within 5 s of the last one (baichuan.py:1897-1899). The app should rate-limit logins too, so it never burns the lockout counter. [inferred]
6. Keepalive: cmd 93 (LinkType) after 6 s of silence. The official client declares a session dead after 10 s of silence. Logout: cmd 2 with \`<LoginUser><userVer>1</userVer></LoginUser>\`. [doc] \`nvrview/docs/protocol.md:296-328\`; [code] \`reolink_aio/.../baichuan.py:1750\`, \`xmls.py:17-23\`

Security note: the protocol sends MD5(user/pass+nonce). Session confidentiality relies on a key derived from the password. The VPN should be treated as the real security boundary. [inferred]

### 1.5 Message IDs relevant to this app

| ID | Purpose | Source |
|---|---|---|
| 1 / 2 | login / logout | [code] \`neolink/crates/core/src/bc/model.rs:14-16\` |
| **3 / 4** | **live preview start / stop** (\`<Preview><channelId/><handle/><streamType>mainStream\|subStream\|externStream</streamType></Preview>\`). Media arrives as cmd-3 messages carrying the start request's message number. | [code] \`neolink/crates/core/src/bc_protocol/stream.rs:143-233\`; [doc] \`neolink/dissector/protocol.md:166-211\`, \`nvrview/docs/protocol.md:136-169\` |
| 10 / 11 | TalkAbility / TalkReset | [code] \`neolink/crates/core/src/bc/model.rs:21-24\` |
| 201 / 202 | TalkConfig / Talk (binary ADPCM upload) | [code] \`neolink/crates/core/src/bc/model.rs:71-74\`, \`neolink/crates/core/src/bc_protocol/talk.rs\` |
| 18 | PtzControl (up/down/left/right/stop, speed) | [code] \`neolink/crates/core/src/bc_protocol/ptz.rs:21-75\`, \`reolink_aio/.../baichuan.py:3304\` |
| 19 / 190 | PTZ preset goto / list | [code] \`neolink/crates/core/src/bc/model.rs:27-28,67-68\`, \`reolink_aio/.../baichuan.py:3208,3298\` |
| **294 / 295** | **zoom/focus read / write** (\`<StartZoomFocus><channelId/><command>zoomPos\|focusPos…</command><movePos/></StartZoomFocus>\`) | [code] \`neolink/crates/core/src/bc_protocol/ptz.rs:239-290\`, \`reolink_aio/.../baichuan/xmls.py:559-567\`, \`reolink_aio/.../baichuan.py:3195-3203\`, \`reolink-native-linux/src/protocol/BaichuanPtz.h:21-28\` |
| 433 | PTZ position (read) | [code] \`reolink_aio/.../baichuan.py:1344\` |
| 109 | Snapshot (JPEG binary) | [code] \`reolink_aio/.../baichuan.py:3074\` |
| 31 / 33 | subscribe to events / alarm event push | [code] \`reolink_aio/.../baichuan.py:768,900\` |
| 199 | \`<Support>\` abilities, including \`netPort\` | [code] \`reolink_aio/.../baichuan.py:2082-2111\` |
| 151 | AbilityInfo (per-user permissions, including \`replay\`) | [code] \`neolink-sdcard/crates/core/src/bc_protocol/abilityinfo.rs:23,71\` |
| 93 | LinkType, used as keepalive | [code] \`reolink_aio/.../baichuan.py:1750\` |
| 102 | HDDInfoList (SD/HDD status) | [code] \`reolink_aio/.../baichuan.py:2924\` |
| 104 | SystemGeneral (time zone; needed to convert search times) | [doc] \`nvrview/docs/protocol.md:1431-1435\` |
| **142** | DayRecords: which days of a month have recordings | [code] \`reolink_aio/.../baichuan.py:4619-4658\` |
| **14 / 15 / 16** | FileInfoList search open / next page / close | [code] \`reolink_aio/.../baichuan.py:4800-4875\` |
| **272 / 273 / 274** | findAlarmVideo event search open / page / close | [code] \`reolink_aio/.../baichuan.py:4660-4798\` |
| **123** | ReplaySeek (\`channelId\` 0, \`seq\`, \`seekTime\`) | [doc, observed] \`nvrview/docs/protocol.md:1001,1012-1040\`; dissector name \`neolink/dissector/baichuan.lua\` ([123]="<ReplaySeek>") |
| **5 / 7** | Replay (play a file by \`Id\`, \`playSpeed\` 1/2/4/8/16) / stop | [doc, observed] \`nvrview/docs/protocol.md:1000\`; [code] \`nvrview/crates/bc-protocol/src/header.rs:14\` |
| 13 | one file's details by \`name\`; on older firmware it precedes 5 | [doc, observed] \`nvrview/docs/protocol.md:1002,1179-1215\` |
| **143 / 144** | **download a time range / stop** | [code] \`reolink_aio/.../baichuan.py:4876-4911\`, \`reolink-native-linux/src/protocol/BaichuanClient.cpp:284-308\`; [doc] \`nvrview/docs/protocol.md:1228-1268\` |
| 8 / 9 | download a whole file by name / stop | [doc, reported] \`nvrview/docs/protocol.md:1007\`; the neolink dissector names 8 "(DL Video)"; [code] neolink.net uses 8 (\`neolink.net/src/Neolink.Server/Protocol/BcCameraCommands.cs:441\`) |
| 298 | CoverPreview (thumbnail frame for a time range) | [code] \`reolink_aio/.../baichuan.py:3098\`, \`xmls.py:478-490\`; [doc] \`nvrview/docs/protocol.md:1217-1226\` |
| 381/382/383, 150, 476, 492–494 | newer play-by-time, keyframe-only, paged search | [doc, reported (client), not traced] \`nvrview/docs/protocol.md:1004-1009\` |

The full ID→name table in the neolink Wireshark dissector is at \`neolink/dissector/baichuan.lua\` (\`local message_types = {…}\`, about lines 80-200), with message bodies in \`neolink/dissector/messages.md\`. [doc]

---

## 2. SD card playback and download: who implements it, and how

**Answer: yes.** Several open implementations do SD search and download over BC. **reolink_aio (MIT)** is the most complete, maintained and widely deployed one; it backs the Home Assistant Reolink media browser. [code] [doc]

### 2.1 reolink_aio (MIT) — confirmed in code
- **Calendar:** \`search_vod_days\` sends cmd **142** \`DayRecords\`, one request per month (spanning more than a month times out), and reads \`//dayType/index\`. [code] \`reolink_aio/reolink_aio/baichuan/baichuan.py:4619-4658\`; template \`xmls.py:265-277\`
- **File list:** \`search_vod_files\` sends **14** (open, \`FileInfoListOpen\`, returns a \`handle\`), then repeats **15** (next page) until a reply has no \`FileInfo\` (at most 100 pages), then **16** (close, always, in \`finally\`, because "the device only allows a limited number of open searches"). Searches are split per day because "requests crossing midnight return no files (seen on a E1)". The reply fields used are \`Id\` or \`name\`, \`startTime\`, \`endTime\`, \`streamType\`, \`fileSize\` or \`sizeH\`/\`sizeL\`, and \`recordType\`. Times are **camera local time**. [code] \`baichuan.py:4800-4875\`; templates \`xmls.py:293-318\`
- **Event/trigger list:** \`search_vod_type\` sends **272** (open, \`findAlarmVideo\`, returns \`fileHandle\`), then **273** pages until \`bFinished\` is 1, then **274** (close). It maps \`alarmType\` words (md, pir, people, vehicle, dog_cat, visitor, package, …). [code] \`baichuan.py:4660-4798\`; templates \`xmls.py:320-340\`
- **Download / stream a recording:** \`_download_recording\` sends cmd **143** with \`FileInfoListDownload\` (\`logicChnBitmap\` 255, \`channelId\`, \`supportSub\`, \`streamType\`, start/end time) through \`send_payload_stream(cmd_id=143, stop_cmd_id=144, lock_per_device=True)\`. "NVRs do not support multiple downloads simultaneously, also not on different channels." If a Home Hub stops early, it issues a follow-up 143 from where the data ended. [code] \`baichuan.py:4876-4911\`, \`baichuan.py:458-539\`; template \`xmls.py:279-291\`
- **Muxing:** \`media_decoder.py\` parses BcMedia and produces fragmented MP4 or HLS (\`stream_mp4\`, \`stream_hls\`, \`download_mp4\`) using ffmpeg. [code] \`baichuan.py:4913-4940\`, \`reolink_aio/reolink_aio/baichuan/media_decoder.py:1-80\`
- It does **not** use the seekable replay commands 123/5/7. "Playback" in HA is download-as-a-stream through 143. [code: absence of cmd 5/123 in \`baichuan.py\` grep]

### 2.2 nvrview (MIT/Apache) — spec plus Rust code, playback with seek
- Recording module covering 142, 14/15/16, 272–274, 298 and 143/144: [code] \`nvrview/crates/bc-protocol/src/archive.rs:1-10\`; replay command constant [code] \`nvrview/crates/bc-protocol/src/header.rs:14\`.
- **Seekable playback (observed from the official client):** stop live (4) → 123 \`ReplaySeek\` (new \`seq\`, \`seekTime\` in local time, \`channelId\` 0) → about 0.5 s later 5 naming the file \`Id\` from 15, with \`supportSub\` and \`playSpeed\` → first reply is 200 with a 32-byte \`1001\` info record → BcMedia on the play's message ID. Scrub or speed change is 7 → 123 → 5. [doc] \`nvrview/docs/protocol.md:992-1063\`
- Older firmware lists no \`Id\` in the 15 reply. There a play is 123 → **13** (file by \`name\`) → 5 on the 13's message ID with the file's \`startTime\`. Recent firmware answers 5 with 400 if this form is wrong, and the reverse failure also happens. [doc] \`nvrview/docs/protocol.md:1179-1215\`
- Plays cross file boundaries without any wire event. Speeds of 2× and above on 4K main deliver keyframes only and no audio. Keyframe wall-clock seconds are **UTC**; search and seek times are **device-local**. The device keeps **one seek position per session**, so a play whose file does not contain the current seek time gets no media and no error (silent failure). [doc] \`nvrview/docs/protocol.md:1076-1177\`
- **Download 143:** the first reply carries \`sizeL\`/\`sizeH\` (an estimate within 3 %) and \`FileCount\`. Then BcMedia, then an empty 143 (status 300) at the end; 144 stops early. It is **not paced** (60 s of main stream arrived in about 1.5 s on an NVR). Cuts are aligned to the GOP, and audio can come before the first keyframe. [doc] \`nvrview/docs/protocol.md:1228-1268\`
- Why not HTTP: on an NVR, the HTTP download always streams the whole file from byte 0 at about 800 kB/s and token logins exhaust sessions. [doc] \`nvrview/docs/protocol.md:1270-1279\` (NVR-specific; not checked on cameras).

### 2.3 reolink-native-linux (MIT, C++/Qt)
- Live is cmd 3. Recorded playback by time uses **143** (reissued in place to seek); media is fed as an Annex-B elementary stream into libavformat. [code] \`reolink-native-linux/src/protocol/BaichuanClient.cpp:260-308,322-345\`; \`BaichuanClient.h:17-29\`
- The header comment says the flow is "search cmd 14 → list cmd 15 → replay cmd 5". The code actually sends 143. [code; inconsistency noted]
- Alarm search 272/273/274 parser: [code] \`reolink-native-linux/src/protocol/BaichuanRecording.h:33-58\`, \`BaichuanRecording.cpp:195-320\`.
- It states it is clean-room, built from reolink_aio and reolink-aio-ts plus its own RE against an RLN8-410, with "No AGPL neolink code". [doc] \`BaichuanClient.h:26-29\`

### 2.4 neolink (AGPL)
- **master has no SD playback or download.** The \`MSG_ID_*\` table has no 5/7/8/13–16/123/143 (\`neolink/crates/core/src/bc/model.rs:13-106\`). [code]
- Branch \`feature/sd_card\` (2023, unfinished) only names them in the dissector (\`[5]="<FileInfoList> (replay)"\`, \`[7]\` stop, \`[8]\` DL video, \`[13]\` download, \`[14..16]\` FileInfoList, \`[123]="<ReplaySeek>"\`) and adds seek plumbing in the GStreamer layer. [code] \`neolink-sdcard/dissector/baichuan.lua:82-89,154\`, \`neolink-sdcard/src/rtsp/gst/factory.rs:321-408\`
- neolink.net (AGPL C#) has SD spooling with 142/14/15/16 and **8** (download by file). [code] \`neolink.net/src/Neolink.Server/Protocol/BcCameraCommands.cs:405-467\`

### 2.5 Recommended approach for the app [inferred]
- Calendar 142, then list 14/15/16 (plus optional 272–274 markers).
- **Download:** 143 from \`startTime\` to \`endTime\` of the file, remux to MP4 on the phone, stop with 144 on cancel. This is proven on cameras (E1 and Home Hub comments in reolink_aio) and NVRs, and it is the simplest path.
- **Playback:** start with 143 streamed into the player (as reolink-native-linux does), pacing on the client by frame timestamps. Add 123/5/7 later if real seek or speed control is needed. That path is observed mostly on NVRs, so it needs device testing on standalone cameras.

---

## 3. Video framing (BcMedia) and how neolink turns it into RTSP

### 3.1 BcMedia records
The binary payloads of one stream, concatenated, form a byte stream of records. **A record can span BC messages**, so the parser buffers until a whole record is present. [doc] \`neolink/dissector/mediapacket.md:105-111\`. Records are **8-byte aligned**: pad = (8 − size % 8) % 8. [code] \`neolink/crates/core/src/bcmedia/de.rs:8-9,188-193\`

| Magic (ASCII; LE u32) | Record | Layout |
|---|---|---|
| \`1001\` / \`1002\` | Info V1 / V2 | u32 header size (=32), u32 width, u32 height, u8 ?, u8 fps, then 6 bytes of start date (year−1900, mon, day, h, m, s) and 6 bytes of end date, u16 reserved. [code] \`neolink/crates/core/src/bcmedia/de.rs:67-157\`; [doc] \`neolink/dissector/mediapacket.md:43-63\`. Width and height may be 0; take them from the SPS. [doc] \`nvrview/docs/protocol.md:179\` |
| \`00dc\` (… \`09dc\`) | I-frame | \`H264\`/\`H265\` ASCII, u32 payload size, u32 extra-header size, u32 microseconds, u32 ?, [extra header: u32 POSIX seconds (UTC) + more], then payload = **Annex-B NAL units** (keyframes start with VPS/SPS/PPS), then padding. [code] \`neolink/crates/core/src/bcmedia/de.rs:165-212\`, \`model.rs:106-135\`; [doc] \`nvrview/docs/protocol.md:180-189,208,265\`. nvrview reads bytes 16..24 as a u64 µs timestamp; neolink reads u32 µs + u32 unknown. [doc vs code] |
| \`01dc\` (… \`19dc\`) | P-frame | same, without the seconds field. [code] \`de.rs:214-247\` |
| \`05wb\` (\`15wb\`) | AAC | u16 size, u16 size (repeated), then **one ADTS frame** (AAC-LC, 16 kHz mono observed), padded. No timestamp. [code] \`de.rs:249-266\`; [doc] \`nvrview/docs/protocol.md:182,240-252\` |
| \`01wb\` | ADPCM (DVI-4/IMA, 8 kHz) | u16 size, u16 size, u16 magic (\`00 01\` / \`00 7a\`), u16 half-block size, then block data, padded. [code] \`de.rs:268-296\`; [doc] \`neolink/dissector/mediapacket.md:90-103\` |

Robustness notes [doc] \`nvrview/docs/protocol.md:254-266\`: the official client ignores the first character of \`..dc\`/\`..wb\` and accepts \`0\`–\`@\` there (third-party cameras behind an NVR send \`:0dc\`). Classify by the second, third and fourth characters, and resync by also checking for \`H264\`/\`H265\`.

### 3.2 neolink's RTSP bridge
neolink runs a GStreamer RTSP server and pushes demuxed BcMedia into \`appsrc\` elements: [code] \`neolink/src/rtsp/factory.rs\`
- Video: \`appsrc\` → \`h264parse\` → \`rtph264pay\` (lines 519-558), or \`h265parse\` → \`rtph265pay\` (lines 571-609). Buffers are timestamped from the BcMedia microsecond field (line 345, \`Duration::from_micros(*vid_ts)\`). Live appsrc flow control is at lines 355-443.
- AAC: \`appsrc\` → \`aacparse\` → \`faad\` or \`avdec_aac\` → \`audioconvert\` → \`rtpL16pay\`, with an \`audiotestsrc\` + \`fallbackswitch\` silence fallback (lines 623-690). AAC is **decoded to PCM** and sent as L16.
- ADPCM: \`appsrc\` caps \`audio/x-adpcm,layout=dvi,block_align=N,rate=8000\` → \`decodebin\` → \`audioconvert\` → \`rtpL16pay\` (lines 704-766). An older custom DVI-4 decoder is in \`neolink/src/rtsp/adpcm.rs\`.
- Stream start: cmd 3 with \`stream_type\` 0/1 in header byte 13 and \`handle\` 0 / 256 / 1024 for main / sub / extern (\`neolink/crates/core/src/bc_protocol/stream.rs:143-189\`). nvrview gives the rule \`handle = (tier << 8) | channelId\`, with tiers main 0, sub 1, mobile 2, extern 4 [doc] \`nvrview/docs/protocol.md:163\`.

**For Android no RTSP server is needed** [inferred]. Hand the Annex-B NAL units directly to \`MediaCodec\` (\`video/avc\` or \`video/hevc\`, csd from the first keyframe's parameter sets), or wrap them in a Media3/ExoPlayer custom \`DataSource\`/\`Extractor\`. Send AAC ADTS frames to a \`MediaCodec\` AAC decoder and \`AudioTrack\`. Recorded clips go through \`MediaMuxer\` (MP4; H.265 supported). Audio has no timestamps, so derive it from position between video frames, at 1024 samples per 16 kHz frame. [doc] \`nvrview/docs/protocol.md:250\`

---

## 4. Device classes that need BC

| Class | Why BC | Source |
|---|---|---|
| Any device whose 199 \`<Support>\` reports \`netPort & 0x3F <= 1\` | reolink_aio sets \`baichuan_only\` (no HTTP/HTTPS/RTSP/RTMP/ONVIF available); bit 0x40 means the UDP-TCP transport | [code] \`reolink_aio/reolink_aio/baichuan/baichuan.py:2107-2111\` |
| NVR-kit cameras such as the **B800** | "do not implement ONVIF or RTSP"; "any camera that uses port 9000 will likely be using this protocol" | [doc] \`neolink/README.md:6-12\` |
| **Battery cameras** (Argus, Go, battery doorbell) | No always-on HTTP/RTSP. Reached through BC over UDP (port 2015 unicast, or the V3 framing), or through a Home Hub / NVR. HA: "Battery-powered Reolink cameras can be used … with the help of a Reolink Home Hub or NVR. Some battery-powered models can also be connected directly." Streaming keeps the camera awake and drains the battery. | [code] \`reolink_aio/.../baichuan/udp_protocol.py:40-51\`, \`baichuan.py:247-304\`; [doc] https://www.home-assistant.io/integrations/reolink/ |
| **Reolink Video Doorbell (Battery)** | HA lists it as "requires a vendor hub (Reolink Home Hub)"; the "Battery Video Doorbell (2nd Gen)" connects directly. | [doc] https://www.home-assistant.io/integrations/reolink/ |
| **Home Hub** | Treated as an NVR (\`dev_type == "homehub"\`). SD/HDD playback of hub-attached battery cameras goes through it; 143 downloads may stop early and need a follow-up request. Whether a Home Hub exposes RTSP/HTTP for every attached camera was **not established here**. | [code] \`reolink_aio/.../baichuan.py:1946-1949\`, \`baichuan.py:4900-4911\` |
| PoE and mains Wi-Fi cameras, PoE doorbell | Normally also have HTTP API + RTSP/RTMP, but "for most cameras, these ports are disabled by default". BC is optional for them, though it is the only path that gives an efficient time-range download (143) and H.265 main-stream playback per nvrview. | [doc] https://support.reolink.com/articles/360007010473-Which-Reolink-Products-Support-CGI-RTSP-ONVIF/ ; \`nvrview/docs/protocol.md:1270-1279\`; \`reolink-native-linux/src/protocol/BaichuanClient.h:17-20\` |
| **Account devices** (blocker, not a BC feature) | "An account device is bound to a Reolink cloud account and does not allow local login with a username and password". **Mandatory account devices: Go PT S Lite and Go G420S** (no local access at all). Most battery cameras can be switched; going back to Local requires a reset. | [doc] https://www.home-assistant.io/integrations/reolink/ ; https://support.reolink.com/articles/61043321354265-Introduction-to-Reolink-Local-Device-and-Account-Device/ ; [code] \`reolink_aio/.../baichuan.py:823-841\` |

---

## 5. Effort for a minimal Kotlin BC client, and licensing

### 5.1 Effort estimate [inferred]
One experienced Android developer. Ranges include device-testing time.

| Work package | Estimate |
|---|---|
| TCP framing (20/24-byte headers, class rules, cmd-5 exception), message-number multiplexer, XOR, AES-CFB (per-unit restart), \`encryptLen\` handling, login/nonce/MD5-31, keepalive 93, logout, error/lockout handling | 1–1.5 weeks |
| BcMedia demuxer (8-byte alignment, cross-message records, resync), H.264/H.265 to MediaCodec, AAC ADTS to AudioTrack, ADPCM fallback, live view 3/4 with main/sub | 1.5–2 weeks |
| SD browse: 142 calendar, 14/15/16 files, 272–274 events, local-time vs UTC handling (needs 104 time zone) | 1 week |
| Download: 143/144 to MP4 via MediaMuxer (csd extraction, audio alignment, progress from \`sizeL/sizeH\`), storage through SAF/MediaStore | 1 week |
| Playback: 143-streamed with client-side pacing (simple); later 123/5/7 seek and speed with the old-firmware 13 variant | 1 week (143) + 1–2 weeks (5/123/7) |
| Zoom/focus 294/295, PTZ 18/19/190 | 2–3 days |
| **Battery cameras without a hub: BcUdp (reliable UDP, CRC, XOR key, V3 LCG variant)** | +2–4 weeks, high risk |
| **Total** | **about 6–9 weeks** for TCP devices (PoE, Wi-Fi, NVR, Home Hub); **about 9–13 weeks** with direct UDP battery support |

Main risks: firmware variation (the field naming of \`Id\` vs \`name\`, the cmd-13 path); concurrency limits (one 143 per device, and the session-wide seek state); account-device lockout; testing coverage across the user's actual models. reolink_aio's tests and the nvrview mock NVR (\`nvrview/tools/mock-nvr\`) are a useful reference for building synthetic fixtures. Do not run them; read them.

### 5.2 Licensing
- **neolink (both forks): AGPL-3.0(-or-later).** [code] \`neolink/Cargo.toml:7\`, \`neolink/crates/core/Cargo.toml:7\`, \`neolink/LICENSE\`, \`neolink-33f/LICENSE\`. Porting or translating its code (or closely paraphrasing it) into Kotlin would very likely be a derivative work, so the app would have to be AGPL with source offered to every user. That is acceptable for a personal or open-source app and incompatible with a closed one. Copying the dissector docs (\`dissector/*.md\`) verbatim carries the same issue. [inferred, not legal advice]
- **reolink_aio: MIT.** [code] \`reolink_aio/LICENSE\`. A port or translation is allowed if the MIT notice is kept. Its README says the BC part is "based on the work of" neolink and that the library is "officially authorized by Reolink" [doc] \`reolink_aio/README.md:140-150\`. The neolink credit most likely refers to protocol knowledge, not copied code; I did not verify that. [inferred]
- **nvrview: MIT OR Apache-2.0**, with a written clean-room process: facts with provenance first, implementation second, and no copying of neolink code. [doc] \`nvrview/docs/CLEAN-ROOM.md:1-40\`. Its \`docs/protocol.md\` is the best permissively licensed specification to implement from.
- **reolink-native-linux: MIT**; it states it is clean-room with "No AGPL neolink code" [doc] \`reolink-native-linux/src/protocol/BaichuanClient.h:26-29\`.
- **Recommendation [inferred]:** do a clean-room Kotlin implementation from the *facts* in nvrview \`docs/protocol.md\` and \`neolink/dissector/protocol.md\`/\`mediapacket.md\` (protocol facts, constants such as the XOR key or IV, and message numbers are not copyrightable expression), cross-checked against MIT reolink_aio code. Keep neolink source closed while writing code, and keep a provenance log the way nvrview does. If the app ends up open source, AGPL is an option that removes this concern entirely. Interoperability reverse engineering is generally protected (for example EU Directive 2009/24/EC Art. 6, US DMCA §1201(f)); have this checked by a lawyer before distributing.

---

## 6. Open questions
1. **Which models the user owns.** Each needs checking for: account vs local device; 199 \`netPort\` (BC-only or not); TCP 9000 vs UDP only (battery); encryption mode (\`dd01\`/\`dd02\`/\`dd12\`).
2. Do **standalone cameras** (not NVRs) support the 123/5/7 seekable replay the same way? Nearly all observations are from NVRs (\`nvrview/docs/protocol.md:14-22\`). reolink_aio only uses 143 on cameras.
3. In 143 downloads from cameras on full-AES firmware, is \`encryptLen\` set? nvrview saw 0 for its own client and non-zero for the official client (\`nvrview/docs/protocol.md:133,1256\`).
4. Neolink keeps only \`encrypt_len\` bytes of a full-AES payload; reolink_aio appends the plain remainder (§1.3). This needs confirming on a full-AES device. reolink_aio's version matches the nvrview observations.
5. Header bytes 12–15: neolink's split (channel, stream_type, msg_num u16) vs reolink_aio's (ch_id + 24-bit counter). Which fields does a camera validate, and does the official app use the stream byte? The XOR offset is the low byte in every reading.
6. Home Hub: does it expose HTTP/RTSP for hub-attached battery cameras, and can one 143 download run per hub or per channel? reolink_aio locks per device (\`baichuan.py:4895\`).
7. Can a battery camera reached only by VPN (no broadcast) be woken and connected by unicast UDP 2015 alone? Does it listen on TCP 9000 while asleep? (\`nvrview/docs/protocol.md:1479-1484\` lists this as open.)
8. Session limits per camera (count of simultaneous BC logins) and the device's idle-drop timeout. Both are open in nvrview (\`protocol.md:1457-1465\`).
9. How a 5-play ends at true end-of-data, and how errors for 143 (no SD, bad stream name) are reported. Open in nvrview (\`protocol.md:1411-1430\`).
10. Whether the H.265 main-stream SD recordings on the user's cameras decode with hardware MediaCodec on the target phone. This is a device test.
