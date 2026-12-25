#!/usr/bin/env bash
# Downloads the ONNX models into ./models (used by desktop directly and packaged into the Android APK).
set -euo pipefail
cd "$(dirname "$0")/.."
OWW=https://github.com/dscripka/openWakeWord/releases/download/v0.5.1
SILERO=https://github.com/snakers4/silero-vad/raw/master/src/silero_vad/data/silero_vad.onnx

fetch() { # url dest
  if [[ -s "$2" ]]; then echo "✓ $2"; return; fi
  mkdir -p "$(dirname "$2")"
  echo "↓ $2"
  curl -fsSL --retry 3 -o "$2.part" "$1" && mv "$2.part" "$2"
}

fetch "$OWW/melspectrogram.onnx"   models/openwakeword/melspectrogram.onnx
fetch "$OWW/embedding_model.onnx"  models/openwakeword/embedding_model.onnx
# models/wakewords/jav.onnx is ours and committed. The pretrained "hey jarvis" model is
# non-commercial (CC BY-NC-SA 4.0): only on request.
if [[ "${1:-}" == "--with-hey-jarvis" ]]; then
  fetch "$OWW/hey_jarvis_v0.1.onnx" models/wakewords/hey_jarvis_v0.1.onnx
fi
fetch "$SILERO"                    models/vad/silero_vad.onnx
echo "Models ready in ./models"
