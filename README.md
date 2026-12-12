# Doom AI Wallpaper

Android Jetpack Compose companion app and Live Wallpaper service (`DoomWallpaperService`) featuring an autonomous **SauerkrautLM-Doom-MultiVec-1.3M** agent playing a real-time 3D raycasted E1M1 DOOM arena.

## Features
- **Live Wallpaper (`DoomWallpaperService`)**: Renders 640x400 retro-scaled 3D raycasted gameplay at ~30 FPS directly to the Android home screen with an optional live telemetry HUD (`AI` delegate, latency, and active control vector).
- **Autonomous MultiVec Inference (`ModelInferenceEngine`)**: Uses `tokenizer.json` and 40x25 quantized depth-tensor + ASCII encoding, supporting LiteRT (`sauerkraut_doom_model.tflite` when bundled in `assets/`) with an on-device MultiVec 40x25 tactical policy fallback.
- **Interactive Companion Preview (`MainActivity`)**: Real-time Jetpack Compose Material 3 viewport, 40x25 depth-tensor heatmap toggle, HUD overlay toggle, live action probability bars (`SHOOT`, `FWD`, `LEFT`, `RIGHT`), E1M1 reset control, and one-tap Live Wallpaper setup.
