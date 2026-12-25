# Jav · Voice Activation

Wake-word module of **Jav**, a local-first voice assistant. It listens on the microphone, detects
the wake word with [openWakeWord](https://github.com/dscripka/openWakeWord) models and
[Silero VAD](https://github.com/snakers4/silero-vad) through ONNX Runtime, and wakes the voice
processing unit (VPU) over HTTP. Everything runs on the device.

- **Desktop** (Linux / Windows, JVM) and **Android** from one Kotlin Multiplatform codebase
- The session stays open while you talk, plus a 60 s continuation window; the AI can extend it
- Keeps the last 20 s of audio in RAM, so the VPU also hears what you said *before* the wake word
- Debug builds on both platforms have a realtime debug UI (levels, voice and wake-word scores, session state, log)

![debug UI](docs/debug-ui.png)

## Quick start
```bash
./scripts/fetch-models.sh
python3 scripts/mock_vpu.py &          # prints the events
./gradlew :app-desktop:runDebug        # say "Jav" (pronounced "Jahv"), "Javy", "Jav jav" or "Jarvis"
```
Android: `./gradlew :app-android:installDebug` (debug UI) or `assembleRelease` (no UI).

Protocol: [PROTOCOL.md](PROTOCOL.md). Developer notes: [CLAUDE.md](CLAUDE.md).

The wake word model `models/wakewords/jav.onnx` is trained in this repo from synthetic speech
([training/](training/README.md)). Accuracy: [models/README.md](models/README.md).
