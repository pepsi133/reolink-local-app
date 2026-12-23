# Official app: APK under analysis

| Field | Value |
|---|---|
| Package | `com.mcu.reolink` |
| Version | 4.65.4.20261130 (versionCode 801), minSdk 28, targetSdk 36 |
| Source | APKPure XAPK, downloaded 2026-12-21 (the Play Store on the test phone was locked) |
| Splits | `com.mcu.reolink.apk` (base), `config.armeabi_v7a.apk`, `config.mdpi.apk` |
| SHA-256 base | `53b26fa11a81a14cb6c51d172e2142fc5b44e2b782c430f557d224df30760524` |
| SHA-256 armeabi_v7a | `264365134a92231a5161c83490d343e3f00b44b1aa43aaca143e8e143f15c1b8` |
| SHA-256 mdpi | `5acd116a70238cd3cc9309e500ea3e1c427f783aa0992b372f0c96d86432004c` |
| Signing certificate | CN=reo, SHA-256 `5D:DB:D4:CF:DD:6E:4D:49:4B:64:3B:D1:61:4A:BD:8D:6A:1A:B3:C8:A4:49:E6:DB:E6:D4:7B:ED:A2:DE:C3:44` (APK signature scheme v2 and v3, all three splits) |

The certificate is not yet compared with a Play Store install. To compare, run this on a phone that
has the app from the Play Store:

```sh
adb shell pm path com.mcu.reolink          # then adb pull the base.apk
apksigner verify --print-certs base.apk    # or androguard, see below
```

APKPure served only the armeabi-v7a split, also when an arm64 split was requested.
The test phone (arm64) runs it in 32-bit mode. Native analysis in `docs/official-app/native-bcsdk.md`
uses the armeabi-v7a libraries.

## Layout of the app

- Java/Kotlin shell (8 dex files, about 28,700 classes): see `java-layer.md`.
- React Native UI (Expo SDK 53), as a plain-JavaScript bundle `assets/index.android.bundle` (68 MB),
  not Hermes bytecode: see `react-native-layer.md`.
- Native Reolink SDK `libBCSDKWrapper.so` (BC protocol, P2P, OpenSSL, curl, LZ4, ffmpeg glue):
  see `native-bcsdk.md`.
- Other native libraries: ffmpeg (`libavcodec`, `libavformat`), `libJniAPI.so` (UDP packet
  encode/decode and `Encrypt_bcv1`/`Decrypt_bcv1`), `libconntest.so`, ONNX runtime (on-device AI),
  ML Kit barcode scanner (QR code for adding devices), Google translate and language ID.

## How to reproduce the working tree

The decompiled material is large and proprietary, so it stays out of the repository, in `.ai_local/tmp/`:

```sh
T=.ai_local/tmp
unzip reolink.xapk -d $T/apk/dl/x
unzip $T/apk/dl/x/com.mcu.reolink.apk -d $T/apk/unz/base
unzip $T/apk/dl/x/config.armeabi_v7a.apk -d $T/apk/unz/v7a
jadx -j 8 --show-bad-code -d $T/apk/jadx $T/apk/dl/x/com.mcu.reolink.apk   # jadx 1.5.1, about 2 min
```
