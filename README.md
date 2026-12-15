# Nest Mini Cast

A standalone Android app for browsing local audio on the phone and streaming it to Google Cast devices such as Google Nest Mini (2nd gen).

## Design

- Google Cast Android Sender SDK for discovery, session management, and remote playback controls.
- A temporary HTTP server on the phone's local network serves selected audio files to the Nest Mini. The speaker fetches the audio; the phone does not continuously relay decoded audio over Bluetooth.
- Android MediaStore for local audio discovery.
- HTTP byte-range responses to support seeking when the receiver requests partial content.
- No JIT Glass Player code or dependency.

## Current status

Initial project scaffold. Device discovery, local-library browsing, local HTTP delivery, and remote playback are being implemented in stages. Playback compatibility must be verified on a physical Nest Mini 2 before claiming codec support.

## Build

Open in Android Studio, or run:

```bash
gradle assembleDebug
```

The GitHub Actions workflow builds a debug APK on pushes and pull requests.

## Network requirements

The phone and Nest Mini must be on the same local network. Android may request audio-library and nearby Wi-Fi permissions. Some routers isolate wireless clients; disable AP/client isolation if the speaker cannot reach the phone.

## Privacy

The app serves only the selected local track while casting. The local server is stopped when playback is disconnected or the app is closed.
