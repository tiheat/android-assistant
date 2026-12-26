#!/usr/bin/env python3
"""Hard-negative mining (issue #91): roda um modelo sobre áudio negativo longo e recorta os trechos
em que o score passa de um limiar baixo (padrão 0,25, não só 0,5) para virarem negativos de treino.

Só usa a partição de TREINO de cada fonte (fala MLS/FLEURS/MUSAN, ruído/música MUSAN, trechos do
Jellyfin/Dispatcharr de treino e negativos reais de treino do A32), para não vazar no teste.
Cada disparo vira um clipe de 2,5 s (2,0 s antes e 0,5 s depois do pico, onde o modelo decide).

Uso: python -I mine_hard.py --det mww:<tflite> --round r1 [--thr 0.25] [--max-h 40]
Saída: $WW_DATA/mined/<round>/*.wav + mined.tsv (origem, tempo, score).
"""
import argparse
import os
import random
import sys
from pathlib import Path

import numpy as np
import soundfile as sf

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_features import bucket, musan_files, speech_files  # noqa: E402
from eval_real import detections  # noqa: E402
from evaluate import SR, load, make_det  # noqa: E402

DATA = Path(os.environ.get("WW_DATA", Path.home() / ".cache" / "lume-wakeword"))


def sources():
    out = [("speech", f) for f in speech_files("training")]
    out += [("noise_music", f) for k in ("noise", "music") for f in musan_files(k) if bucket(f.name) == "train"]
    out += [("ha_media", f) for f in sorted((DATA / "ha_media" / "train").glob("*.wav"))]
    out += [("ha_tv", f) for f in sorted((DATA / "ha_tv" / "train").glob("*.wav"))]
    out += [("real", f) for f in sorted((DATA / "real_train" / "neg_long").glob("*.wav"))]
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--det", required=True)
    ap.add_argument("--round", required=True)
    ap.add_argument("--thr", type=float, default=0.25)
    ap.add_argument("--max-h", type=float, default=40.0, help="teto de horas de fala varridas (amostra)")
    a = ap.parse_args()
    det = make_det(a.det)
    out = DATA / "mined" / a.round
    out.mkdir(parents=True, exist_ok=True)
    src = sources()
    sp = [x for x in src if x[0] == "speech"]
    random.Random(7).shuffle(sp)
    rest = [x for x in src if x[0] != "speech"]
    hours, rows, n = {}, [], 0
    for kind, f in rest + sp:
        if kind == "speech" and hours.get("speech", 0) >= a.max_h:
            continue
        try:
            au = load(f)
        except Exception:
            continue
        if len(au) < SR:
            continue
        hours[kind] = hours.get(kind, 0) + len(au) / SR / 3600
        s = det.scores(au)
        for d in detections(s, a.thr, det.hop_s):
            k = int(round(d / det.hop_s))
            pk = k + int(np.argmax(s[k : k + int(1.5 / det.hop_s)]))
            tp = pk * det.hop_s
            i0, i1 = max(0, int((tp - 2.0) * SR)), min(len(au), int((tp + 0.5) * SR))
            if i1 - i0 < SR:
                continue
            name = f"{a.round}_{kind}_{n:06d}.wav"
            sf.write(out / name, au[i0:i1], SR, subtype="PCM_16")
            rows.append(f"{name}\t{kind}\t{f}\t{tp:.2f}\t{float(s[pk]):.3f}")
            n += 1
    (out / "mined.tsv").write_text("\n".join(rows) + "\n")
    per = {}
    for r in rows:
        per[r.split("\t")[1]] = per.get(r.split("\t")[1], 0) + 1
    print(f"{n} trechos minerados (>= {a.thr}); por fonte: {per}; horas varridas: "
          + ", ".join(f"{k} {v:.1f} h" for k, v in hours.items()))


if __name__ == "__main__":
    main()
