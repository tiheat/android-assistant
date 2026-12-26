#!/usr/bin/env python3
"""Avalia detectores de wake word em áudio bruto (16 kHz) com o mesmo protocolo para todos.

Detectores:
  mww:<arquivo.tflite>[:janela]   — microWakeWord streaming (features pymicro, passo 10 ms),
                                    probabilidade média móvel das últimas `janela` inferências
                                    (padrão 5, como no ESPHome).
  oww:<modelo.onnx>               — openWakeWord v0.5.1 (melspec + embedding + classificador),
                                    como o app usa hoje (blocos de 80 ms).

Métricas:
  - recall em positivos (clipe acerta se algum score suavizado >= limiar), limpo e com ruído
    (MUSAN test, SNR 0–10 dB);
  - falsos aceites por hora em áudio negativo longo (refratário de 1,5 s, como o app);
  - taxa de falso aceite por clipe nas frases adversariais.

Uso: python -I evaluate.py --det mww:model.tflite --pos DIR --neg-long LISTA --adv DIR --out res.json
"""
import argparse
import json
import random
import time
from pathlib import Path

import numpy as np
import soundfile as sf

SR = 16000
REFRACTORY_S = 1.5
THRESHOLDS = [0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.85, 0.9, 0.95, 0.97, 0.99]


def load(f) -> np.ndarray:
    a, sr = sf.read(str(f), dtype="int16", always_2d=True)
    a = a[:, 0]
    if sr != SR:
        from scipy.signal import resample_poly

        g = np.gcd(sr, SR)
        a = resample_poly(a.astype(np.float32), SR // g, sr // g).astype(np.int16)
    return a


class Mww:
    def __init__(self, path: str, window: int = 5):
        from microwakeword.inference import Model

        self.model = Model(path)
        self.path = path
        self.window = window
        self.hop_s = 0.01 * self.model.stride

    def scores(self, audio: np.ndarray) -> np.ndarray:
        from microwakeword.audio.audio_utils import generate_features_for_clip

        # recria o interpretador para zerar o estado do streaming entre arquivos
        from microwakeword.inference import Model

        self.model = Model(self.path)
        spec = generate_features_for_clip(audio, step_ms=10)
        p = np.asarray(self.model.predict_spectrogram(spec), dtype=np.float32)
        if len(p) == 0:
            return p
        k = np.ones(self.window, dtype=np.float32) / self.window
        return np.convolve(p, k, mode="full")[: len(p)]


class Oww:
    hop_s = 0.08

    def __init__(self, path: str):
        from openwakeword.model import Model

        d = Path(path).parent
        self.kw = dict(
            wakeword_models=[path],
            inference_framework="onnx",
            melspec_model_path=str(d / "melspectrogram.onnx"),
            embedding_model_path=str(d / "embedding_model.onnx"),
        )
        self.name = Path(path).stem

    def scores(self, audio: np.ndarray) -> np.ndarray:
        from openwakeword.model import Model

        m = Model(**self.kw)
        out = []
        for i in range(0, len(audio) - 1280 + 1, 1280):
            r = m.predict(audio[i : i + 1280])
            out.append(list(r.values())[0])
        return np.asarray(out, dtype=np.float32)


def make_det(spec: str):
    kind, rest = spec.split(":", 1)
    if kind == "mww":
        parts = rest.split(":")
        return Mww(parts[0], int(parts[1]) if len(parts) > 1 else 5)
    return Oww(rest)


def count_fa(s: np.ndarray, thr: float, hop_s: float) -> int:
    n, cool = 0, 0
    ref = int(round(REFRACTORY_S / hop_s))
    for v in s:
        if cool > 0:
            cool -= 1
            continue
        if v >= thr:
            n += 1
            cool = ref
    return n


def pad(audio, rng, noise=None, snr_db=None):
    pre = np.zeros(int(1.0 * SR), dtype=np.float32)
    post = np.zeros(int(0.6 * SR), dtype=np.float32)
    x = np.concatenate([pre, audio.astype(np.float32), post])
    x += rng.normal(0, 3.0, size=x.shape).astype(np.float32)  # piso de ruído (evita zeros digitais)
    if noise is not None:
        if len(noise) < len(x):
            noise = np.tile(noise, int(np.ceil(len(x) / len(noise))))
        st = rng.integers(0, len(noise) - len(x) + 1)
        nz = noise[st : st + len(x)].astype(np.float32)
        ps = np.mean(audio.astype(np.float32) ** 2) + 1e-6
        pn = np.mean(nz**2) + 1e-6
        x += nz * np.sqrt(ps / (pn * 10 ** (snr_db / 10)))
    return np.clip(x, -32768, 32767).astype(np.int16)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--det", required=True)
    ap.add_argument("--pos", type=Path, help="diretório de WAVs positivos")
    ap.add_argument("--adv", type=Path, help="diretório de WAVs adversariais")
    ap.add_argument("--neg-long", type=Path, nargs="*", default=[], help="arquivos .txt com listas de áudios negativos")
    ap.add_argument("--noise-list", type=Path, help="lista de ruídos para a condição ruidosa")
    ap.add_argument("--max-pos", type=int, default=1000)
    ap.add_argument("--max-neg-h", type=float, default=10.0)
    ap.add_argument("--out", type=Path, required=True)
    a = ap.parse_args()

    det = make_det(a.det)
    rng = np.random.default_rng(0)
    res = {"detector": a.det, "thresholds": THRESHOLDS}
    t_proc, a_proc = 0.0, 0.0

    noises = [load(f) for f in a.noise_list.read_text().split()] if a.noise_list else []
    noises = [n for n in noises if len(n) > SR]

    def run(audio):
        nonlocal t_proc, a_proc
        t = time.perf_counter()
        s = det.scores(audio)
        t_proc += time.perf_counter() - t
        a_proc += len(audio) / SR
        return s

    if a.pos:
        files = sorted(a.pos.glob("*.wav"))
        random.Random(0).shuffle(files)
        files = files[: a.max_pos]
        for cond in ["clean"] + (["noisy"] if noises else []):
            mx = []
            for f in files:
                au = load(f)
                if cond == "clean":
                    x = pad(au, rng)
                else:
                    x = pad(au, rng, noises[rng.integers(len(noises))], rng.uniform(0, 10))
                s = run(x)
                mx.append(float(s.max()) if len(s) else 0.0)
            mx = np.asarray(mx)
            res[f"recall_{cond}"] = {str(t): float((mx >= t).mean()) for t in THRESHOLDS}
            res[f"n_pos_{cond}"] = len(files)

    if a.adv:
        files = sorted(a.adv.glob("*.wav"))
        mx = np.asarray([float(run(pad(load(f), rng)).max()) for f in files])
        res["adv_fa_rate"] = {str(t): float((mx >= t).mean()) for t in THRESHOLDS}
        res["n_adv"] = len(files)

    for lst in a.neg_long:
        files = [Path(x) for x in lst.read_text().split()]
        fa = np.zeros(len(THRESHOLDS))
        hours = 0.0
        top = 0.0
        for f in files:
            if hours >= a.max_neg_h:
                break
            au = load(f)
            s = run(au)
            if len(s) == 0:
                continue
            hours += len(au) / SR / 3600
            top = max(top, float(s.max()))
            fa += [count_fa(s, t, det.hop_s) for t in THRESHOLDS]
        res[f"faph_{lst.stem}"] = {str(t): float(v / max(hours, 1e-9)) for t, v in zip(THRESHOLDS, fa)}
        res[f"fa_{lst.stem}"] = {str(t): int(v) for t, v in zip(THRESHOLDS, fa)}
        res[f"hours_{lst.stem}"] = hours
        res[f"max_score_{lst.stem}"] = top

    res["rtf"] = t_proc / max(a_proc, 1e-9)  # tempo de CPU por segundo de áudio (Mac, inclui features)
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text(json.dumps(res, indent=1))
    print(json.dumps({k: v for k, v in res.items() if not isinstance(v, dict)}, indent=1))


if __name__ == "__main__":
    main()
