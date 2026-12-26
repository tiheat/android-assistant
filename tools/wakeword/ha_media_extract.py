#!/usr/bin/env python3
"""Extrai trechos de áudio da biblioteca do Jellyfin (Home Assistant) como negativos (issue #91).

Lê a sondagem de `ha_media_probe.sh`, sorteia trechos (seed fixa) por título e idioma e roda o
`jellyfin-ffmpeg` dentro do container do Jellyfin via SSH, recebendo WAV 16 kHz mono PCM16 pela
saída padrão. Nada é gravado no HA; os WAVs ficam em $WW_DATA/ha_media/<split>/ (fora do git).

Config privada (fora do git): $WW_DATA/ha.env (HA_HOST, JELLYFIN_CONTAINER) e o plano de títulos
$WW_DATA/ha_media/plan.tsv (linhas "split<TAB>título<TAB>idioma<TAB>nº de trechos"; train/test
com títulos disjuntos), ou variáveis de ambiente. Nenhum título/container pessoal fica no repo.

USO PESSOAL E PRIVADO: mídia do próprio usuário, só para treinar/avaliar o modelo de voz dele.
Não redistribuir nem commitar (ver DATA_SOURCES.md).

Split por TÍTULO (sem vazamento): o plano de teste só entra no teste.

Uso: python -I ha_media_extract.py [--seg-s 360] [--plan ARQUIVO] [--dry-run]
"""
import argparse
import base64
import hashlib
import os
import random
import shlex
import subprocess
import sys
from pathlib import Path

DATA = Path(os.environ.get("WW_DATA", Path.home() / ".cache" / "lume-wakeword"))
OUT = DATA / "ha_media"
FFMPEG = "/usr/lib/jellyfin-ffmpeg/ffmpeg"


def load_ha_env() -> dict:
    vals = {}
    f = DATA / "ha.env"
    if f.exists():
        for ln in f.read_text().splitlines():
            ln = ln.strip()
            if not ln or ln.startswith("#") or "=" not in ln:
                continue
            k, v = ln.split("=", 1)
            v = v.strip()
            if len(v) >= 2 and v[0] == v[-1] and v[0] in "'\"":
                v = v[1:-1]
            vals[k.strip()] = v
    for k in ("HA_HOST", "JELLYFIN_CONTAINER"):
        if os.environ.get(k):
            vals[k] = os.environ[k]
    return vals


def load_plan(path: Path) -> dict:
    plans = {"train": [], "test": []}
    if not path.exists():
        sys.exit(f"plano privado não encontrado: {path} (linhas split<TAB>título<TAB>idioma<TAB>n)")
    for ln in path.read_text().splitlines():
        ln = ln.strip()
        if not ln or ln.startswith("#"):
            continue
        parts = ln.split("\t")
        if len(parts) < 4 or parts[0] not in plans:
            sys.exit(f"linha inválida no plano {path}: {ln!r}")
        plans[parts[0]].append((parts[1], parts[2], int(parts[3])))
    return plans


def title_of(path: str) -> str:
    p = path.split("/")
    return p[4] if p[3] == "filmes" else p[4]


def load_probe(f: Path):
    items = []
    for ln in f.read_text().splitlines():
        path, dur, tracks = (ln.split("\t") + ["", ""])[:3]
        if not dur:
            continue
        by_idx = {}  # o ffprobe repete a mesma faixa quando há várias tags; junta pelo índice
        for t in tracks.split(","):
            parts = t.split(":")
            if not parts[0]:
                continue
            if not by_idx.get(parts[0]):
                by_idx[parts[0]] = parts[1] if len(parts) > 1 else ""
        langs = list(by_idx.values())
        items.append({"path": path, "dur": int(dur), "title": title_of(path), "langs": langs})
    return items


def pick(items, plan, rng, seg_s):
    out = []
    for title, lang, n in plan:
        cands = [x for x in items if x["title"] == title and x["dur"] > seg_s * 3]
        rng.shuffle(cands)
        for k in range(n):
            it = cands[k % len(cands)]
            langs = it["langs"]
            ai = langs.index(lang) if lang in langs else (0 if len(langs) == 1 or lang == "por" and not any(langs) else None)
            if ai is None:
                print(f"sem faixa {lang}: {it['path']}", file=sys.stderr)
                continue
            st = rng.randint(int(it["dur"] * 0.1), int(it["dur"] * 0.9) - seg_s)
            out.append((it, ai, lang, st))
    return out


def extract(it, ai, st, seg_s, dst: Path, ha_host: str, container: str):
    b64 = base64.b64encode(it["path"].encode()).decode()
    remote = (f'f=$(echo {b64} | base64 -d); sudo docker exec {shlex.quote(container)} {shlex.quote(FFMPEG)} '
              f'-nostdin -v error -ss {st} -t {seg_s} -i "$f" -map 0:a:{ai} -ac 1 -ar 16000 -c:a pcm_s16le '
              f'-f wav - </dev/null')
    tmp = dst.with_suffix(".tmp")
    with open(tmp, "wb") as fh:
        r = subprocess.run(["ssh", "-o", "BatchMode=yes", ha_host, remote], stdout=fh)
    if r.returncode != 0 or tmp.stat().st_size < 16000 * 2 * 30:
        tmp.unlink(missing_ok=True)
        return False
    tmp.rename(dst)
    return True


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--seg-s", type=int, default=360)
    ap.add_argument("--plan", type=Path, default=None)
    ap.add_argument("--dry-run", action="store_true")
    a = ap.parse_args()
    env = load_ha_env()
    ha_host = env.get("HA_HOST")
    container = env.get("JELLYFIN_CONTAINER")
    if not ha_host or not container:
        sys.exit("defina HA_HOST e JELLYFIN_CONTAINER em $WW_DATA/ha.env ou no ambiente")
    plan_path = a.plan or (OUT / "plan.tsv")
    plans = load_plan(plan_path)
    items = load_probe(OUT / "probe.tsv")
    rng = random.Random(91)
    manifest = []
    for split in ("train", "test"):
        plan = plans[split]
        (OUT / split).mkdir(parents=True, exist_ok=True)
        for it, ai, lang, st in pick(items, plan, rng, a.seg_s):
            h = hashlib.sha1(f"{it['path']}|{ai}|{st}".encode()).hexdigest()[:10]
            dst = OUT / split / f"{lang}_{h}.wav"
            manifest.append(f"{split}\t{dst.name}\t{lang}\t{it['title']}\t{st}\t{a.seg_s}")
            if a.dry_run or dst.exists():
                continue
            ok = extract(it, ai, st, a.seg_s, dst, ha_host, container)
            print(("ok " if ok else "FALHOU ") + f"{split} {lang} {it['title']} @{st}s", flush=True)
    (OUT / "manifest.tsv").write_text("\n".join(manifest) + "\n")
    print(f"{len(manifest)} trechos planejados; manifesto em {OUT / 'manifest.tsv'}")


if __name__ == "__main__":
    main()
