# Models

Run `scripts/fetch-models.sh` to download them (they are not committed).

| File | What | Source | License |
|---|---|---|---|
| `openwakeword/melspectrogram.onnx` | audio → mel spectrogram | openWakeWord v0.5.1 | Apache-2.0 |
| `openwakeword/embedding_model.onnx` | mel → 96-d speech embedding | openWakeWord v0.5.1 | Apache-2.0 |
| `wakewords/hey_jarvis_v0.1.onnx` | "hey jarvis" classifier (placeholder) | openWakeWord v0.5.1 | **CC BY-NC-SA 4.0 (non-commercial)** |
| `vad/silero_vad.onnx` | voice activity detection (v5) | snakers4/silero-vad | MIT |

## Wake words

Every `*.onnx` file in `wakewords/` is loaded as a separate wake word. Its label is the file
name without `.onnx` and without a `_vX.Y` version suffix (`hey_jarvis_v0.1.onnx` → `hey_jarvis`).
Per-label thresholds go in the config (`wakeThresholds`).

The pretrained `hey_jarvis` model is a stand-in: it only reacts to "hey jarvis".
The real "Jav" model (`jav`, `javy`, `jav jav`, `jarvis` as positives) has to be trained with
openWakeWord's training pipeline (synthetic TTS clips + negative data), then dropped in here as
`wakewords/jav.onnx`. See `training/` once it exists, and CLAUDE.md → "Custom wake word".
