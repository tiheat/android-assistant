#!/usr/bin/env bash
# Regenera os PNGs/JPEGs desta pasta (macOS + Google Chrome). Uso: docs/play-store/src/gerar.sh
set -euo pipefail
cd "$(dirname "$0")"
CHROME="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
TMP="$(mktemp -d)"
shot() { # arquivo largura altura url
  "$CHROME" --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 \
    --virtual-time-budget=4000 --window-size="$2,$3" --screenshot="$1" "$4" ${5:-} >/dev/null 2>&1
}
H="file://$PWD"
shot "$TMP/icone.png" 512 512 "$H/icone.html"
shot "$TMP/destaque.png" 1024 500 "$H/destaque.html"
# PNG 32 bits opaco (alfa = 255) para o ícone; JPEG (sem alfa) para o gráfico de destaque
cp "$TMP/icone.png" ../icone-512.png; python3 -I png_rgba.py ../icone-512.png
sips -s format jpeg -s formatOptions 95 "$TMP/destaque.png" --out ../grafico-destaque-1024x500.jpg >/dev/null
n=1
while IFS='|' read -r nome img titulo sub; do
  q="?t=$(python3 -c 'import urllib.parse,sys;print(urllib.parse.quote(sys.argv[1]))' "$titulo")&s=$(python3 -c 'import urllib.parse,sys;print(urllib.parse.quote(sys.argv[1]))' "$sub")&i=$img"
  shot "$TMP/$nome.png" 1080 1920 "$H/shot.html$q"
  sips -s format jpeg -s formatOptions 95 "$TMP/$nome.png" --out "../screenshots/0${n}-$nome.jpg" >/dev/null
  n=$((n+1))
done <<'L'
escuta|main-listen-creme-light|Diga “Hey Jarvis”|O Lume fica ouvindo e atende por voz
conversa|main-speak-creme-light|Pergunte e ouça a resposta|Respostas faladas, em português
aparencia|settings-appearance-creme-light|Quatro temas, claro e escuro|Creme, Maré, Lavanda e Floresta
assistente|settings-system-creme-light|Assistente padrão do Android|Abre pelo gesto, até com a tela bloqueada
voz|settings-voice-litellm-creme-light|Escolha a voz do Lume|No aparelho ou pelo seu servidor LiteLLM
L
rm -rf "$TMP"
