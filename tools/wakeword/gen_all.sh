#!/usr/bin/env bash
# Gera todos os clipes TTS do spike (positivos e adversariais; treino/validação/teste).
# Teste usa o motor `say` do macOS, que não entra no treino.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
W=${WW_DATA:-$HOME/.cache/lume-wakeword}/tts
export PYTORCH_ENABLE_MPS_FALLBACK=1
g() { python -I "$here/gen_tts.py" "$@" 2>&1 | grep -v -i warn || true; }
( g --engine piper --set positive    --n 6000 --seed 1  --out "$W/train/pos"
  g --engine piper --set adversarial --n 3000 --seed 3  --out "$W/train/adv"
  g --engine piper --set positive    --n 400  --seed 11 --out "$W/val/pos"
  g --engine piper --set adversarial --n 300  --seed 13 --out "$W/val/adv" ) &
( g --engine kokoro --set positive    --n 8000 --seed 2  --out "$W/train/pos"
  g --engine kokoro --set positive    --n 600  --seed 12 --out "$W/val/pos" ) &
( g --engine kokoro --set adversarial --n 4000 --seed 4  --out "$W/train/adv"
  g --engine kokoro --set adversarial --n 300  --seed 14 --out "$W/val/adv" ) &
( g --engine say --set positive    --n 1000 --seed 21 --out "$W/test/pos"
  g --engine say --set adversarial --n 1000 --seed 23 --out "$W/test/adv"
  g --engine say --set positive --texts "Hey Jarvis|hey, Jarvis|Hey Jarvis!" --n 300 --seed 25 --out "$W/test/hey_jarvis" ) &
( g --engine piper_multi --set positive    --n 12000 --seed 5  --out "$W/train/pos"
  g --engine piper_multi --set positive    --n 600   --seed 15 --out "$W/val/pos" ) &
( g --engine piper_multi --set adversarial --n 6000  --seed 6  --out "$W/train/adv"
  g --engine piper_multi --set adversarial --n 300   --seed 16 --out "$W/val/adv" ) &
( g --engine piper_multi --set positive --concat --n 8000 --seed 7  --out "$W/train/pos"
  g --engine piper_multi --set positive --concat --n 400  --seed 17 --out "$W/val/pos" ) &
( g --engine kokoro      --set positive --concat --n 6000 --seed 8  --out "$W/train/pos"
  g --engine kokoro      --set positive --concat --n 300  --seed 18 --out "$W/val/pos" ) &
wait
find "$W" -name '*.wav' | awk -F/ '{print $(NF-2)"/"$(NF-1)}' | sort | uniq -c
