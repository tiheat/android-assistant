#!/usr/bin/env bash
# Lista os vídeos da biblioteca do Jellyfin no Home Assistant com duração e faixas de áudio
# (idioma/codec), para escolher trechos de negativos (ADR 0027, issue #91). Só leitura.
#
# Config privada (fora do git): $WW_DATA/ha.env com HA_HOST, JELLYFIN_CONTAINER e
# JELLYFIN_MEDIA_DIRS (pastas de mídia dentro do container, separadas por espaço), ou as mesmas
# variáveis no ambiente. Nada de host/container/pastas pessoais no repositório.
#
#   tools/wakeword/ha_media_probe.sh > $WW_DATA/ha_media/probe.tsv
#
# Saída TSV: arquivo, duração_s, faixas "índice:idioma:codec:canais" separadas por vírgula.
set -euo pipefail
WW_DATA=${WW_DATA:-$HOME/.cache/lume-wakeword}
if [[ -f $WW_DATA/ha.env ]]; then set -a; . "$WW_DATA/ha.env"; set +a; fi
: "${HA_HOST:?defina HA_HOST em \$WW_DATA/ha.env ou no ambiente}"
: "${JELLYFIN_CONTAINER:?defina JELLYFIN_CONTAINER em \$WW_DATA/ha.env ou no ambiente}"
: "${JELLYFIN_MEDIA_DIRS:?defina JELLYFIN_MEDIA_DIRS em \$WW_DATA/ha.env ou no ambiente}"
# Pastas separadas por espaço na config privada; repassa como argumentos (caminhos sem espaço).
# shellcheck disable=SC2086
media_dirs=($JELLYFIN_MEDIA_DIRS)
ssh -o BatchMode=yes -o ConnectTimeout=10 "$HA_HOST" 'bash -s' -- "$JELLYFIN_CONTAINER" "${media_dirs[@]}" <<'EOF'
set -euo pipefail
J=$1
shift
sudo docker exec "$J" bash -s -- "$@" <<'INNER'
set -euo pipefail
P=/usr/lib/jellyfin-ffmpeg/ffprobe
find "$@" -type f \( -name "*.mkv" -o -name "*.mp4" \) | sort | while read -r f; do
  d=$("$P" -v error -show_entries format=duration -of csv=p=0 "$f" </dev/null | cut -d. -f1)
  a=$("$P" -v error -select_streams a -show_entries stream=index,codec_name,channels:stream_tags=language -of csv=p=0 "$f" </dev/null | awk -F, '{printf "%s%s:%s:%s:%s", (NR>1?",":""), $1, $4, $2, $3}')
  printf "%s\t%s\t%s\n" "$f" "$d" "$a"
done
INNER
EOF
