# Voice activation ⇄ VPU protocol (v0.1)

All JSON, UTF-8. Times are Unix epoch milliseconds.

## One WebSocket, opened by voice activation

Voice activation connects to the VPU at `{vpuUrl}` (default `ws://127.0.0.1:7710/va`) and keeps the socket open,
reconnecting with backoff. Everything goes over it; voice activation has no port of its own any more (7701 is gone).

| direction | message |
|---|---|
| VA → VPU | `{"type":"hello","deviceId":"…"}` right after connecting |
| VA → VPU | `{"type":"event","payload":{…event below…}}` for every session change, in order |
| VPU → VA | `{"type":"audio","id":7,"ms":20000}`: the last `ms` of audio (≤ `recentAudioSeconds`) |
| VA → VPU | binary reply: 8 bytes `id` (big-endian) + 16-bit little-endian PCM, 16 kHz mono, ending when VA answered |
| VPU → VA | `{"type":"extend","ms":30000}` keep the session open at least this long (≤ `maxExtendMs`); from the brain |
| VPU → VA | `{"type":"end"}` close the session now; `{"type":"wake"}` open one without the wake word |

Events queued while the VPU is away are sent on reconnect (the newest 64). Audio still only lives in RAM and only
goes to the VPU that asks for it.

Event payload:

```json
{
  "event": "wake",
  "sessionId": "f8c40b40ae26",
  "deviceId": "codrut-desktop",
  "timestamp": 1798198186721,
  "state": "ACTIVE",
  "source": "WAKEWORD",
  "keyword": "jav",
  "score": 0.97,
  "rewake": false,
  "recentAudioMs": 20000
}
```

| event | when | extra fields |
|---|---|---|
| `wake` | wake word (or API/manual wake). `rewake: true` if said again inside an open session | `source` (WAKEWORD/MANUAL/API), `keyword`, `score`, `rewake`, `recentAudioMs` |
| `speech_end` | user silent for `speechEndSilenceMs` → CONTINUATION | `continuationDeadline` |
| `speech_resume` | user talks again during CONTINUATION | |
| `extended` | brain extended the session | `extendedUntil` |
| `sleep` | session closed | `reason`: TIMEOUT, MAX_DURATION, ENDED_BY_API, ENDED_MANUALLY, STOPPED |

States: `LISTENING` (asleep), `ACTIVE` (user talking), `CONTINUATION` (silent, still open for follow-ups).

## Typical flow
1. `wake` arrives → the VPU asks for the audio (`{"type":"audio"}`) for the speech before and including the wake word.
2. VPU transcribes and pushes it to the brain (its own WebSocket, Jav-Brain/PROTOCOL.md).
3. Brain needs time → `extend`; the owner closed the conversation → `end`. Both travel brain → VPU → VA.
4. Otherwise `speech_end` → up to 20 s of continuation (`continuationWindowMs`) → `sleep` (TIMEOUT).
