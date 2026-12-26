#!/usr/bin/env python3
"""Espectrogramas extras do v5 (issue #91), em $WW_DATA/features_v5/<conjunto>/<split>/.

Os conjuntos do v3 (pos, adv, speech, background) são reaproveitados por link simbólico. Novos:
  hard      negativos difíceis TTS em torno de "lume" (gen_v5.sh): treino/val; teste com `say`;
  pos_aug2  os mesmos positivos TTS de treino com o augment do v5 (mais RIR/EQ e fundo de TV/filmes);
  real_pos  falas reais "oi, lume" do A32 (sessões de treino), repetidas com augment;
  real_adv  falas reais "hey jarvis" do A32 (sessões de treino);
  real_neg  fala livre/TV reais do A32 (trechos de treino), longos;
  ha_long   trechos de treino do Jellyfin/Dispatcharr, longos (fala/TV pt/en/ja);
  mined_<r> hard negatives minerados (mine_hard.py, rodada r), com augment.
O fundo do augment do v5 soma ao do v3 os trechos de TREINO do Jellyfin/Dispatcharr e os negativos
reais de treino (ruído de sala do A32). Nada de teste entra em treino nem no fundo.

Uso: python -I build_features_v5.py [conjunto ...]   (mined_r1 etc. pelo nome)
"""
import os
import sys
from multiprocessing import Pool
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build_features as bf  # noqa: E402

DATA = bf.DATA
FEAT = DATA / "features_v5"


def bg_v5() -> str:
    files = sorted(Path(bf.background_dirs()["train"]).iterdir())
    files = [f.resolve() for f in files]
    files += sorted((DATA / "ha_media" / "train").glob("*.wav"))
    files += sorted((DATA / "ha_tv" / "train").glob("*.wav"))
    files += sorted((DATA / "real_train" / "neg_long").glob("*.wav"))
    return bf.link_dir(DATA / "bg_v5" / "train", files)


def augmenter_v5(bg: str):
    from microwakeword.audio.augmentation import Augmentation

    return Augmentation(
        augmentation_duration_s=3.2,
        augmentation_probabilities={
            "SevenBandParametricEQ": 0.25,
            "TanhDistortion": 0.1,
            "PitchShift": 0.15,
            "BandStopFilter": 0.15,
            "AddColorNoise": 0.1,
            "AddBackgroundNoise": 0.8,
            "Gain": 1.0,
            "GainTransition": 0.15,
            "RIR": 0.7,
        },
        impulse_paths=[str(DATA / "rir_mit")],
        background_paths=[bg],
        background_min_snr_db=-5,
        background_max_snr_db=12,
        min_gain_db=-30,
        max_gain_db=0,
        min_jitter_s=0.195,
        max_jitter_s=0.205,
    )


def job_short(args):
    name, src, split, bg, repeat, slide, v5aug = args
    import hashlib
    import random

    import numpy as np
    from microwakeword.audio.clips import Clips
    from microwakeword.audio.spectrograms import SpectrogramGeneration

    seed = int(hashlib.sha1(f"v5{name}{split}".encode()).hexdigest(), 16) % (2**31)
    random.seed(seed)
    np.random.seed(seed)
    clips = Clips(input_directory=src, file_pattern="*.wav", max_clip_duration_s=3.0, min_clip_duration_s=0.3)
    aug = augmenter_v5(bg) if v5aug else bf.augmenter(bg)
    sg = SpectrogramGeneration(clips=clips, augmenter=aug, slide_frames=slide, step_ms=bf.STEP_MS)
    return bf.write_mmap(FEAT / name / split / "clips_mmap", sg.spectrogram_generator(repeat=repeat))


def job_long(args):
    name, split, files, split_s = args
    bf.FEAT = FEAT
    return bf.job_long((name, split, files, split_s))


def main():
    which = sys.argv[1:] or ["hard", "pos_aug2", "real_pos", "real_adv", "real_neg", "ha_long", "mined_r1"]
    FEAT.mkdir(parents=True, exist_ok=True)
    for old in ("pos", "adv", "speech", "background"):
        ln = FEAT / old
        if not ln.exists():
            ln.symlink_to(DATA / "features" / old)
    bg_tr = bg_v5()
    bg_te = bf.background_dirs()["test"]
    tts, real = DATA / "tts", DATA / "real_train"
    js, jl = [], []
    if "hard" in which:
        js += [("hard", str(tts / "train" / "hard"), "training", bg_tr, 2, 10, True),
               ("hard", str(tts / "val" / "hard"), "validation", bg_te, 1, 10, False),
               ("hard", str(tts / "test" / "hard"), "testing", bg_te, 1, 1, False)]
    if "pos_aug2" in which:
        js.append(("pos_aug2", str(tts / "train" / "pos"), "training", bg_tr, 1, 10, True))
    if "real_pos" in which:
        js.append(("real_pos", str(real / "pos"), "training", bg_tr, 25, 10, True))
    if "real_adv" in which:
        js.append(("real_adv", str(real / "adv"), "training", bg_tr, 25, 10, True))
    for w in which:
        if w.startswith("mined_"):
            js.append((w, str(DATA / "mined" / w.split("_", 1)[1]), "training", bg_tr, 2, 10, True))
    if "real_neg" in which:
        jl.append(("real_neg", "training", sorted((real / "neg_long").glob("*.wav")), 3.0))
    if "ha_long" in which:
        files = sorted((DATA / "ha_media" / "train").glob("*.wav")) + sorted((DATA / "ha_tv" / "train").glob("*.wav"))
        jl.append(("ha_long", "training", files, 5.0))
    with Pool(min(8, os.cpu_count() or 4)) as p:
        rs = [p.apply_async(job_short, (j,)) for j in js] + [p.apply_async(job_long, (j,)) for j in jl]
        for r in rs:
            print(r.get(), flush=True)


if __name__ == "__main__":
    main()
