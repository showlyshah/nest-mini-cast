# Nest Mini Cast

Standalone Android sender for streaming local phone audio to Google Cast receivers such as Google Nest Mini (2nd gen). This project is independent of JIT Glass Player.

## Connection and discovery

- Uses the official Google Cast Android Sender SDK and AndroidX MediaRouter for Cast discovery, route selection, session lifecycle, remote playback and reconnection.
- The Nest Mini is discovered over Wi-Fi using Cast, not as a Bluetooth audio device. Bluetooth pairing is a separate optional speaker feature and is not used by this app's Cast path.
- The phone and Nest Mini must be on the same reachable LAN. Guest-network isolation, AP/client isolation, VPN routing and multicast filtering can prevent discovery or playback.
- The readiness panel reports Android's active Wi-Fi state, the phone's LAN IPv4 address and Android 17 local-network permission state.
- The AndroidX media-transfer receiver is declared for Cast system-routing integration. The app does not advertise transfer back to the phone yet because it has no local playback engine; this avoids offering a handoff that cannot resume audio locally.

## Android 17 / API 37

- `compileSdk 37`, `targetSdk 37`, `minSdk 26`.
- Declares and requests `android.permission.ACCESS_LOCAL_NETWORK` at runtime on API 37+. Cast discovery and local HTTP streaming are gated until the user grants access.
- Android 16 and earlier do not request the new permission.
- Uses Android Gradle Plugin 9.5.0, Gradle 9.6.0 and Kotlin Gradle Plugin 2.4.10 for API 37 and Cast SDK compatibility.

## Local audio delivery

- MediaStore is used to browse audio files.
- A foreground media-playback service owns the temporary HTTP server so the selected track remains reachable while the Activity is backgrounded or recreated.
- Only the selected track is published, behind a random per-track token.
- The server advertises the IPv4 address from Android's active Wi-Fi network rather than guessing the first private interface.
- GET, HEAD and single byte-range requests are supported for receiver-side seeking. Invalid and unsatisfiable ranges return HTTP 416.
- The service posts an ongoing notification with a Stop action and ends when the Cast session ends or the user stops streaming.

## Build and automated validation

```bash
gradle assembleDebug
gradle testDebugUnitTest
```

GitHub Actions builds the debug APK and runs the unit-test task on every push and pull request. The artifact is named `nest-mini-cast-api37-debug`.

## Physical-device validation still required

A successful build and unit-test task do not prove discovery or playback on a physical Nest Mini. Test on the actual speaker and phone, with both on the same Wi-Fi network and the speaker fully configured in Google Home. Verify:
1. Android 17 local-network permission prompt and grant/deny behavior.
2. Nest Mini appears in the Cast route picker.
3. Track loads and plays from the phone's local library.
4. Seeking works (HTTP byte ranges).
5. Playback continues when the app is backgrounded or its Activity is recreated.
6. Stop action and Cast disconnect release the foreground service.
7. Confirm Cast routing remains available from the app and Android system UI; phone-speaker handoff is intentionally not offered until local playback is implemented.

Codec compatibility is receiver-dependent and must be verified format by format; the app does not claim universal codec support.

## Privacy

Only the currently selected local track is published while casting. The local HTTP endpoint uses a random per-track token. No audio is uploaded to a third-party server.
