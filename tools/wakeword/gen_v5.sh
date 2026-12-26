#!/usr/bin/env bash
# Clipes TTS extras do v5 (issue #91): negativos difíceis em torno de "lume" (conjunto `hard` do
# gen_tts.py), com fala normal e rápida. Treino/val com Piper, Piper multi-locutor e Kokoro; teste
# com o `say` do macOS (motor nunca visto no treino). Saída em $WW_DATA/tts/<split>/hard.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
W=${WW_DATA:-$HOME/.cache/lume-wakeword}/tts
export PYTORCH_ENABLE_MPS_FALLBACK=1
# Filtra só o ruído de warning no log, mas devolve o código de saída real do gen_tts.py.
g() {
  local log rc=0
  log=$(mktemp "${TMPDIR:-/tmp}/gen_v5.XXXXXX")
  python -I "$here/gen_tts.py" "$@" >"$log" 2>&1 || rc=$?
  grep -v -i warn "$log" || true
  rm -f "$log"
  return "$rc"
}
pids=()
( g --engine piper       --set hard --n 3000 --seed 31 --len-min 0.6 --len-max 1.35 --out "$W/train/hard"
  g --engine piper       --set hard --n 200  --seed 41 --len-min 0.6 --len-max 1.35 --out "$W/val/hard" ) & pids+=("$!")
( g --engine piper_multi --set hard --n 5000 --seed 32 --len-min 0.6 --len-max 1.3 --out "$W/train/hard"
  g --engine piper_multi --set hard --n 200  --seed 42 --len-min 0.6 --len-max 1.3 --out "$W/val/hard" ) & pids+=("$!")
( g --engine kokoro      --set hard --n 4000 --seed 33 --len-min 0.7 --len-max 1.25 --out "$W/train/hard"
  g --engine kokoro      --set hard --n 200  --seed 43 --len-min 0.7 --len-max 1.25 --out "$W/val/hard" ) & pids+=("$!")
( g --engine say         --set hard --n 800  --seed 51 --out "$W/test/hard" ) & pids+=("$!")
rc=0
for p in "${pids[@]}"; do wait "$p" || rc=1; done
if (( rc != 0 )); then
  echo "gen_v5: falhou (algum gen_tts.py retornou erro); veja o log acima" >&2
  exit 1
fi
find "$W" -path '*hard*' -name '*.wav' | awk -F/ '{print $(NF-2)"/"$(NF-1)}' | sort | uniq -c
