#!/usr/bin/env python3
"""Separa a coleta real do A32 em treino e teste held-out, sem vazamento (issue #91, ADR 0027).

Entrada: pasta de `a32_collect.sh pull` (collect/ + manifest.tsv). Saídas (fora do git):
  $WW_DATA/real_train/pos/*.wav        falas "oi, lume" recortadas por energia (<= 3 s)
  $WW_DATA/real_train/adv/*.wav        falas "hey jarvis" (negativo real curto)
  $WW_DATA/real_train/neg_long/*.wav   trechos longos sem "oi, lume" (fala livre, TV)
  <coleta>/manifest_test.tsv           só as sessões/trechos de TESTE, para o eval_real.py

Split por sessão/tempo:
  treino: p1 perto, p3 ~3 m, p4 variado (sem os bipes 1 e 10, candidatos à fala só "lume"),
          p5 bolso, j1, j6, n1 [0, 120 s], n3 [0, 360 s];
  teste:  p2 mesa 1 m, p6 com TV, j2, n1 [120 s, fim], n2 inteira (frases parecidas), n3 [360 s, fim].
A n2 fica toda no teste: a lista tem "oi, lumi", que em pt-BR soa igual a "oi, lume"; sem
transcrição não dá para tirá-la dos negativos de treino com segurança.

Uso: python -I real_prepare.py --real $WW_DATA/real/20261226-0931
"""
import argparse
import csv
import os
import sys
from pathlib import Path

import numpy as np
import soundfile as sf

sys.path.insert(0, str(Path(__file__).resolve().parent))
from eval_real import concat_windows, frame_db  # noqa: E402
from evaluate import SR  # noqa: E402

DATA = Path(os.environ.get("WW_DATA", Path.home() / ".cache" / "lume-wakeword"))
TRAIN_POS = {"p1_perto", "p3_longe_3m", "p4_variado", "p5_bolso"}
P4_SKIP = {0, 9}  # bipes 1 e 10 (índice 0), ver ADR 0027
TRAIN_ADV = {"j1_perto", "j6_tv"}
TEST_WHOLE = {"p2_mesa_1m", "p6_tv", "j2_mesa_1m", "n2_parecidas"}
SPLIT_AT = {"n1_fala": 120.0, "n3_tv": 360.0}  # treino antes, teste depois


def crop(a, t0_s, t1_s):
    seg = a[int(t0_s * SR) : int(t1_s * SR)]
    db = frame_db(seg)
    act = np.flatnonzero(db > np.percentile(db, 20) + 10)
    if not len(act):
        return None
    s = max(0.0, act[0] * 0.02 - 0.3)
    e = min(s + 3.0, (act[-1] + 1) * 0.02 + 0.3)
    return seg[int(s * SR) : int(e * SR)]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--real", type=Path, required=True)
    ap.add_argument("--cue-s", type=float, default=4.0)
    a = ap.parse_args()
    audio, t0 = concat_windows(a.real / "collect")
    out = DATA / "real_train"
    for d in ("pos", "adv", "neg_long"):
        (out / d).mkdir(parents=True, exist_ok=True)
        for f in (out / d).glob("*.wav"):
            f.unlink()
    rows = list(csv.reader(open(a.real / "manifest.tsv"), delimiter="\t"))
    test, n = [], {"pos": 0, "adv": 0, "neg_long_s": 0.0}
    for sid, kind, st, en, cues in rows:
        st, en = int(st), int(en)
        cl = [int(c) for c in cues.split(",") if c]
        if sid in TEST_WHOLE:
            test.append([sid, kind, st, en, cues])
            continue
        if sid in SPLIT_AT:
            # Corte exato no mesmo instante: [st, cut) treino, [cut, en) teste. O eval_real.py não
            # lê áudio antes de st em sessões negativas/held-out, então não há sobreposição.
            cut = st + int(SPLIT_AT[sid] * 1000)
            test.append([sid + "_teste", kind, cut, en, ""])
            seg = audio[int((st - t0) / 1000 * SR) : int((cut - t0) / 1000 * SR)]
            sf.write(out / "neg_long" / f"{sid}.wav", seg, SR, subtype="PCM_16")
            n["neg_long_s"] += len(seg) / SR
            continue
        dst = "pos" if sid in TRAIN_POS else "adv" if sid in TRAIN_ADV else None
        if dst is None:
            continue
        for i, c in enumerate(cl):
            if sid == "p4_variado" and i in P4_SKIP:
                continue
            s = (c - t0) / 1000
            clip = crop(audio, s + 0.1, s + a.cue_s - 0.1)
            if clip is not None and len(clip) >= 0.3 * SR:
                sf.write(out / dst / f"{sid}_{i:02d}.wav", clip, SR, subtype="PCM_16")
                n[dst] += 1
    with open(a.real / "manifest_test.tsv", "w") as fh:
        for r in test:
            fh.write("\t".join(map(str, r)) + "\n")
    print(n, "| teste:", [r[0] for r in test])


if __name__ == "__main__":
    main()
