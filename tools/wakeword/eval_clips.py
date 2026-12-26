#!/usr/bin/env python3
"""Scores por clipe de gravações curtas (uma fala por arquivo), com conferência de nível (ADR 0027).

Para clipes avulsos (ex.: gravador do celular convertido para 16 kHz mono), dois métodos:
  A) "clipe+padding": cada clipe isolado, 1,0 s antes e 0,6 s depois com piso de ruído gaussiano
     (igual ao `evaluate.py`); estado do streaming zerado por clipe;
  B) "fluxo": todos os clipes do grupo concatenados com 2,0 s de piso entre eles, num fluxo só
     (estado do streaming carregado, refratário 1,5 s como o app); conta disparo dentro do clipe
     ou até 1,0 s depois.
Também mede duração, pico/RMS (dBFS), fala ativa por energia e se a fala encosta nas bordas.

Uso: python -I eval_clips.py --det mww:<tflite> --det oww:<onnx> --group perto=DIR1 --group 1m=DIR2 --out res.json
"""
import argparse
import json
import sys
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evaluate import SR, THRESHOLDS, load, make_det, pad  # noqa: E402
from eval_real import detections, frame_db  # noqa: E402

GAP_S = 2.0


def qc(a: np.ndarray):
    x = a.astype(np.float32)
    db = frame_db(a)
    floor = np.percentile(db, 10)
    act = db > floor + 15
    idx = np.flatnonzero(act)
    return {
        "dur_s": round(len(a) / SR, 2),
        "peak_dbfs": round(float(20 * np.log10(np.abs(x).max() / 32768 + 1e-9)), 1),
        "rms_dbfs": round(float(10 * np.log10(np.mean(x**2) / 32768**2 + 1e-12)), 1),
        "snr_db": round(float(db.max() - floor), 1),
        "speech_s": round(float((idx[-1] - idx[0] + 1) * 0.02), 2) if len(idx) else 0.0,
        "lead_s": round(float(idx[0] * 0.02), 2) if len(idx) else None,
        "tail_s": round(float((len(db) - idx[-1] - 1) * 0.02), 2) if len(idx) else None,
        "clipped": int((np.abs(a) >= 32700).sum()),
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--det", action="append", required=True)
    ap.add_argument("--group", action="append", required=True, help="nome=DIR")
    ap.add_argument("--out", type=Path, required=True)
    a = ap.parse_args()
    groups = {g.split("=", 1)[0]: sorted(Path(g.split("=", 1)[1]).glob("*.wav")) for g in a.group}
    res = {"qc": {f.stem: qc(load(f)) for fs in groups.values() for f in fs}, "det": {}}
    for spec in a.det:
        det = make_det(spec)
        out = {}
        for name, files in groups.items():
            rng = np.random.default_rng(0)
            clips = [load(f) for f in files]
            # A) clipe isolado + padding
            per = {f.stem: float(det.scores(pad(c, rng)).max()) for f, c in zip(files, clips)}
            # B) fluxo contínuo
            parts, wins, t = [rng.normal(0, 3.0, int(GAP_S * SR))], [], GAP_S
            for c in clips:
                parts.append(c.astype(np.float32))
                wins.append((t, t + len(c) / SR + 1.0))
                t += len(c) / SR + GAP_S
                parts.append(rng.normal(0, 3.0, int(GAP_S * SR)))
            stream = np.clip(np.concatenate(parts), -32768, 32767).astype(np.int16)
            s = det.scores(stream)
            smax = {f.stem: float(s[int(w0 / det.hop_s) : int(w1 / det.hop_s)].max()) for f, (w0, w1) in zip(files, wins)}
            fa_gap = {}
            for th in THRESHOLDS:
                ds = detections(s, th, det.hop_s)
                fa_gap[str(th)] = sum(1 for d in ds if not any(w0 <= d <= w1 for w0, w1 in wins))
            out[name] = {"clip_pad": per, "stream": smax, "stream_fa_outside": fa_gap}
        res["det"][spec] = out
    a.out.parent.mkdir(parents=True, exist_ok=True)
    a.out.write_text(json.dumps(res, indent=1))


if __name__ == "__main__":
    main()
