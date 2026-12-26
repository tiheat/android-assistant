#!/usr/bin/env python3
"""Gera os espectrogramas (Ragged Mmap) que o microWakeWord usa no treino do "oi lume".

Entrada: $WW_DATA (ver download.py e gen_all.sh). Saída: $WW_DATA/features/<conjunto>/<split>/*_mmap.

Splits disjuntos:
  - positivos/adversariais: treino e validação = Piper + Kokoro com seeds diferentes;
    teste = `say` do macOS (motor nunca visto no treino).
  - fala negativa: MLS-pt train + FLEURS-pt train + MUSAN speech (90%) no treino;
    MLS-pt dev + FLEURS-pt dev na validação; MLS-pt test + FLEURS-pt test no teste
    (locutores disjuntos por construção dos corpora).
  - ruído/música (MUSAN noise+music): partição 80/10/10 por hash do nome do arquivo.
  - fundo do augment: só arquivos do split de treino (ou de teste, para val/teste).

Uso: python -I build_features.py [conjunto ...]   conjuntos: pos adv speech background
"""
import hashlib
import os
import sys
from multiprocessing import Pool
from pathlib import Path

import numpy as np

DATA = Path(os.environ.get("WW_DATA", Path.home() / ".cache" / "lume-wakeword"))
FEAT = DATA / "features"
STEP_MS = 10


def bucket(name: str) -> str:
    h = int(hashlib.sha1(name.encode()).hexdigest(), 16) % 10
    return "train" if h < 8 else ("val" if h == 8 else "test")


def link_dir(dst: Path, files) -> str:
    dst.mkdir(parents=True, exist_ok=True)
    for f in files:
        ln = dst / f"{hashlib.sha1(str(f.parent).encode()).hexdigest()[:8]}_{f.name}"
        if not ln.exists():
            ln.symlink_to(f)
    return str(dst)


def musan_files(kind: str):
    return sorted((DATA / "musan" / kind).rglob("*.wav"))


def background_dirs():
    """Diretórios de fundo para o augment (treino e teste separados)."""
    out = {}
    for split in ("train", "test"):
        want = ("train",) if split == "train" else ("val", "test")
        files = [f for k in ("noise", "music") for f in musan_files(k) if bucket(f.name) in want]
        if split == "train":
            files += sorted((DATA / "fleurs_pt" / "train").rglob("*.wav"))[::4]  # fala de fundo (TV/conversa)
        else:
            files += sorted((DATA / "fleurs_pt" / "dev").rglob("*.wav"))[::2]
        out[split] = link_dir(DATA / "bg" / split, files)
    return out


def augmenter(bg: str):
    from microwakeword.audio.augmentation import Augmentation

    return Augmentation(
        augmentation_duration_s=3.2,
        augmentation_probabilities={
            "SevenBandParametricEQ": 0.1,
            "TanhDistortion": 0.1,
            "PitchShift": 0.15,
            "BandStopFilter": 0.1,
            "AddColorNoise": 0.1,
            "AddBackgroundNoise": 0.75,
            "Gain": 1.0,
            "GainTransition": 0.15,
            "RIR": 0.5,
        },
        impulse_paths=[str(DATA / "rir_mit")],
        background_paths=[bg],
        background_min_snr_db=-5,
        background_max_snr_db=10,
        min_gain_db=-30,
        max_gain_db=0,
        min_jitter_s=0.195,
        max_jitter_s=0.205,
    )


def write_mmap(out_dir: Path, gen):
    from mmap_ninja.ragged import RaggedMmap

    if (out_dir / ".done").exists():
        return f"skip {out_dir}"
    out_dir.parent.mkdir(parents=True, exist_ok=True)
    n = 0

    def counted():
        nonlocal n
        for x in gen:
            n += 1
            yield x.astype(np.float32)

    RaggedMmap.from_generator(out_dir=str(out_dir), sample_generator=counted(), batch_size=200, verbose=False)
    (out_dir / ".done").touch()
    return f"{out_dir}: {n} espectrogramas"


def job_short(args):
    """Clipes curtos (positivos/adversariais) com augment."""
    name, src, split, bg, repeat, slide = args
    import random

    from microwakeword.audio.clips import Clips
    from microwakeword.audio.spectrograms import SpectrogramGeneration

    seed = int(hashlib.sha1(f"{name}{split}".encode()).hexdigest(), 16) % (2**31)
    random.seed(seed)
    np.random.seed(seed)
    clips = Clips(input_directory=src, file_pattern="*.wav", max_clip_duration_s=3.0, min_clip_duration_s=0.3)
    sg = SpectrogramGeneration(clips=clips, augmenter=augmenter(bg), slide_frames=slide, step_ms=STEP_MS)
    return write_mmap(FEAT / name / split / "clips_mmap", sg.spectrogram_generator(repeat=repeat))


def job_long(args):
    """Áudio longo (fala/ruído/música) sem augment; opcionalmente fatiado em trechos de 5 s."""
    name, split, files, split_s = args
    import soundfile as sf
    from microwakeword.audio.audio_utils import generate_features_for_clip

    def gen():
        for f in files:
            try:
                audio, sr = sf.read(f, dtype="int16", always_2d=True)
            except Exception:
                continue
            audio = audio[:, 0]
            if sr != 16000:
                from scipy.signal import resample_poly

                g = np.gcd(sr, 16000)
                audio = resample_poly(audio.astype(np.float32), 16000 // g, sr // g).astype(np.int16)
            if len(audio) < 16000:
                continue
            spec = generate_features_for_clip(audio, STEP_MS)
            if split_s is None:
                yield spec
            else:
                L = int(split_s * 1000 / STEP_MS)
                for i in range(20, len(spec) - L + 1, L):
                    yield spec[i : i + L]

    return write_mmap(FEAT / name / split / "audio_mmap", gen())


def speech_files(split):
    mls = {"training": "train", "validation_ambient": "dev", "testing_ambient": "test"}[split]
    fl = {"training": "train", "validation_ambient": "dev", "testing_ambient": "test"}[split]
    files = sorted((DATA / "mls_pt" / mls).rglob("*.flac")) + sorted((DATA / "mls_pt" / mls).rglob("*.opus"))
    files += sorted((DATA / "fleurs_pt" / fl).rglob("*.wav"))
    if split == "training":
        files += [f for f in musan_files("speech") if bucket(f.name) == "train"]
    return files


def main():
    which = sys.argv[1:] or ["pos", "adv", "speech", "background"]
    bg = background_dirs()
    tts = DATA / "tts"
    jobs_s, jobs_l = [], []
    for name, sub in (("pos", "pos"), ("adv", "adv")):
        if name not in which:
            continue
        jobs_s += [
            (name, str(tts / "train" / sub), "training", bg["train"], 2, 10),
            (name, str(tts / "val" / sub), "validation", bg["test"], 1, 10),
            (name, str(tts / "test" / sub), "testing", bg["test"], 1, 1),
        ]
    if "pos" in which:
        jobs_s.append(("hey_jarvis_say", str(tts / "test" / "hey_jarvis"), "testing", bg["test"], 1, 1))
    if "speech" in which:
        jobs_l += [
            ("speech", "training", speech_files("training"), 5.0),
            ("speech", "validation_ambient", speech_files("validation_ambient"), None),
            ("speech", "testing_ambient", speech_files("testing_ambient"), None),
        ]
    if "background" in which:
        nm = [f for k in ("noise", "music") for f in musan_files(k)]
        jobs_l += [
            ("background", "training", [f for f in nm if bucket(f.name) == "train"], 5.0),
            ("background", "validation_ambient", [f for f in nm if bucket(f.name) == "val"], None),
            ("background", "testing_ambient", [f for f in nm if bucket(f.name) == "test"], None),
        ]
    with Pool(min(8, os.cpu_count() or 4)) as p:
        rs = [p.apply_async(job_short, (j,)) for j in jobs_s] + [p.apply_async(job_long, (j,)) for j in jobs_l]
        for r in rs:
            print(r.get(), flush=True)


if __name__ == "__main__":
    main()
