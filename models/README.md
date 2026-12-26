# Models

Run `scripts/fetch-models.sh` to download them (they are not committed).

| File | What | Source | License |
|---|---|---|---|
| `openwakeword/melspectrogram.onnx` | audio → mel spectrogram | openWakeWord v0.5.1 | Apache-2.0 |
| `openwakeword/embedding_model.onnx` | mel → 96-d speech embedding | openWakeWord v0.5.1 | Apache-2.0 |
| `wakewords/jav.onnx` | **"Jav" / "Javy" / "Jav jav" / "Jarvis"** classifier, committed | ours: `training/train_jav.py` | this repo |
| `wakewords/hey_jarvis_v0.1.onnx` | "hey jarvis" (optional, `fetch-models.sh --with-hey-jarvis`) | openWakeWord v0.5.1 | **CC BY-NC-SA 4.0 (non-commercial)** |
| `vad/silero_vad.onnx` | voice activity detection (v5) | snakers4/silero-vad | MIT |

## Wake words

Every `*.onnx` file in `wakewords/` is loaded as a separate wake word. Its label is the file
name without `.onnx` and without a `_vX.Y` version suffix (`hey_jarvis_v0.1.onnx` → `hey_jarvis`).
Per-label thresholds go in the config (`wakeThresholds`).

`jav.onnx` is trained on synthetic speech (see `training/README.md`). Default threshold **0.7** (lowered from 0.8 after a live test: easier to trigger)
(`wakeThresholds` in the config). Measured as the streaming detector sees it (every 80 ms window as the
word passes), on 104 voices never seen in training:

| threshold | wake words caught | near-misses accepted ("Java", "jaw", "job", …) | false wakes / hour of real audio |
|---|---|---|---|
| **0.7** | **90 %** | **3.7 %** | **1.9** |
| 0.8 | 85 % | 2.5 % | 1.25 |
| 0.9 | 77 % | 1.8 % | 0.6 |

The false-wake rate is measured on only 1.6 h of audio, so treat it as rough. In the desktop app
(`--wav training/out/test_*.wav`): 38/40 wake words detected, 0/40 near-misses.

`jamey.onnx` (Jamey, Jamy, Jay; off until switched on) at its threshold **0.6**, 104 unseen voices: **77 %** caught,
**6.8 %** look-alikes accepted (James, Jane, Amy, "the letter J", "okay", …), ~4.4 false wakes per hour of real audio.
"Jay" alone is short and close to everyday sounds, so it trails "Jav".
