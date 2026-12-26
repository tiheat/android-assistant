#!/usr/bin/env python3
"""Gera os golden files do microWakeWord para os testes do app (paridade Kotlin × Python).

Para cada WAV (PCM16 mono 16 kHz) roda exatamente o caminho do `evaluate.py`/`microwakeword.inference`:
`pymicro-features` 2.0.2 (passo 10 ms) → quantização da entrada como em `Model.quantize_input_data`
(float32 / escala + ponto zero, truncado para int8) → LiteRT (`ai-edge-litert` 2.5.0) com o modelo
streaming de estado interno, uma inferência a cada 3 fatias → saída uint8 / 255 → média das
últimas 5 inferências (`np.convolve(..., 'full')[:n]`, com zeros antes da primeira).

Saída (JSON, um objeto por WAV): features uint16 de cada fatia (base64 little-endian), entradas
int8 de cada inferência (base64), saídas uint8 cruas, probabilidades e scores suavizados.

Diferença conhecida: o numpy faz *wrap* em `astype(int8)` quando o valor passa de 127 (feature
> ~26,0); o app satura em [-128, 127] como o ESPHome. Este script avisa se algum WAV cair nesse caso
(os fixtures do repositório não caem).

Uso: python -I tools/wakeword/golden.py --model oi_lume_v3.tflite --out golden.json a.wav b.wav ...
     python -I tools/wakeword/golden.py --pad SEED --model ... --write-padded DIR clip.wav ...
       (gera o fixture com 1,0 s antes e 0,6 s depois e piso de ruído gaussiano σ=3, como o evaluate.py)
"""
import argparse
import base64
import json
from pathlib import Path

import numpy as np
import soundfile as sf

SR = 16000
WINDOW = 5


def features(audio: np.ndarray) -> np.ndarray:
    from pymicro_features import MicroFrontend

    fe = MicroFrontend()
    b = audio.astype(np.int16).tobytes()
    out, i = [], 0
    # Igual ao generate_features_for_clip do microWakeWord (o último bloco de 160 que fecha
    # exatamente no fim do arquivo não é processado).
    while i + 160 * 2 < len(b):
        r = fe.process_samples(b[i : i + 320])
        i += r.samples_read * 2
        if r.features:
            out.append([int(round(v / 0.0390625)) for v in r.features])
    return np.asarray(out, dtype=np.uint16).reshape(-1, 40)


def run(model_path: str, audio: np.ndarray) -> dict:
    from ai_edge_litert.interpreter import Interpreter

    it = Interpreter(model_path=model_path)
    it.allocate_tensors()
    inp = it.get_input_details()[0]
    outd = it.get_output_details()[0]
    scale = inp["quantization_parameters"]["scales"][0]
    zp = inp["quantization_parameters"]["zero_points"][0]
    it.set_tensor(inp["index"], np.zeros(inp["shape"], dtype=np.int8))

    feats_u16 = features(audio)
    feats = feats_u16.astype(np.float32) * np.float32(0.0390625)
    raw_q = feats / scale + zp
    if raw_q.size and (raw_q.max() >= 128 or raw_q.min() < -128):
        print(f"AVISO: entrada fora de int8 (numpy faz wrap; o app satura): max {raw_q.max():.2f}")
    q = raw_q.astype(np.int8)
    n = inp["shape"][1]
    inputs, raw, probs = [], [], []
    for last in range(n, len(q) + 1, n):
        chunk = q[last - n : last]
        it.set_tensor(inp["index"], chunk.reshape(inp["shape"]))
        it.invoke()
        o = int(it.get_tensor(outd["index"])[0][0])
        inputs.append(chunk.reshape(-1))
        raw.append(o)
        probs.append(np.float32(o - outd["quantization_parameters"]["zero_points"][0]) / np.float32(255.0))
    p = np.asarray(probs, dtype=np.float32)
    smooth = np.convolve(p, np.ones(WINDOW, dtype=np.float32) / WINDOW, mode="full")[: len(p)] if len(p) else p
    return {
        "samples": int(len(audio)),
        "frames": int(len(feats_u16)),
        "features_u16_b64": base64.b64encode(feats_u16.astype("<u2").tobytes()).decode(),
        "inputs_i8_b64": base64.b64encode(np.asarray(inputs, dtype=np.int8).tobytes()).decode(),
        "raw_u8": raw,
        "probabilities": [float(x) for x in p],
        "scores": [float(x) for x in smooth],
        "max_score": float(smooth.max()) if len(smooth) else 0.0,
    }


def load(f: Path) -> np.ndarray:
    a, sr = sf.read(str(f), dtype="int16", always_2d=True)
    assert sr == SR, f"{f}: {sr} Hz (esperado 16 kHz)"
    return a[:, 0]


def pad(audio: np.ndarray, seed: int) -> np.ndarray:
    rng = np.random.default_rng(seed)
    x = np.concatenate([np.zeros(SR, np.float32), audio.astype(np.float32), np.zeros(int(0.6 * SR), np.float32)])
    x += rng.normal(0, 3.0, size=x.shape).astype(np.float32)
    return np.clip(x, -32768, 32767).astype(np.int16)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True)
    ap.add_argument("--out", type=Path)
    ap.add_argument("--pad", type=int, help="semente do piso de ruído (com --write-padded)")
    ap.add_argument("--write-padded", type=Path, help="diretório para gravar os WAVs com padding")
    ap.add_argument("wavs", nargs="+", type=Path)
    a = ap.parse_args()
    res = {}
    for f in a.wavs:
        audio = load(f)
        if a.write_padded is not None:
            audio = pad(audio, a.pad or 0)
            a.write_padded.mkdir(parents=True, exist_ok=True)
            dst = a.write_padded / f.name
            sf.write(str(dst), audio, SR, subtype="PCM_16")
            f = dst
        r = run(a.model, audio)
        res[f.name] = r
        print(f"{f.name}\tmax {r['max_score']:.3f}\tframes {r['frames']}")
    if a.out:
        a.out.write_text(json.dumps(res, indent=1) + "\n")


if __name__ == "__main__":
    main()
