# Voice activation ⇄ VPU protocol (v0.1)

All JSON, UTF-8. Times are Unix epoch milliseconds.

## Events: voice activation → VPU

`POST {vpuEventUrl}` (default `http://127.0.0.1:7710/vpu/events`), `Content-Type: application/json`,
optional `Authorization: Bearer {vpuAuthToken}`. Any 2xx = delivered. `wake` is retried once.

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
  "controlUrl": "http://127.0.0.1:7701",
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

## Control API: VPU / brain → voice activation

Base `http://{controlHost}:{controlPort}` (default `127.0.0.1:7701`). If `controlToken` is set, every
route except `/health` needs `Authorization: Bearer {controlToken}`.

| method & path | what | response |
|---|---|---|
| `GET /health` | liveness | `ok` |
| `GET /status` | current state | Status |
| `POST /session/wake` | open a session without the wake word | Status |
| `POST /session/extend?ms=30000` (or body `{"ms":30000}`) | keep the session open at least this long from now (capped at `maxExtendMs`). Brain calls it while thinking/speaking | Status; **409** if no session |
| `POST /session/end` | close the session now | Status |
| `GET /audio/recent?ms=20000` | last N ms of audio (≤ `recentAudioSeconds`), WAV 16 kHz mono s16 | `audio/wav` |

Status:
```json
{"module":"jav-vpu-voiceactivation","version":"0.1.0","deviceId":"…","running":true,
 "state":"CONTINUATION","sessionId":"…","keyword":"jav","now":…,"sessionStartedAt":…,
 "lastSpeechAt":…,"continuationDeadline":…,"extendedUntil":…,"wakeModels":["jav"],"vad":"Silero VAD v5"}
```
Null fields are omitted.

## Typical flow
1. `wake` arrives → VPU immediately `GET /audio/recent?ms=…` for the speech before and including the wake word.
2. VPU transcribes, decides whether it was addressed to Jav and by whom, and hands it to the brain.
3. Brain needs time → `POST /session/extend?ms=…`. Done and not expecting a reply → `POST /session/end`.
4. Otherwise `speech_end` → up to 60 s of continuation → `sleep` (TIMEOUT).
