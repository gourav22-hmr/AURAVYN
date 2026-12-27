# AURAVYN (Open Source Android App — arm64-v8a)

Real **Kotlin + Jetpack Compose** YouTube Music (`InnerTube`) client built for your **private GitHub repo**.

## What's Included (Real Native Modules)
- **`InnerTubeClient.kt`** — Real YouTube Music `WEB_REMIX` search & home recommendations (**works even without login!**).
- **`YtMusicAuthWebView.kt`** — Native Android `WebView` sign-in to `music.youtube.com` capturing session cookies on-device.
- **`BassHapticEngine.kt`** — Live hardware **sub-bass FFT haptic engine** (40–120Hz via Android `Visualizer` + `VibrationEffect`).
- **`CleanDolbyAudioEngine.kt`** — Zero-distortion `DynamicsProcessing` 8-band EQ + auto preamp headroom + brickwall limiter.
- **`SmartVibeQueue.kt`** — Removes duplicates & `lofi / slowed / reverb / 8d / nightcore` clones.
- **`SearchHistoryStore.kt`** — Strictly caps recent searches at **10** (auto-evicts oldest).
- **4 Switchable Themes** — `Light`, `Dark`, `Cyberpunk` (`#060e09` + `#c6f432`), `Nothing OS` (`#000000` + `#d71921`).
- **120Hz / 144Hz Support** — Selects highest `Display.Mode` supported by the phone panel.
- **Auto APK Builder** — `.github/workflows/build-apk.yml` compiles `arm64-v8a` APK automatically on GitHub (works in **Private** repos too).

## Honest Next Step for In-App Stream Decoding
- Tapping a song currently launches `https://music.youtube.com/watch?v=<videoId>` directly so playback works immediately without cipher issues.
- To play ciphered YouTube Music streams **inside Media3 ExoPlayer** natively, plug in a maintained InnerTube stream-extractor dependency (e.g., `NewPipeExtractor`) to feed audio URLs into ExoPlayer.
