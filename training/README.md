# Training the "Jav" wake word

`train_jav.py` trains `jav.onnx`, a classifier on top of openWakeWord's frozen feature models.
It plugs straight into `models/wakewords/` (input `[1, 16, 96]` embeddings, output `[1, 1]` score).

**Positives**, pronounced "Jahv" (/dʒɑːv/, like the start of "Java"): *Jav*, *Javy*, *Jav jav*, *Jarvis*,
*Jahvis*. Alone or at the end of a phrase ("can you skip this, Jav?"). The text is spelled "Jahv" so
espeak says /dʒɑːv/ and not /dʒæv/.

**Negatives**
- near-misses from TTS: *Java, jab, have, Dave, Travis, Mavis, gravy, javelin, …*, alone and in sentences
- everyday TTS speech, including clips cut off mid-word
- noise-only clips
- openWakeWord's `validation_set_features.npy`: ~10.7 h of real speech, music and noise as embeddings.
  80 % is used for training and 20 % is held out to measure false accepts per hour.

**Augmentation:** synthetic reverb (RT60 0.15–0.8 s), EQ, white/pink/brown noise at 0–30 dB SNR,
background babble, gain of −30…−1 dBFS, and Piper speaker (904 LibriTTS-R voices), speed and
noise variation.

**Streaming-aware:** the detector scores a sliding window every 80 ms, so negatives are trained at every
position as they pass through the window (from 0.4 s before the word ends to 1.2 s after). Positives are
labeled only 0–320 ms after the word ends. A test clip counts as detected if any window fires.
Hard-negative mining: every 3 epochs, the 20 k real-audio windows scoring highest get oversampled.

**Evaluation** uses 104 speakers that are never seen in training. The real-audio stream is split
70/15/15 into train / validation (checkpoint and threshold selection) / test (reported).
Results: `../models/README.md`.

## Run
```bash
cd training
python3 -m venv .venv && . .venv/bin/activate
pip install numpy scipy onnxruntime onnx piper-tts
pip install torch --index-url https://download.pytorch.org/whl/cpu
# data (≈ 250 MB):
mkdir -p data/voices
H=https://huggingface.co
curl -L -o data/voices/en_US-libritts_r-medium.onnx      $H/rhasspy/piper-voices/resolve/main/en/en_US/libritts_r/medium/en_US-libritts_r-medium.onnx
curl -L -o data/voices/en_US-libritts_r-medium.onnx.json $H/rhasspy/piper-voices/resolve/main/en/en_US/libritts_r/medium/en_US-libritts_r-medium.onnx.json
curl -L -o data/validation_set_features.npy             $H/datasets/davidscripka/openwakeword_features/resolve/main/validation_set_features.npy
python train_jav.py all          # or: generate | features | train
cp out/jav.onnx ../models/wakewords/jav.onnx
```
CPU only. About 15 min on a 20-thread machine. Outputs: `out/jav.onnx`, `out/report.json`
(threshold sweep), and `out/test_positives.wav` / `out/test_near_misses.wav` (held-out speakers, for
an end-to-end test: `./gradlew :app-desktop:run --args="--wav training/out/test_positives.wav"`).

## Improving it
- **Your own voice matters most.** Real recordings of the owner (20–50 × each variant, different rooms
  and distances) beat thousands of TTS clips. TODO (later): do this **in the app**, not with a script here:
  an enrollment screen records the owner saying each variant, then fine-tunes the classifier on-device
  on top of the generic model (only the small classifier head; the openWakeWord feature models stay
  frozen). Until then, the shipped `jav.onnx` is the generic model trained here.
- The full 17 GB ACAV100M negative feature set (`openwakeword_features_ACAV100M_2000_hrs_16bit.npy`)
  lowers false accepts a lot. It was skipped for now to save the download.
- "Javy" (JAH-vee) and "Java" (JAH-vuh) are acoustically very close: expect Java to be the main false trigger.
