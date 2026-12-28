# Jav-VPU-VoiceActivation

Part of **Jav** ("YOU-DEVICE"), a local-first voice assistant built from separate modules that the
main app brings together. This repo is the **voice activation** module: it owns the microphone,
listens for the wake word, and tells the **VPU** (voice processing unit, a separate module) when to wake.
It does no speech recognition and no AI. Overall architecture: `../CLAUDE.md`.

## What it does
1. Captures 16 kHz mono audio in 80 ms frames (desktop: Java Sound; Android: AudioRecord in a foreground service).
2. Per frame: openWakeWord pipeline (mel → embedding → one classifier per wake word) + Silero VAD.
3. Drives a session state machine: `LISTENING → ACTIVE (user talking) → CONTINUATION (silent, open 20 s) → LISTENING`.
   Speech during CONTINUATION goes back to ACTIVE. The brain can extend or end the session (its commands come
   back through the VPU's socket).
   Hard cap `maxSessionMs` (5 min) unless extended, so a TV can't keep it awake forever.
4. Keeps a WebSocket to the VPU open (it dials `ws://127.0.0.1:7710/va`, `VpuLink`): session events out
   (`wake`, `speech_end`, `speech_resume`, `extended`, `sleep`), the last ≤20 s of audio when the VPU asks (so the
   VPU gets speech said *before* the wake word: "Yo, can you change this song, Jav?"), and the brain's session
   commands (extend / end) back. No port of its own (the old control API on 7701 is gone, owner's call).

Wire format: **PROTOCOL.md**. Change it there and in `core/.../Protocol.kt` together.

## Layout
```
core/            KMP (jvm + android). All logic. No UI.
  src/commonMain   config, session state machine, engine loop, ring buffer/WAV, VpuLink (WebSocket to the VPU, Ktor client)
  src/onnxShared   ONNX detectors + ModelLoader. Plain folder compiled into BOTH jvmMain and androidMain
                   (ai.onnxruntime has the same Java API on both). Not a KMP source set.
  src/commonTest   SessionController / ring buffer tests
debug-ui/        KMP Compose Multiplatform: VaDebugScreen (shared realtime debug UI, desktop + Android)
app-desktop/     JVM host: mic, CLI, headless (logs to stdout) or --debug-ui window, --wav test input
app-android/     Android host: VoiceActivationService (FGS, microphone type) + EngineHolder singleton
  src/debug        DebugActivity (Compose, VaDebugScreen). debug-ui is debugImplementation only.
  src/release      LauncherActivity (plain Views, no Compose shipped)
models/          ONNX models, NOT committed. scripts/fetch-models.sh. Packaged as Android assets.
scripts/         fetch-models.sh, mock_vpu.py
```

## Commands
```bash
./scripts/fetch-models.sh                         # once
./gradlew :core:jvmTest                           # unit tests
./gradlew :app-desktop:run                        # headless, mic
./gradlew :app-desktop:runDebug                   # with debug window
./gradlew :app-desktop:run --args="--wav clip.wav --models /path"   # later args override earlier ones
java -cp "$(./gradlew -q :app-desktop:printClasspath)" jav.va.desktop.MainKt ...   # several instances at once (parallel gradle runs block)
./gradlew :app-android:assembleDebug              # app-android/build/outputs/apk/debug/
./gradlew :app-android:installDebug               # needs a device on adb
python3 scripts/mock_vpu.py [--extend-ms 30000]   # fake VPU on :7710 that prints events
```
`--render-png out.png` renders the debug UI offscreen after 6 s and exits: use it to check UI changes
without a display.

## Environment facts (this PC)
- Gradle daemon runs on JDK 21 (`gradle/gradle-daemon-jvm.properties`); system JDK is 27, which
  Gradle/Kotlin don't support as a runtime. Toolchains: `jvmToolchain(21)`.
- Android SDK at `~/.android/sdk` (`local.properties`, gitignored). compileSdk **37.1** (Compose 1.13
  requires it; AGP auto-installed the platform). AGP 9 = built-in Kotlin: app-android has no kotlin-android plugin.
- KMP Android targets use `com.android.kotlin.multiplatform.library` with `kotlin { android { } }`.
- Release APK needs `releaseCompileOnly(compose.runtime)` because the Compose compiler plugin demands it.

## Conventions / decisions
- Debug UI: swipeable tabs Dashboard / Settings / Logs (`debug-ui/.../DebugTabs.kt`, same in the VPU).
- Notification (`NotificationLook`, src/debug vs src/release): debug = detailed, tap opens DebugActivity;
  release = minimal and silent (IMPORTANCE_MIN). Android requires one while the mic runs in the background.
- Session logic stays pure (`SessionController`: takes `now`, returns events). Test it, don't mock clocks.
- The engine loop is the only writer; commands from the VPU socket / UI go through `sessionLock`.
- Audio never leaves RAM except to the VPU that asks for it, over its socket. Nothing is written to disk.
- Ports: none of its own. It dials the VPU (7710, `/va`). See ../CLAUDE.md for the module port map.
- Android app ID: `com.codrutsoft.jav.voiceactivation` for BOTH debug and release (no `.debug` suffix): same
  app, debug just adds the debug UI. Release is debug-signed for now, so they install over each other.
- Android: modules are separate APKs talking HTTP over localhost; they may be bundled later. Keep host code thin
  so `core` can be bundled into a combined APK.

## Wake word model
`models/wakewords/jav.onnx` (label `jav`) is ours, trained by `training/train_jav.py` (see training/README.md),
and it IS committed (the only model that is). It accepts **"Jav", "Javy", "Jav jav", "Jarvis"**, pronounced
"Jahv" /dʒɑːv/ like the start of "Java" (the owner's pronunciation). Training uses Piper TTS
(LibriTTS-R, 904 speakers) positives, near-miss negatives (Java, jab, have, Travis, …), and openWakeWord's
small validation feature set (the 17 GB ACAV100M set was skipped by choice).
- Default threshold **0.7** (owner asked for easier triggering; live voice scored 0.82–0.99). Measured (streaming,
  unseen voices): 0.7 → 90 % recall, 3.7 % near-misses, ~1.9 false wakes/h; 0.8 → 85 %, 2.5 %, ~1.25/h. App test: 38/40 positives, 0/40 near-misses. Details: models/README.md.
- Lesson learned: evaluate and train **streaming-aware** (every window position as the word slides through).
  End-aligned-only training gave a model that fired on any "Jah…" onset (Java, jaw, job) in the real app.
- Retrain: `cd training && . .venv/bin/activate && python train_jav.py all && cp out/jav.onnx ../models/wakewords/`
  (~15 min on CPU). Then run the app on `training/out/test_positives.wav` / `test_near_misses.wav`.
  The thresholds per model go in `wakeThresholds`; pick from the sweep in `training/out/report.json` (not committed).
- Ships the **generic** model (TTS voices only). Owner voice would improve it most: see the TODO below.
- `hey_jarvis` (CC BY-NC-SA, non-commercial) is no longer fetched by default: `fetch-models.sh --with-hey-jarvis`.
"Jav" is one syllable, so expect false triggers: this module only wakes the VPU. Deciding whether speech
was really addressed to Jav, and whether the speaker is the owner, is the VPU's job.

## Known limits / next steps
- TODO (later): **in-app wake word training.** An enrollment flow in the app records the owner saying
  "Jav"/"Javy"/"Jav jav"/"Jarvis" (and a few near-misses like "Java"), fine-tunes the classifier head
  on-device starting from the generic `jav.onnx`, and saves a per-owner model next to it. Recordings are
  used for training only and deleted afterwards (local-first rule). Not a `training/` script.
- iOS: not targeted yet (needs Kotlin/Native target + ONNX Runtime via cinterop; no background mic on iOS).
- APK size ~90–100 MB: full ONNX Runtime. Try ORT-format models + `onnxruntime-android` minimal build, ABI splits.
- Audio goes to the VPU on request over the socket (not streamed continuously).
- Two apps can't share the Android mic well, so this module stays the mic owner and the VPU gets audio from it.
- Config on desktop: `va-config.json` (gitignored); the debug UI's Apply writes it. Android: SharedPreferences.
- `android-host/` (Android library): the engine holder and platform pieces, used by app-android and by the Javy app (`../Jav-Javy`). Group id `jav.va`.
- `disabledWakeWords`: trained wake words the owner switched off (Javy's Customize page).
- `VoiceActivationEngine.audioTap` (Javy's voice notes): every 80 ms frame, a copy, on the audio thread. The mic stays this engine's alone.
- "Done talking" (owner: a tap on Javy's orbs): `Engine.doneTalking()` → `SessionController.doneTalking`: ACTIVE → CONTINUATION
  now (a speech_end event, the follow-up window as usual); speech in the next 700 ms doesn't resume (the last word's tail).
- **Microphone choice** (owner, 2026-12-28: "speech recognition seemed to stop working when I was in the gym wearing my buds, does it
  use my earbud's microphone?": it didn't, the phone's own was used, in a pocket): `VaConfig.mic` "auto" (a wired / USB headset's
  mic when plugged in, `AudioRecord.setPreferredDevice`) | "headset" (Bluetooth earbuds too: `setCommunicationDevice` SCO / LE,
  Android 12+; they stay in call mode while listening, so their music is worse) | "phone". `AndroidMicSource.route()` runs again
  on device changes (AudioDeviceCallback) and when the setting changes (EngineHolder). Javy: Settings → Voice → Microphone.
- **Trained thresholds** (owner: "I said jay like 10 times and it heard me twice"): `VaConfig.trainedThresholds` (Javy's wake word
  training) win over `wakeThresholds` / TRAINED_THRESHOLDS / `wakeThreshold`. `WakeCalibration.result(peaks, before)`: the
  second-lowest heard peak (≥ 0.1) of 10 less 0.05, between 0.3 and 0.8; fewer than 5 heard = no result. The engine logs
  "wake thresholds: …" at start and near misses (a peak ≥ 0.25 under the threshold, no wake within 2 s).
