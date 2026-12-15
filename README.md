# Nest Mini Cast

Standalone Android sender for streaming local phone audio to Google Cast receivers such as Google Nest Mini (2nd gen). This project is independent of JIT Glass Player.

## Connection model

- Uses the official Google Cast Android Sender SDK and AndroidX MediaRouter for Cast discovery, route selection, session lifecycle and remote playback.
- The Nest Mini is discovered over Wi-Fi, not as a Bluetooth audio device. Bluetooth pairing is a separate optional speaker feature and is not used by this app's Cast path.
- The phone and Nest Mini must be on the same reachable LAN. Guest-network isolation, AP/client isolation, VPN routing and multicast filtering can prevent discovery or playback.
- The app's readiness panel reports active Wi-Fi status and the phone's LAN IPv4 address.

## Local audio delivery

- MediaStore is used to browse audio files.
- A temporary local HTTP server publishes only the selected track to the Cast receiver.
- The server binds on all local interfaces but advertises the IPv4 address from Android's active Wi-Fi network, rather than guessing the first private interface.
- GET, HEAD and single byte-range requests are supported for receiver-side seeking. Invalid and unsatisfiable ranges return HTTP 416.
- The server is stopped when the Cast session ends or the app is destroyed.

## Android and dependency compatibility

- compileSdk 36, targetSdk 35, minSdk 26.
- AndroidX MediaRouter is pinned to stable 1.8.1 to avoid resolving a 1.9.0 beta artifact that requires a newer Android Gradle Plugin and compile SDK.
- Keeping targetSdk below 37 means Android 17's new ACCESS_LOCAL_NETWORK runtime permission is not yet required; apps targeting 37+ must adopt the Cast output-switcher path or request that permission. See the Android local-network permission guidance before raising targetSdk.
- Android 17 device testing is still required.

## Build

```bash
gradle assembleDebug
```

GitHub Actions builds and uploads the debug APK as the `nest-mini-cast-debug` artifact.

## Known validation boundary

A successful APK build does not prove discovery or playback on a physical Nest Mini. Test on the actual speaker and phone, with both on the same Wi-Fi network. Codec compatibility is receiver-dependent and must be verified format by format; the app does not claim universal codec support.

## Privacy

Only the currently selected local track is published while casting. The HTTP endpoint uses a random per-track token. No audio is uploaded to a third-party server.