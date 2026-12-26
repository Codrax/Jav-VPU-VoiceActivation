#!/usr/bin/env python3
"""Train the "Jav" wake-word classifier for openWakeWord-style pipelines.

    python train_jav.py generate   # Piper TTS: positives, near-miss negatives, general speech
    python train_jav.py features   # augment + compute openWakeWord embeddings
    python train_jav.py train      # train, evaluate, export out/jav.onnx
    python train_jav.py all

Positives (pronounced "Jahv", /dʒɑːv/): "Jav", "Javy", "Jav jav", "Jarvis" (+ British "Jahvis"),
alone or at the end of a phrase ("can you skip this, Jav?"). The model fires when the 1.28 s window
ends just after the wake word, which is how the streaming detector sees it.

The output takes [1, 16, 96] openWakeWord embeddings and returns [1, 1] scores: a drop-in for
models/wakewords/jav.onnx.
"""
import json
import multiprocessing as mp
import pickle
import random
import sys
import time
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
DATA = HERE / "data"
OUT = HERE / "out"
MODELS = HERE.parent / "models"
VOICE = DATA / "voices" / "en_US-libritts_r-medium.onnx"
SR = 16_000
CANVAS = 36_000          # 2.25 s: enough mel frames for 16 embeddings
N_FEAT = 16
TEST_SPEAKERS = range(800, 904)   # held out: never seen in training

# ---------------------------------------------------------------- texts
# Spellings chosen so espeak says /dʒɑːv/ ("Jahv", like the start of "Java").
WAKE = [("Jahv", 0.35), ("Jahvy", 0.2), ("Jahv jahv", 0.15), ("Jarvis", 0.2), ("Jahvis", 0.1)]
PREFIXES = ["hey ", "ok ", "yo ", "hi ", "so ", "um ", "please ", "thanks ", "can you change this song ",
            "turn it up ", "what time is it ", "skip this ", "are you there ", "what's the weather ",
            "turn off the lights ", "play some music ", "how are you ", "listen "]
END_PUNCT = ["", ".", "!", "?"]

NEAR_MISS = ["Java", "jab", "have", "jaw", "job", "jog", "Dave", "calve", "suave", "lava", "guava", "garb",
             "jar", "jars", "Jaffa", "javelin", "Jacques", "Josh", "Jack", "jazz", "Jeff", "Jove", "Jeeves",
             "Gav", "Gavin", "harvest", "Marvin", "Mavis", "Travis", "Davis", "carving", "starving", "nervous",
             "service", "mauve", "Slav", "father", "jive", "drive", "Java Java", "have have", "jab jab",
             "Avi", "Ivy", "Harv", "Jar", "Garvey", "Navy", "gravy", "Chavez", "Jarred", "Jago", "Jarrah",
             "Ja", "yeah", "Jah", "Jovi", "jobs", "Javert", "lavish", "ravish", "starve", "carve", "Halve",
             "Rav", "Shav", "Zav", "Bob", "job done", "Jarvis Cocker said", "Java beans"]
NEAR_MISS_SENTENCES = [
    "I was coding in Java", "pass me a cup of java", "that's a nice jab", "do you have", "my friend Dave",
    "call Travis", "ask Mavis", "talk to Marvin", "send it to Davis", "the lava", "I love guava",
    "drop it in the jar", "it's a great job", "let's go for a jog", "they really have", "close your jaw",
    "he threw the javelin", "pour some gravy", "join the navy", "what a mauve", "time to harvest",
    "I'm starving", "I feel nervous", "customer service", "thanks Jeff", "hello Jack", "that's jazz",
    "my dad and father", "we drive", "learning Java", "Java and JavaScript", "you have to",
]

GENERAL = [
    "what's for dinner tonight", "I think it's going to rain", "can you pass the salt", "the meeting starts at ten",
    "let's watch a movie", "where did I put my keys", "the dog needs a walk", "I'll call you back later",
    "that was a great game", "we should go to the beach", "my phone is almost dead", "turn left at the corner",
    "the coffee is too hot", "she's coming over tomorrow", "this song is really good", "I can't find the remote",
    "the train is late again", "do you want some tea", "we're out of milk", "happy birthday to you",
    "the weather is nice today", "I need to finish this report", "he plays guitar every night", "open the window",
    "it's way too loud in here", "what time does the store close", "I'm going to bed", "the kids are asleep",
    "let me check my calendar", "how much does it cost", "I forgot my password again", "the car won't start",
    "dinner will be ready soon", "can you hear me", "it's my turn now", "pick up some bread", "good morning everyone",
    "thank you so much", "I don't know about that", "well that's interesting", "we'll see what happens",
    "the printer is broken", "send me the file", "the movie was too long", "let's try again", "hold on a second",
    "nice to meet you", "are you serious", "I'm almost there", "be careful on the stairs", "call your mother",
]
VOCAB = ("the a and to of in is it you that he was for on are with as I his they be at one have this from or had "
         "by hot word but what some we can out other were all there when up use your how said an each she which do "
         "their time if will way about many then them write would like so these her long make thing see him two "
         "has look more day could go come did number sound no most people my over know water than call first who "
         "may down side been now find any new work part take get place made live where after back little only round "
         "man year came show every good me give our under name very through just form sentence great think say help "
         "low line differ turn cause much mean before move right boy old too same tell does set three want air well "
         "also play small end put home read hand port large spell add even land here must big high such follow act "
         "why ask men change went light kind off need house picture try us again animal point mother world near "
         "build self earth father head stand own page should country found answer school grow study still learn "
         "plant cover food sun four between state keep eye never last let thought city tree cross farm hard start "
         "might story saw far sea draw left late run while press close night real life few north open seem together "
         "next white children begin got walk example ease paper group always music those both mark often letter "
         "until mile river car feet care second book carry took science eat room friend began idea fish mountain "
         "stop once base hear horse cut sure watch color face wood main enough plain girl usual young ready above "
         "ever red list though feel talk bird soon body dog family direct pose leave song measure door product").split()


# ---------------------------------------------------------------- other wake words
# JAV_WAKE=janette python train_jav.py all  → specs/janette.json overrides the texts above; its clips, features and
# out/janette.onnx live in data/janette/ and out/janette/ (the "jav" files stay where they are).
import os
LABEL = os.environ.get("JAV_WAKE", "jav")
WORK, WORK_OUT = DATA, OUT
if LABEL != "jav":
    _spec = json.loads((HERE / "specs" / f"{LABEL}.json").read_text())
    WAKE = [tuple(w) for w in _spec["wake"]]
    NEAR_MISS = _spec["near_miss"]
    NEAR_MISS_SENTENCES = _spec.get("near_miss_sentences", NEAR_MISS_SENTENCES)
    WORK, WORK_OUT = DATA / LABEL, OUT / LABEL
    WORK.mkdir(parents=True, exist_ok=True); WORK_OUT.mkdir(parents=True, exist_ok=True)


def pick_wake(rng):
    r, acc = rng.random(), 0.0
    for w, p in WAKE:
        acc += p
        if r < acc:
            return w
    return WAKE[0][0]


def positive_text(rng):
    w = pick_wake(rng)
    text = (rng.choice(PREFIXES) + w) if rng.random() < 0.5 else w
    if text[0].islower() and rng.random() < 0.5:
        text = text[0].upper() + text[1:]
    return text + rng.choice(END_PUNCT)


def near_miss_text(rng):
    r = rng.random()
    if r < 0.5:
        t = rng.choice(NEAR_MISS)
    elif r < 0.75:
        t = rng.choice(PREFIXES) + rng.choice(NEAR_MISS)
    else:
        t = rng.choice(NEAR_MISS_SENTENCES)
    return t + rng.choice(END_PUNCT)


def general_text(rng):
    if rng.random() < 0.6:
        return rng.choice(GENERAL) + rng.choice(END_PUNCT)
    return " ".join(rng.choice(VOCAB) for _ in range(rng.randint(2, 9))) + "."


# ---------------------------------------------------------------- generate
_voice = None


def _init_worker():
    global _voice
    import warnings
    warnings.filterwarnings("ignore")
    import onnxruntime as ort
    from piper_tts import PiperVoice
    _voice = PiperVoice.load(str(VOICE))
    # One thread per worker: the pool already uses every core.
    so = ort.SessionOptions()
    so.intra_op_num_threads = 1
    so.inter_op_num_threads = 1
    _voice.session = ort.InferenceSession(str(VOICE), so, providers=["CPUExecutionProvider"])


def _synth(task):
    from piper_tts import SynthesisConfig
    from scipy.signal import resample_poly
    kind, text, speaker, ls, ns, nw = task
    cfg = SynthesisConfig(speaker_id=speaker, length_scale=ls, noise_scale=ns, noise_w_scale=nw)
    audio = np.concatenate([c.audio_float_array for c in _voice.synthesize(text, cfg)])
    audio = resample_poly(audio, 320, 441).astype(np.float32)   # 22.05 kHz → 16 kHz
    # Trim leading/trailing silence so alignment is controlled later.
    env = np.convolve(np.abs(audio), np.ones(160) / 160, mode="same")
    idx = np.where(env > 0.02 * env.max())[0]
    if len(idx):
        audio = audio[max(0, idx[0] - 160): idx[-1] + 320]
    return kind, text, speaker, audio


def generate(n_pos=8000, n_near=8000, n_gen=5000, n_test=600):
    rng = random.Random(1234)
    train_spk = [s for s in range(904) if s not in TEST_SPEAKERS]
    test_spk = list(TEST_SPEAKERS)

    def params(spk_pool):
        return rng.choice(spk_pool), rng.uniform(0.8, 1.5), rng.uniform(0.4, 0.9), rng.uniform(0.5, 1.0)

    tasks = []
    for kind, n, text_fn, pool in [("pos", n_pos, positive_text, train_spk), ("near", n_near, near_miss_text, train_spk),
                                   ("gen", n_gen, general_text, train_spk), ("pos_test", n_test, positive_text, test_spk),
                                   ("near_test", n_test, near_miss_text, test_spk), ("gen_test", n_test // 2, general_text, test_spk)]:
        tasks += [(kind, text_fn(rng), *params(pool)) for _ in range(n)]

    DATA.mkdir(exist_ok=True)
    t0 = time.time()
    out = {}
    with mp.Pool(max(1, mp.cpu_count() - 2), initializer=_init_worker) as pool:
        for i, (kind, text, spk, audio) in enumerate(pool.imap_unordered(_synth, tasks, chunksize=16)):
            out.setdefault(kind, []).append((text, spk, audio))
            if (i + 1) % 2000 == 0:
                print(f"  {i + 1}/{len(tasks)} clips · {time.time() - t0:.0f}s", flush=True)
    with open(WORK / "clips.pkl", "wb") as f:
        pickle.dump(out, f)
    print("generated:", {k: len(v) for k, v in out.items()}, f"in {time.time() - t0:.0f}s")


# ---------------------------------------------------------------- augmentation
def colored_noise(rng, n, kind):
    white = rng.standard_normal(n).astype(np.float32)
    if kind == "white":
        return white
    spec = np.fft.rfft(white)
    f = np.maximum(np.fft.rfftfreq(n), 1.0 / n)
    spec /= f ** (0.5 if kind == "pink" else 1.0)
    x = np.fft.irfft(spec, n).astype(np.float32)
    return x / (np.std(x) + 1e-9)


def reverb(rng, x):
    from scipy.signal import fftconvolve
    rt60 = rng.uniform(0.15, 0.8)
    n = int(rt60 * SR)
    t = np.arange(n)
    rir = rng.standard_normal(n).astype(np.float32) * np.exp(-6.9 * t / n)
    rir[0] = 1.0 / rng.uniform(0.3, 1.0)
    rir /= np.sqrt(np.sum(rir ** 2))
    wet = fftconvolve(x, rir)[: len(x) + n // 2]
    return wet.astype(np.float32)


def eq(rng, x):
    from scipy.signal import butter, lfilter
    if rng.random() < 0.5:
        b, a = butter(2, rng.uniform(2500, 7000) / (SR / 2), "low")
    else:
        b, a = butter(2, rng.uniform(100, 400) / (SR / 2), "high")
    return lfilter(b, a, x).astype(np.float32)


def rms(x):
    return float(np.sqrt(np.mean(x ** 2) + 1e-12))


def place(rng, speech, babble_pool, length, end):
    """Put a clip on a canvas so it ends at sample `end`, with noise/babble/reverb. Returns int16-scale float32."""
    s = speech.copy()
    if rng.random() < 0.5:
        s = reverb(rng, s)[: len(s) + int(0.15 * SR)]
    if rng.random() < 0.3:
        s = eq(rng, s)
    canvas = np.zeros(length, np.float32)
    start = end - len(s)
    if start < 0:
        s, start = s[-end:], 0
    if len(s):
        canvas[start:end] += s / (rms(s) + 1e-9) * 0.1

    r = rng.random()
    if r < 0.55:      # stationary noise at 0–30 dB SNR
        noise = colored_noise(rng, length, rng.choice(["white", "pink", "brown"]))
        canvas += noise * 0.1 / 10 ** (rng.uniform(0, 30) / 20)
    elif r < 0.8:     # background speech (babble) 8–25 dB below
        b = babble_pool[rng.integers(len(babble_pool))][2]
        b = np.resize(b, length) if len(b) < length else b[:length]
        canvas += b / (rms(b) + 1e-9) * 0.1 / 10 ** (rng.uniform(8, 25) / 20)
    canvas += rng.standard_normal(length).astype(np.float32) * 1e-4   # dither
    peak = np.max(np.abs(canvas)) + 1e-9
    canvas *= 10 ** (rng.uniform(-30, -1) / 20) / peak
    return canvas * 32767.0


# ---------------------------------------------------------------- features (openWakeWord)
class OwwFeatures:
    def __init__(self):
        import onnxruntime as ort
        so = ort.SessionOptions()
        so.intra_op_num_threads = 1
        so.inter_op_num_threads = 1
        self.mel = ort.InferenceSession(str(MODELS / "openwakeword/melspectrogram.onnx"), so, providers=["CPUExecutionProvider"])
        self.emb = ort.InferenceSession(str(MODELS / "openwakeword/embedding_model.onnx"), so, providers=["CPUExecutionProvider"])
        self.mel_in = self.mel.get_inputs()[0].name
        self.emb_in = self.emb.get_inputs()[0].name

    def all_windows(self, audio_i16):
        """Every 16-embedding window the streaming detector would see.
        Returns (windows (W, 16, 96), end sample of each window in the audio)."""
        mel = self.mel.run(None, {self.mel_in: audio_i16[None, :].astype(np.float32)})[0].squeeze()
        mel = mel / 10 + 2
        n_emb = (mel.shape[0] - 76) // 8 + 1
        batch = np.stack([mel[8 * j: 8 * j + 76] for j in range(n_emb)])[..., None].astype(np.float32)
        emb = self.emb.run(None, {self.emb_in: batch})[0].reshape(n_emb, 96)
        windows = np.lib.stride_tricks.sliding_window_view(emb, N_FEAT, axis=0).transpose(0, 2, 1)
        ends = (8 * np.arange(N_FEAT - 1, n_emb) + 76) * 160
        return windows, ends


_feat = None
_clips = None
LONG = CANVAS + int(1.5 * SR)   # room for the word to slide through the window
POS_AFTER = (0.0, 0.32)         # positive: window ends 0–320 ms after the wake word ends
NEG_SPAN = (-0.4, 1.2)          # negatives/tests: every window from 0.4 s before to 1.2 s after


def _init_feat(clips):
    global _feat, _clips
    _feat = OwwFeatures()
    _clips = clips


def _feature_job(job):
    kind, idx, seed = job
    rng = np.random.default_rng(seed)
    speech = np.zeros(10, np.float32) if kind == "noise" else _clips[kind][idx][2]
    if kind.startswith("gen") and rng.random() < 0.5:
        end = int(rng.uniform(0.3, 1.0) * LONG)          # anywhere, possibly cut off
    else:
        end = CANVAS + int(rng.uniform(-0.1, 0.1) * SR)
    windows, ends = _feat.all_windows(place(rng, speech, _clips["gen"], LONG, end))
    rel = (ends - end) / SR
    if kind == "pos":
        sel = (rel >= POS_AFTER[0]) & (rel <= POS_AFTER[1])
    else:
        sel = (rel >= NEG_SPAN[0]) & (rel <= NEG_SPAN[1])
    w = windows[sel]
    if kind in ("near", "gen", "noise") and len(w) > 8:
        w = w[rng.choice(len(w), 8, replace=False)]
    return kind, w.astype(np.float16)


def features():
    with open(WORK / "clips.pkl", "rb") as f:
        clips = pickle.load(f)
    reps = {"pos": 3, "near": 2, "gen": 1, "pos_test": 1, "near_test": 1, "gen_test": 1}
    jobs, seed = [], 0
    for kind, n in reps.items():
        for i in range(len(clips[kind])):
            for _ in range(n):
                seed += 1
                jobs.append((kind, i, seed))
    for _ in range(2000):
        seed += 1
        jobs.append(("noise", 0, seed))
    t0 = time.time()
    feats, groups = {}, {}
    with mp.Pool(max(1, mp.cpu_count() - 2), initializer=_init_feat, initargs=(clips,)) as pool:
        for i, (kind, w) in enumerate(pool.imap_unordered(_feature_job, jobs, chunksize=32)):
            feats.setdefault(kind, []).append(w)
            # Test clips keep their windows grouped: a clip counts as detected if ANY window fires.
            groups.setdefault(kind, []).append(np.full(len(w), len(groups.get(kind, [])), np.int32))
            if (i + 1) % 10000 == 0:
                print(f"  {i + 1}/{len(jobs)} clips · {time.time() - t0:.0f}s", flush=True)
    arrays = {k: np.concatenate(v) for k, v in feats.items()}
    arrays.update({f"{k}_group": np.concatenate(v) for k, v in groups.items() if k.endswith("_test")})
    np.savez(WORK / "features.npz", **arrays)
    print("features:", {k: len(v) for k, v in arrays.items() if not k.endswith("_group")}, f"in {time.time() - t0:.0f}s")
    write_test_streams(clips)


def write_test_streams(clips):
    """Long WAVs of held-out speakers for an end-to-end test in the app (--wav)."""
    import wave
    rng = np.random.default_rng(7)
    OUT.mkdir(exist_ok=True)
    for kind, name in [("pos_test", "test_positives.wav"), ("near_test", "test_near_misses.wav")]:
        parts, texts = [], []
        for i in rng.choice(len(clips[kind]), 40, replace=False):
            text, _, a = clips[kind][i]
            a = a / (np.max(np.abs(a)) + 1e-9) * 0.5
            parts += [a, np.zeros(int(3.0 * SR), np.float32)]
            texts.append(text)
        audio = np.concatenate(parts)
        audio += rng.standard_normal(len(audio)).astype(np.float32) * 1e-3
        with wave.open(str(WORK_OUT / name), "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
            w.writeframes((np.clip(audio, -1, 1) * 32767).astype(np.int16).tobytes())
        (WORK_OUT / (name + ".txt")).write_text("\n".join(texts) + "\n")
    print("test streams written to", OUT)


# ---------------------------------------------------------------- train
def build_model():
    import torch.nn as nn
    return nn.Sequential(
        nn.Flatten(),
        nn.Linear(N_FEAT * 96, 128), nn.LayerNorm(128), nn.ReLU(), nn.Dropout(0.2),
        nn.Linear(128, 128), nn.LayerNorm(128), nn.ReLU(), nn.Dropout(0.2),
        nn.Linear(128, 1), nn.Sigmoid(),
    )


def false_accepts_per_hour(model, stream, thr, batch=8192):
    """Score every 80 ms step of a continuous embedding stream; count triggers (2 s refractory)."""
    import torch
    windows = torch.from_numpy(stream).unfold(0, N_FEAT, 1).transpose(1, 2)  # (N, 16, 96)
    scores = []
    with torch.no_grad():
        for i in range(0, len(windows), batch):
            scores.append(model(windows[i:i + batch].float()).squeeze(1))
    s = torch.cat(scores).numpy()
    count, last = 0, -10_000
    for i in np.where(s >= thr)[0]:
        if i - last >= 25:
            count += 1
            last = i
    hours = len(stream) * 0.08 / 3600
    return count / hours, s


def score_windows(model, windows, batch=16384):
    """Scores in eval mode; restores the previous mode."""
    import torch
    was_training = model.training
    model.eval()
    out = []
    with torch.no_grad():
        for i in range(0, len(windows), batch):
            out.append(model(windows[i:i + batch]).squeeze(1))
    model.train(was_training)
    return torch.cat(out)


def train(epochs=40, steps=300, seed=0, max_fa_per_hour=1.0):
    import torch
    import torch.nn as nn
    torch.manual_seed(seed)
    rng = np.random.default_rng(seed)
    f = np.load(WORK / "features.npz")
    pos, near, gen, noise = (torch.from_numpy(f[k].astype(np.float32)) for k in ["pos", "near", "gen", "noise"])
    stream = np.load(DATA / "validation_set_features.npy").astype(np.float32)
    # 70 % train / 15 % validation (checkpoint selection) / 15 % test (reported only).
    a, b = int(len(stream) * 0.70), int(len(stream) * 0.85)
    stream_train = torch.from_numpy(stream[:a]).unfold(0, N_FEAT, 1).transpose(1, 2)  # view, no copy
    stream_val, stream_test = stream[a:b], stream[b:]
    neg_tts = torch.cat([near, gen, noise])
    is_near = torch.cat([torch.ones(len(near)), torch.zeros(len(gen) + len(noise))])
    hours = lambda x: len(x) * 0.08 / 3600
    print(f"train: pos {len(pos)}, near-miss {len(near)}, speech {len(gen)}, noise {len(noise)}, "
          f"stream {hours(stream[:a]):.1f} h · val {hours(stream_val):.1f} h · test {hours(stream_test):.1f} h")

    model = build_model()
    opt = torch.optim.AdamW(model.parameters(), lr=1e-3, weight_decay=1e-3)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=2e-3, total_steps=epochs * steps)
    bce = nn.BCELoss(reduction="none")
    tests = {k: (torch.from_numpy(f[k].astype(np.float32)), f[k + "_group"]) for k in ["pos_test", "near_test", "gen_test"]}
    hard = torch.empty(0, dtype=torch.long)

    def clip_max(x, groups):
        sc = score_windows(model, x).numpy()
        m = np.full(groups.max() + 1, -1.0)
        np.maximum.at(m, groups, sc)
        return m

    def evaluate(thr, streamset):
        model.eval()
        r = {k: float((clip_max(x, g) >= thr).mean()) for k, (x, g) in tests.items()}
        fph, _ = false_accepts_per_hour(model, streamset, thr)
        model.train()
        return r["pos_test"], r["near_test"], r["gen_test"], fph

    def operating_point():
        """Best recall among thresholds whose validation false-accept rate is acceptable."""
        best_pt = None
        for thr in [0.5, 0.6, 0.7, 0.8, 0.85, 0.9, 0.95, 0.98]:
            rec, near_fa, gen_fa, fph = evaluate(thr, stream_val)
            if fph <= max_fa_per_hour:
                sc = rec - 2 * near_fa - 2 * gen_fa
                if best_pt is None or sc > best_pt[0]:
                    best_pt = (sc, thr, rec, near_fa, fph)
        return best_pt

    best, best_state, best_thr = -1e9, None, 0.5
    for epoch in range(epochs):
        neg_w = 1.0 + 9.0 * epoch / max(1, epochs - 1)
        # Hard-negative mining: real-audio windows the model currently scores highest.
        if epoch >= 4 and epoch % 3 == 1:
            s = score_windows(model, stream_train)
            hard = torch.topk(s, 20_000).indices
        for _ in range(steps):
            ip = rng.integers(len(pos), size=256)
            it = rng.integers(len(neg_tts), size=256)
            iw = torch.from_numpy(rng.integers(len(stream_train), size=512))
            if len(hard):
                iw[:192] = hard[torch.from_numpy(rng.integers(len(hard), size=192))]
            x = torch.cat([pos[ip], neg_tts[it], stream_train[iw]])
            y = torch.cat([torch.ones(256), torch.zeros(768)])
            w = torch.cat([torch.ones(256), neg_w * (1 + 2 * is_near[it]), neg_w * torch.ones(512)])
            x = x + 0.5 * torch.randn_like(x)
            loss = (bce(model(x).squeeze(1), y) * w).mean()
            opt.zero_grad()
            loss.backward()
            opt.step()
            sched.step()
        if epoch >= 7 and (epoch + 1) % 2 == 0:
            pt = operating_point()
            mark = ""
            if pt and pt[0] > best:
                best, best_thr, mark = pt[0], pt[1], " *"
                best_state = {k: v.clone() for k, v in model.state_dict().items()}
            desc = (f"thr {pt[1]:.2f}: recall {pt[2]:.3f} · near-miss FA {pt[3]:.3f} · val {pt[4]:.2f} FA/h"
                    if pt else f"no threshold reaches {max_fa_per_hour} FA/h")
            print(f"epoch {epoch + 1:3d} loss {loss.item():.4f} | {desc}{mark}", flush=True)

    if best_state is None:
        best_state = model.state_dict()
    print(f"\nselected threshold on validation: {best_thr}")
    tests_stream = stream_test
    model.load_state_dict(best_state)
    model.eval()
    OUT.mkdir(exist_ok=True)
    report = {}
    print("threshold sweep (held-out speakers / held-out TEST stream):")
    report["selected_threshold"] = best_thr
    for thr in [0.3, 0.5, 0.6, 0.7, 0.8, 0.85, 0.9, 0.95, 0.98]:
        rec, near_fa, gen_fa, fph = evaluate(thr, tests_stream)
        report[str(thr)] = dict(recall=rec, near_miss_fa=near_fa, speech_fa=gen_fa, fa_per_hour=fph)
        print(f"  thr {thr:.1f}: recall {rec:.3f} · near-miss FA {near_fa:.3f} · speech FA {gen_fa:.3f} · {fph:.2f} FA/h")
    (WORK_OUT / "report.json").write_text(json.dumps(report, indent=2))
    export(model)
    return report


def export(model):
    import torch
    path = WORK_OUT / f"{LABEL}.onnx"
    dummy = torch.zeros(1, N_FEAT, 96)
    try:
        torch.onnx.export(model, dummy, str(path), input_names=["input"], output_names=["score"],
                          dynamic_axes={"input": {0: "batch"}, "score": {0: "batch"}}, opset_version=17, dynamo=False)
    except TypeError:
        torch.onnx.export(model, dummy, str(path), input_names=["input"], output_names=["score"],
                          dynamic_axes={"input": {0: "batch"}, "score": {0: "batch"}}, opset_version=17)
    import onnxruntime as ort
    sess = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    x = np.random.default_rng(0).standard_normal((3, N_FEAT, 96)).astype(np.float32)
    with torch.no_grad():
        ref = model(torch.from_numpy(x)).numpy()
    got = sess.run(None, {"input": x})[0]
    print(f"exported {path} ({path.stat().st_size // 1024} KB), max |onnx - torch| = {np.abs(ref - got).max():.2e}")


if __name__ == "__main__":
    stage = sys.argv[1] if len(sys.argv) > 1 else "all"
    if stage in ("generate", "all"):
        generate()
    if stage in ("features", "all"):
        features()
    if stage in ("train", "all"):
        train()
