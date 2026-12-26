#!/usr/bin/env python3
"""Baixa as fontes de dados/vozes do spike microWakeWord "oi lume" em $WW_DATA.

Cada fonte tem licença registrada em tools/wakeword/DATA_SOURCES.md. Revisões do Hugging Face
fixadas por commit para reprodutibilidade. Nada aqui é dado do usuário.

Uso: python -I tools/wakeword/download.py [fonte ...]   (sem argumentos: todas)
"""
import os
import sys
import tarfile
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

DATA = Path(os.environ.get("WW_DATA", Path.home() / ".cache" / "lume-wakeword"))

HF = "https://huggingface.co"
REV = {
    "mls": "2e83e61823b4c47dcbcb1980bb88601274127609",
    "rir": "b824a1ef2821f112fda0b9cb26e4278c62b425bb",
    "fleurs": "70bb2e84b976b7e960aa89f1c648e09c59f894dd",
    "mww": "0da95f94302ca2f4aae3b18fc6560fa6d2bba3d1",
    "piper": "6992629d6fdfcf57cbf19cae34e747a532a390f6",
    "kokoro": "f3ff3571791e39611d31c381e3a41a3af07b4987",
}

PIPER_VOICES = [
    "pt/pt_BR/cadu/medium/pt_BR-cadu-medium",
    "pt/pt_BR/edresson/medium/pt_BR-edresson-medium",
    "pt/pt_BR/faber/medium/pt_BR-faber-medium",
    "pt/pt_BR/jeff/medium/pt_BR-jeff-medium",
    "pt/pt_PT/tugão/medium/pt_PT-tugão-medium",
]
# Multi-locutor em inglês, fonemizadas em pt-BR (pseudo-locutores com sotaque variado).
PIPER_MULTI = [
    "en/en_US/libritts_r/medium/en_US-libritts_r-medium",
    "en/en_GB/vctk/medium/en_GB-vctk-medium",
]

# Quantos tarballs (locutor/livro) do train do MLS-pt baixar (~70 MB / ~1 h cada).
MLS_TRAIN_TARS = int(os.environ.get("WW_MLS_TRAIN_TARS", "24"))


def fetch(url: str, dest: Path) -> Path:
    if dest.exists() and dest.stat().st_size > 0:
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    print(f"↓ {url}", flush=True)
    req = urllib.request.Request(urllib.parse.quote(url, safe=":/?=&"), headers={"User-Agent": "wakeword-spike"})
    with urllib.request.urlopen(req) as r, open(tmp, "wb") as f:
        while chunk := r.read(1 << 20):
            f.write(chunk)
    tmp.rename(dest)
    return dest


def hf_tree(repo: str, path: str, rev: str) -> list[str]:
    import json

    url = f"{HF}/api/{repo}/tree/{rev}/{path}"
    with urllib.request.urlopen(urllib.parse.quote(url, safe=":/?=&")) as r:
        return [x["path"] for x in json.load(r) if x["type"] == "file"]


def untar(archive: Path, out: Path) -> None:
    marker = out / f".done-{archive.name}"
    if marker.exists():
        return
    out.mkdir(parents=True, exist_ok=True)
    with tarfile.open(archive) as t:
        t.extractall(out, filter="data")
    marker.touch()


def piper():
    for v in PIPER_VOICES:
        for ext in (".onnx", ".onnx.json"):
            fetch(f"{HF}/rhasspy/piper-voices/resolve/{REV['piper']}/{v}{ext}", DATA / "voices/piper" / (Path(v).name + ext))
        card = str(Path(v).parent / "MODEL_CARD")
        fetch(f"{HF}/rhasspy/piper-voices/resolve/{REV['piper']}/{card}", DATA / "voices/piper" / (Path(v).name + ".MODEL_CARD"))


def piper_multi():
    for v in PIPER_MULTI:
        for ext in (".onnx", ".onnx.json"):
            fetch(f"{HF}/rhasspy/piper-voices/resolve/{REV['piper']}/{v}{ext}", DATA / "voices/piper_multi" / (Path(v).name + ext))
        card = str(Path(v).parent / "MODEL_CARD")
        fetch(f"{HF}/rhasspy/piper-voices/resolve/{REV['piper']}/{card}", DATA / "voices/piper_multi" / (Path(v).name + ".MODEL_CARD"))


def kokoro():
    base = f"{HF}/hexgrad/Kokoro-82M/resolve/{REV['kokoro']}"
    for f in ("kokoro-v1_0.pth", "config.json"):
        fetch(f"{base}/{f}", DATA / "voices/kokoro" / f)
    for p in hf_tree("models/hexgrad/Kokoro-82M", "voices", REV["kokoro"]):
        fetch(f"{base}/{p}", DATA / "voices/kokoro" / p)


def mls():
    repo = "datasets/facebook/multilingual_librispeech"
    base = f"{HF}/datasets/facebook/multilingual_librispeech/resolve/{REV['mls']}"
    fetch(f"{base}/data/mls_portuguese/LICENSE", DATA / "mls_pt/LICENSE")
    for split, limit in (("dev", None), ("test", None), ("train", MLS_TRAIN_TARS)):
        tars = sorted(hf_tree(repo, f"data/mls_portuguese/{split}/audio", REV["mls"]))
        if limit:
            # amostragem espaçada para variar locutores
            step = max(1, len(tars) // limit)
            tars = tars[::step][:limit]
        for p in tars:
            a = fetch(f"{base}/{p}", DATA / "dl/mls_pt" / split / Path(p).name)
            untar(a, DATA / "mls_pt" / split)


def fleurs():
    base = f"{HF}/datasets/google/fleurs/resolve/{REV['fleurs']}/data/pt_br/audio"
    for split in ("train", "dev", "test"):
        a = fetch(f"{base}/{split}.tar.gz", DATA / "dl/fleurs_pt" / f"{split}.tar.gz")
        untar(a, DATA / "fleurs_pt" / split)


def rir():
    base = f"{HF}/datasets/davidscripka/MIT_environmental_impulse_responses/resolve/{REV['rir']}"
    for p in hf_tree("datasets/davidscripka/MIT_environmental_impulse_responses", "16khz", REV["rir"]):
        fetch(f"{base}/{p}", DATA / "rir_mit" / Path(p).name)


def musan():
    a = fetch("https://www.openslr.org/resources/17/musan.tar.gz", DATA / "dl/musan.tar.gz")
    untar(a, DATA)


def dinner_party_eval():
    # SÓ AVALIAÇÃO (CC BY-NC 4.0): permite comparar FA/h com os números oficiais do microWakeWord.
    a = fetch(f"{HF}/datasets/kahrendt/microwakeword/resolve/{REV['mww']}/dinner_party_eval.zip", DATA / "dl/dinner_party_eval.zip")
    out = DATA / "eval_only"
    if not (out / "dinner_party_eval").exists():
        with zipfile.ZipFile(a) as z:
            z.extractall(out)


def baselines():
    oww = "https://github.com/dscripka/openWakeWord/releases/download/v0.5.1"
    for f in ("melspectrogram.onnx", "embedding_model.onnx", "hey_jarvis_v0.1.onnx"):
        fetch(f"{oww}/{f}", DATA / "baselines/oww" / f)
    mww = "https://raw.githubusercontent.com/esphome/micro-wake-word-models/main/models/v2"
    for f in ("hey_jarvis.tflite", "hey_jarvis.json", "okay_nabu.tflite", "okay_nabu.json"):
        fetch(f"{mww}/{f}", DATA / "baselines/mww" / f)


SOURCES = {f.__name__: f for f in (piper, piper_multi, kokoro, rir, baselines, fleurs, mls, dinner_party_eval, musan)}

if __name__ == "__main__":
    names = sys.argv[1:] or list(SOURCES)
    for n in names:
        print(f"== {n}", flush=True)
        SOURCES[n]()
    print(f"ok: {DATA}")
