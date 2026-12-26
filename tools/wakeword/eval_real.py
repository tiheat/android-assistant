#!/usr/bin/env python3
"""Avalia detectores de wake word em gravações reais do A32 (ADR 0027).

As gravações são janelas de 30 s do modo `collect=1` do app (`collect/kws_<epochMs>.wav`, epochMs =
fim da janela no relógio do aparelho). As janelas são concatenadas em ordem (silêncio nas lacunas)
e cada detector roda em fluxo contínuo, com refratário de 1,5 s como o app.

Modos:
  --neg-dir DIR        pasta de janelas sem "oi, lume": todo disparo é falso aceite (FA/h);
  --real DIR           pasta de `a32_collect.sh pull` (collect/ + manifest.tsv): cada sessão do
                       manifesto é recortada pelo relógio do aparelho. Sessões `pos` têm deixas
                       (bipe a cada CUE s): a deixa acerta se houver disparo em [deixa+0,1 s,
                       deixa+CUE-0,1 s]; disparos fora das janelas não contam (são a pessoa
                       se preparando). Sessões `jar` (pessoa diz "hey jarvis") são avaliadas
                       igual: recall do baseline e, para o "oi, lume", aceites indevidos.
                       Sessões `neg` dão FA/h.
  --noise-list LISTA   (com --real) repete p1/p2 misturando ruído MUSAN test às janelas das
                       deixas em SNR 0–10 dB (condição "voz real + ruído sintético").

Saída: JSON por detector e sessão (recall/FA por limiar, picos >= 0,3 para revisão). Áudio e
resultados ficam locais, fora do git.

Uso: python -I eval_real.py --det mww:<tflite> --det oww:<onnx> --real DIR --out res.json
"""
import argparse
import csv
import json
import re
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evaluate import REFRACTORY_S, SR, THRESHOLDS, load, make_det  # noqa: E402

LEAD_S = 2.0  # silêncio sintético antes de sessões positivas (aquece o streaming; nunca áudio de fora da sessão)


def concat_windows(d: Path):
    """Concatena as janelas; devolve (áudio int16, epochMs do primeiro sample)."""
    files = sorted(d.glob("*.wav"), key=lambda f: int(re.sub(r"\D", "", f.stem) or 0))
    parts, prev_end, t0 = [], None, None
    for f in files:
        a = load(f)
        end = int(re.search(r"(\d{10,})", f.stem).group(1))
        start = end - len(a) * 1000 // SR
        if prev_end is None:
            t0 = start
        else:
            gap = (start - prev_end) / 1000
            if gap > 0.05:
                parts.append(np.zeros(int(gap * SR), dtype=np.int16))
            elif gap < -0.05:  # sobreposição: descarta o início repetido
                a = a[int(-gap * SR) :]
        parts.append(a)
        prev_end = end
    return (np.concatenate(parts) if parts else np.zeros(0, dtype=np.int16)), t0


def detections(s: np.ndarray, thr: float, hop_s: float):
    out, cool = [], 0
    ref = int(round(REFRACTORY_S / hop_s))
    for k, v in enumerate(s):
        if cool > 0:
            cool -= 1
            continue
        if v >= thr:
            out.append(k * hop_s)
            cool = ref
    return out


def frame_db(a: np.ndarray, hop=int(0.02 * SR)):
    n = len(a) // hop
    fr = a[: n * hop].astype(np.float32).reshape(n, hop)
    return 10 * np.log10(np.mean(fr**2, axis=1) + 1.0)


def mix_noise(a, wins, noises, rng):
    x = a.astype(np.float32).copy()
    for s, e in wins:
        i0, i1 = max(0, int(s * SR)), min(len(x), int(e * SR))
        seg = x[i0:i1]
        nz = noises[rng.integers(len(noises))].astype(np.float32)
        if len(nz) < i1 - i0:
            nz = np.tile(nz, int(np.ceil((i1 - i0) / len(nz))))
        st = rng.integers(0, len(nz) - (i1 - i0) + 1)
        nz = nz[st : st + i1 - i0]
        g = np.sqrt((np.mean(seg**2) + 1e-6) / ((np.mean(nz**2) + 1e-6) * 10 ** (rng.uniform(0, 10) / 10)))
        x[i0:i1] += nz * g
    return np.clip(x, -32768, 32767).astype(np.int16)


def peaks(s, hop_s):
    ref = int(round(REFRACTORY_S / hop_s))
    return [[round(d, 2), round(float(s[int(round(d / hop_s)) :][:ref].max()), 3)] for d in detections(s, 0.3, hop_s)]


def eval_neg(det, audio):
    s = det.scores(audio)
    h = len(audio) / SR / 3600
    r = {"hours": h, "max": float(s.max()) if len(s) else 0.0, "peaks": peaks(s, det.hop_s)}
    for t in THRESHOLDS:
        n = len(detections(s, t, det.hop_s))
        r[str(t)] = {"fa": n, "faph": n / max(h, 1e-9)}
    return r


def eval_pos(det, audio, cues, cue_s, lead):
    s = det.scores(audio)
    wins = [(c + 0.1, c + cue_s - 0.1) for c in cues]
    db = frame_db(audio)
    floor = np.percentile(db, 20)
    spoken = [db[int(a / 0.02) : int(b / 0.02)].max() > floor + 10 for a, b in wins]
    mx = [float(s[int(a / det.hop_s) : int(b / det.hop_s)].max()) for a, b in wins]
    r = {"n_cues": len(cues), "n_spoken": int(sum(spoken)), "cue_max": [round(m, 3) for m in mx],
         "peaks": [[round(t - lead, 2), v] for t, v in peaks(s, det.hop_s)]}
    for t in THRESHOLDS:
        ds = detections(s, t, det.hop_s)
        hit = [any(a <= d <= b for d in ds) for a, b in wins]
        r[str(t)] = {"hits": int(sum(hit)), "recall": sum(hit) / max(len(cues), 1)}
    return r


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--det", action="append", required=True)
    ap.add_argument("--real", type=Path)
    ap.add_argument("--neg-dir", type=Path, action="append", default=[])
    ap.add_argument("--noise-list", type=Path)
    ap.add_argument("--cue-s", type=float, default=4.0)
    ap.add_argument("--manifest", default="manifest.tsv", help="ex.: manifest_test.tsv (só held-out)")
    ap.add_argument("--out", type=Path, required=True)
    a = ap.parse_args()

    res = {}
    stream = t0 = None
    sessions = []
    if a.real:
        stream, t0 = concat_windows(a.real / "collect")
        with open(a.real / a.manifest) as f:
            for row in csv.reader(f, delimiter="\t"):
                sid, kind, st, en, cues = row[0], row[1], int(row[2]), int(row[3]), row[4]
                sessions.append((sid, kind, st, en, [int(c) for c in cues.split(",") if c]))
    noises = []
    if a.noise_list:
        noises = [n for n in (load(f) for f in a.noise_list.read_text().split()) if len(n) > SR]

    for spec in a.det:
        det = make_det(spec)
        out = {}
        for d in a.neg_dir:
            out[f"negdir:{d.name}"] = eval_neg(det, concat_windows(d)[0])
        for sid, kind, st, en, cues in sessions:
            # Só o áudio da própria sessão [st, en]: nada de LEAD_S do stream real (que no split
            # held-out poderia ser trecho de treino e inflaria o denominador de FA/h).
            s0 = max(0, int((st - t0) / 1000 * SR))
            s1 = min(len(stream), int((en - t0) / 1000 * SR))
            sess = stream[s0:s1]
            if kind == "neg":
                out[sid] = eval_neg(det, sess)
                continue
            # Positivas/jar: aquece com piso sintético (como o pad do evaluate.py), sem áudio externo.
            pre = np.clip(np.random.default_rng(0).normal(0, 3.0, int(LEAD_S * SR)), -32768, 32767).astype(np.int16)
            audio = np.concatenate([pre, sess])
            lead = LEAD_S
            rel = [(c - st) / 1000 + lead for c in cues]
            out[sid] = eval_pos(det, audio, rel, a.cue_s, lead)
            if noises and sid in ("p1_perto", "p2_mesa_1m", "j1_perto", "j2_mesa_1m"):
                wins = [(c, c + a.cue_s) for c in rel]
                noisy = mix_noise(audio, wins, noises, np.random.default_rng(0))
                out[sid + "+musan"] = eval_pos(det, noisy, rel, a.cue_s, lead)
        res[spec] = out
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text(json.dumps(res, indent=1))


if __name__ == "__main__":
    main()
