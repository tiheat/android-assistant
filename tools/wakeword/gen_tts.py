#!/usr/bin/env python3
"""Gera clipes TTS pt-BR (16 kHz, mono, int16) para o spike microWakeWord "oi lume".

Motores:
  piper  — vozes Piper pt_BR (cadu, edresson, faber, jeff) + pt_PT (tugão); varia length/noise.
  kokoro — Kokoro-82M (Apache-2.0); mistura aleatória de estilos de voz (pseudo-locutores) com
           fonemizador pt-BR; também injeta variações fonéticas diretas.
  say    — vozes pt_BR do macOS. SÓ AVALIAÇÃO (não distribuir/usar em treino): é um motor que o
           modelo nunca viu, o que dá um teste mais honesto.

Conjuntos de texto: positive (variações de "oi, lume") e adversarial (frases parecidas que NÃO
devem disparar).

Uso: python -I gen_tts.py --engine piper --set positive --n 6000 --seed 1 --out DIR
"""
import argparse
import os
import random
import subprocess
import tempfile
import wave
from pathlib import Path

import numpy as np
import soundfile as sf
from scipy.signal import resample_poly

DATA = Path(os.environ.get("WW_DATA", Path.home() / ".cache" / "lume-wakeword"))
SR = 16000
LEN_RANGE = None  # (min, max) do length_scale; None = padrão de cada motor

POSITIVE = [
    "oi lume", "oi, lume", "oi, lume!", "oi lume.", "oi, lume?", "oi, lume.", "ôi, lume",
    "oí lume", "oi lúme", "oi... lume", "oii, lume", "oi, lumi", "oi luume", "oi, Lume!",
    "Oi, Lume.", "oi lume!", "ói, lume", "oi, lúmi",
]
# Variações fonéticas (IPA no formato misaki/espeak pt-BR) só para o Kokoro.
POSITIVE_PHONEMES = [
    "ˈoɪ lˈumy", "ˈoɪ lˈumi", "ˈoj lˈumi", "ˈɔɪ lˈumi", "ˈoɪ, lˈumɪ", "ˈoi lˈumi", "ˈoɪ lˈuːmi",
    "ˈoɪ, lˈumy", "ˈoːɪ lˈumi", "oɪ lˈume",
]
ADVERSARIAL = [
    "oi", "oi!", "oi, tudo bem?", "oi, tudo bom?", "oi gente", "oi, amor", "oi, mãe", "oi, pai",
    "oi, bom dia", "oi, boa noite", "oi, boa tarde", "oi, você está aí?", "oi, linda", "oi, Luma",
    "oi, Luana", "oi, Lucas", "oi, Lulu", "oi, Luiz", "oi, Lula", "oi, Luna", "oi, Luciana",
    "oi, Lúcia", "oi, Leme", "oi, Lena", "oi, Lumena", "oi, um minuto", "oi, lembra de mim?",
    "oi, luz", "oi, me ajuda", "oi, moço", "oi, Lourdes", "oi, Lurdes", "oi, Rute", "oi, Jaime",
    "volume", "aumenta o volume", "abaixa o volume", "costume", "legume",
    "cardume", "perfume", "ciúme", "resume", "assume", "consome", "o nome", "fome", "o homem",
    "olá", "olá, tudo bem?", "e aí", "ilumine", "iluminar", "a luminária", "o ilustre",
    "boi lume", "foi um", "foi o Lu", "dói o lombo", "hoje é dia", "oito e um", "oi Lua",
    "oi, Google", "Alexa", "Hey Jarvis", "oi, Siri", "o lumen",
    "luminoso", "lumbago", "uma luva", "uma lupa", "o lúpulo", "Luís, me liga", "oi, tchau",
    "oi, que horas são?", "oi, tá me ouvindo?", "oi, bora", "oi, com licença", "oi, obrigado",
    "noite escura", "o leite", "loiro", "loja", "lombada", "o lume da vela",
    "ele usa o mesmo perfume", "o volume da televisão está alto", "coloca uma música",
    "qual é a previsão do tempo?", "amanhã eu vou ao mercado", "você viu meu celular?",
    "o jogo começa às oito", "liga a luz da sala", "desliga a televisão", "que dia é hoje?",
]

# v5 (issue #91): negativos difíceis em torno de "lume" (pares mínimos e frases conectadas). No v3,
# "lume"/"o lume" saíram dos adversariais para subir o recall, e o modelo passou a disparar em
# qualquer "lume". "oi, lumi" NÃO entra aqui: em pt-BR "lume" se pronuncia "lumi" (é positivo).
HARD_NEGATIVE = [
    "lume", "Lume.", "lume!", "lume?", "o lume", "o lume.", "do lume", "um lume", "no lume", "ao lume",
    "pelo lume", "esse lume", "acende o lume", "apaga o lume", "o lume está alto", "olha o lume",
    "e o lume?", "pega o lume pra mim", "eu vi o lume ontem", "o lume é bonito", "lume, volume",
    "volume", "o volume", "aumenta o volume", "abaixa o volume", "volume alto", "sem volume",
    "qual o volume da TV?", "o volume tá baixo",
    "oi, Luma", "oi, Lula", "oi, Lulu", "oi, Luna", "oi, Lúcia", "oi, luz", "oi, lua", "oi, Lucas",
    "oi, Luana", "oi, Lucia", "oi, Lumena", "a Luma chegou", "fala com a Lula",
    "ciúme", "ciúmes", "isso me dá ciúme", "costume", "legume", "perfume", "cardume", "resume",
    "assume", "o lúmen", "o leme", "alume", "o Lu me ligou", "a Lu me disse", "o Lu mexeu",
    "oi", "oi!", "oi, tudo bem?", "oi, tudo bem com você?", "oi, tudo bom?", "oi gente, tudo bem?",
    "vou lá", "vou lá na sala", "foi lá", "oi, um minuto", "oi, uma pergunta",
    "liga a luz", "liga a luz da sala", "a luminária", "iluminação", "olha a luz",
    "hoje o volume da música está alto", "eu gosto do lume da lareira", "a Luna tem ciúme",
]


# Positivos montados por partes ("oi" + pausa variável + "lume") para cobrir a pausa da vírgula.
CONCAT_OI = ["oi", "oi!", "ôi", "oii", "ói", "oi,"]
CONCAT_LUME = ["lume", "Lume.", "lumi", "lúmi", "Lume!", "lume?", "lúme"]


def trim(audio: np.ndarray, thr: float = 0.02) -> np.ndarray:
    """Corta silêncio nas pontas (o gap entre as partes é controlado à parte)."""
    idx = np.where(np.abs(audio) > thr * (np.max(np.abs(audio)) or 1.0))[0]
    if len(idx) == 0:
        return audio
    pad = 400
    return audio[max(0, idx[0] - pad) : idx[-1] + pad]


def to16k(audio: np.ndarray, sr: int) -> np.ndarray:
    audio = np.asarray(audio, dtype=np.float32)
    if sr != SR:
        g = np.gcd(sr, SR)
        audio = resample_poly(audio, SR // g, sr // g).astype(np.float32)
    peak = float(np.max(np.abs(audio))) or 1.0
    audio = audio / peak * 0.9
    return (audio * 32767).astype(np.int16)


def save(path: Path, audio16: np.ndarray) -> None:
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(audio16.tobytes())


def gen_piper(texts, n, rng, out: Path, meta):
    from piper import PiperVoice, SynthesisConfig

    vdir = DATA / "voices/piper"
    voices = [PiperVoice.load(str(p)) for p in sorted(vdir.glob("*.onnx"))]
    names = [p.stem for p in sorted(vdir.glob("*.onnx"))]
    for i in range(n):
        k = rng.randrange(len(voices))
        txt = rng.choice(texts)
        cfg = SynthesisConfig(
            length_scale=rng.uniform(*(LEN_RANGE or (0.75, 1.45))),
            noise_scale=rng.uniform(0.3, 1.0),
            noise_w_scale=rng.uniform(0.3, 1.3),
        )
        chunks = list(voices[k].synthesize(txt, syn_config=cfg))
        audio = np.concatenate([c.audio_float_array for c in chunks])
        f = out / f"piper_{i:06d}.wav"
        save(f, to16k(audio, voices[k].config.sample_rate))
        meta.append(f"{f.name}\tpiper\t{names[k]}\t{txt}")


def gen_piper_multi(texts, n, rng, out: Path, meta, concat=False):
    """Vozes Piper multi-locutor (LibriTTS-R 904, VCTK 109) com fonemizador pt-BR."""
    from piper import PiperVoice, SynthesisConfig

    vdir = DATA / "voices/piper_multi"
    voices = []
    for p in sorted(vdir.glob("*.onnx")):
        v = PiperVoice.load(str(p))
        v.config.espeak_voice = "pt-br"
        voices.append((p.stem, v))
    for i in range(n):
        lib = [x for x in voices if "libritts" in x[0]] or voices
        oth = [x for x in voices if "libritts" not in x[0]] or voices
        name, v = rng.choice(lib) if rng.random() < 0.75 else rng.choice(oth)
        spk = rng.randrange(v.config.num_speakers)
        txt = rng.choice(texts)
        if concat:
            txt = None
        cfg = SynthesisConfig(
            speaker_id=spk,
            length_scale=rng.uniform(*(LEN_RANGE or (0.75, 1.4))),
            noise_scale=rng.uniform(0.3, 0.9),
            noise_w_scale=rng.uniform(0.3, 1.2),
        )
        def syn(t):
            return np.concatenate([c.audio_float_array for c in v.synthesize(t, syn_config=cfg)])

        if concat:
            a1, a2, gap = rng.choice(CONCAT_OI), rng.choice(CONCAT_LUME), rng.uniform(0.03, 0.6)
            txt = f"{a1} <{gap:.2f}s> {a2}"
            audio = np.concatenate([trim(syn(a1)), np.zeros(int(gap * v.config.sample_rate), np.float32), trim(syn(a2))])
        else:
            audio = syn(txt)
        f = out / f"piper_multi{'_cat' if concat else ''}_{i:06d}.wav"
        save(f, to16k(audio, v.config.sample_rate))
        meta.append(f"{f.name}\tpiper_multi\t{name}#{spk}\t{txt}")


def gen_kokoro(texts, n, rng, out: Path, meta, use_phonemes: bool, concat=False):
    # O espeak-ng do pacote espeakng-loader ignora o caminho de dados no macOS; usa o do sistema
    # (brew install espeak-ng) ou WW_ESPEAK_PREFIX.
    import espeakng_loader

    pre = os.environ.get("WW_ESPEAK_PREFIX") or subprocess.run(
        ["brew", "--prefix", "espeak-ng"], capture_output=True, text=True
    ).stdout.strip()
    lib = next(Path(pre, "lib").glob("libespeak-ng.*dylib"), None) or next(Path(pre, "lib").glob("libespeak-ng.so*"))
    espeakng_loader.get_library_path = lambda: str(lib)
    espeakng_loader.get_data_path = lambda: str(Path(pre, "share", "espeak-ng-data"))
    import torch
    from kokoro import KModel, KPipeline

    kd = DATA / "voices/kokoro"
    dev = "mps" if torch.backends.mps.is_available() else "cpu"
    model = KModel(repo_id="hexgrad/Kokoro-82M", config=str(kd / "config.json"), model=str(kd / "kokoro-v1_0.pth"))
    model = model.to(dev).eval()
    pipe = KPipeline(lang_code="p", model=model, repo_id="hexgrad/Kokoro-82M", device=dev)
    allv = {p.stem: torch.load(p, weights_only=True) for p in sorted((kd / "voices").glob("*.pt"))}
    pt = [k for k in allv if k.startswith("p")]
    others = [k for k in allv if not k.startswith("p")]
    torch.manual_seed(rng.randrange(1 << 30))
    phonemes = [p for p in POSITIVE_PHONEMES if all(c in model.vocab for c in p)]
    for i in range(n):
        # pseudo-locutor: voz pt dominante + 0–2 vozes de outros idiomas misturadas
        mix = [(rng.choice(pt), rng.uniform(0.4, 1.0))]
        for _ in range(rng.randrange(3)):
            mix.append((rng.choice(others), rng.uniform(0.05, 0.6)))
        tot = sum(w for _, w in mix)
        voice = sum(allv[k] * (w / tot) for k, w in mix)
        speed = 1 / rng.uniform(*LEN_RANGE) if LEN_RANGE else rng.uniform(0.8, 1.25)
        if concat:
            a1, a2, gap = rng.choice(CONCAT_OI), rng.choice(CONCAT_LUME), rng.uniform(0.03, 0.6)
            txt = f"{a1} <{gap:.2f}s> {a2}"

            def syn(t):
                return np.concatenate([r.audio.numpy() for r in pipe(t, voice=voice, speed=speed)])

            audio = np.concatenate([trim(syn(a1)), np.zeros(int(gap * 24000), np.float32), trim(syn(a2))])
        elif use_phonemes and rng.random() < 0.35:
            txt = rng.choice(phonemes)
            res = KPipeline.infer(model, txt, voice, speed)
            audio = res.audio.numpy()
        else:
            txt = rng.choice(texts)
            audio = np.concatenate([r.audio.numpy() for r in pipe(txt, voice=voice, speed=speed)])
        f = out / f"kokoro{'_cat' if concat else ''}_{i:06d}.wav"
        save(f, to16k(audio, 24000))
        meta.append(f"{f.name}\tkokoro\t{'+'.join(k for k, _ in mix)}\t{txt}")


def gen_say(texts, n, rng, out: Path, meta):
    lines = subprocess.run(["say", "-v", "?"], capture_output=True, text=True).stdout.splitlines()
    voices = sorted({ln.split(" (")[0].split("  ")[0].strip() for ln in lines if " pt_BR " in ln})
    with tempfile.TemporaryDirectory() as td:
        for i in range(n):
            v = rng.choice(voices)
            txt = rng.choice(texts)
            rate = rng.randrange(130, 230)
            aiff = Path(td) / "x.aiff"
            subprocess.run(["say", "-v", v, "-r", str(rate), "-o", str(aiff), txt], check=True)
            audio, sr = sf.read(aiff, dtype="float32")
            f = out / f"say_{i:06d}.wav"
            save(f, to16k(audio, sr))
            meta.append(f"{f.name}\tsay\t{v}@{rate}\t{txt}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--engine", choices=["piper", "piper_multi", "kokoro", "say"], required=True)
    ap.add_argument("--set", choices=["positive", "adversarial", "hard"], required=True)
    ap.add_argument("--len-min", type=float, default=None, help="length_scale mínimo (fala rápida < 1)")
    ap.add_argument("--len-max", type=float, default=None)
    ap.add_argument("--texts", help="substitui o conjunto: frases separadas por |")
    ap.add_argument("--concat", action="store_true", help="positivos por partes: oi + pausa + lume")
    ap.add_argument("--n", type=int, required=True)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--out", type=Path, required=True)
    a = ap.parse_args()
    a.out.mkdir(parents=True, exist_ok=True)
    done = a.out / f".done-{a.engine}{'-cat' if a.concat else ''}-{a.seed}"
    if done.exists():
        print(f"já gerado: {done}")
        return
    prefix = f"{a.engine}_cat" if a.concat else a.engine
    for old in a.out.glob(f"{prefix}_[0-9]*.wav"):
        old.unlink()
    (a.out / f"meta_{prefix}.tsv").unlink(missing_ok=True)
    rng = random.Random(a.seed)
    texts = {"positive": POSITIVE, "adversarial": ADVERSARIAL, "hard": HARD_NEGATIVE}[a.set]
    global LEN_RANGE
    if a.len_min is not None:
        LEN_RANGE = (a.len_min, a.len_max or 1.4)
    if a.texts:
        texts = a.texts.split("|")
    meta: list[str] = []
    if a.engine == "piper":
        gen_piper(texts, a.n, rng, a.out, meta)
    elif a.engine == "piper_multi":
        gen_piper_multi(texts, a.n, rng, a.out, meta, concat=a.concat)
    elif a.engine == "kokoro":
        gen_kokoro(texts, a.n, rng, a.out, meta, use_phonemes=a.set == "positive" and not a.texts, concat=a.concat)
    else:
        gen_say(texts, a.n, rng, a.out, meta)
    with open(a.out / f"meta_{prefix}.tsv", "w") as fh:
        fh.write("\n".join(meta) + "\n")
    done.touch()
    print(f"{a.engine}/{a.set}: {a.n} clipes em {a.out}")


if __name__ == "__main__":
    main()
