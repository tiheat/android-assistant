#!/usr/bin/env bash
# Grava trechos de TV ao vivo do Dispatcharr (Home Assistant) como negativos de TV (issue #91).
# O ffmpeg roda dentro do container do Dispatcharr, lê o canal pelo proxy interno e manda WAV
# 16 kHz mono pela saída padrão; nada fica gravado no HA. Saída em $WW_DATA/ha_tv/<split>/.
#
# Config privada (fora do git): $WW_DATA/ha.env com HA_HOST, DISPATCHARR_CONTAINER e
# DISPATCHARR_M3U_URL, e $WW_DATA/ha_tv/channels.tsv (linhas "split<TAB>nome do canal"), ou as
# mesmas variáveis no ambiente e CHANNELS_FILE apontando o TSV. Nada de host/container/canais
# pessoais no repositório.
#
# USO PESSOAL E PRIVADO (TV do próprio usuário); não redistribuir nem commitar (DATA_SOURCES.md).
#
#   tools/wakeword/ha_tv_record.sh [segundos por canal, padrão 300]
set -uo pipefail
WW_DATA=${WW_DATA:-$HOME/.cache/lume-wakeword}
if [[ -f $WW_DATA/ha.env ]]; then set -a; . "$WW_DATA/ha.env"; set +a; fi
: "${HA_HOST:?defina HA_HOST em \$WW_DATA/ha.env ou no ambiente}"
: "${DISPATCHARR_CONTAINER:?defina DISPATCHARR_CONTAINER em \$WW_DATA/ha.env ou no ambiente}"
: "${DISPATCHARR_M3U_URL:?defina DISPATCHARR_M3U_URL em \$WW_DATA/ha.env ou no ambiente}"
W=$WW_DATA/ha_tv
SECS=${1:-300}
CHANNELS_FILE=${CHANNELS_FILE:-$W/channels.tsv}
[[ -s $CHANNELS_FILE ]] || { echo "FALHOU: $CHANNELS_FILE não existe (linhas split<TAB>canal)" >&2; exit 1; }
# O proxy do Dispatcharr mantém a conexão aberta: o `timeout` garante o fim do ffmpeg.
mkdir -p "$W/train" "$W/test"
q_cont=$(printf '%q' "$DISPATCHARR_CONTAINER")
q_url=$(printf '%q' "$DISPATCHARR_M3U_URL")
m3u=$(ssh -o BatchMode=yes "$HA_HOST" "curl -s $q_url")
while IFS=$'\t' read -r split name || [[ -n ${split:-} ]]; do
  [[ -z ${split:-} || $split == \#* || -z ${name:-} ]] && continue
  url=$(printf '%s\n' "$m3u" | grep -A1 -F ",$name" | tail -1 | tr -d '\r')
  [[ $url == http* ]] || { echo "FALHOU (canal não achado): $name"; continue; }
  out="$W/$split/$(echo "$name" | tr -c 'A-Za-z0-9' _ | tr -s _).wav"
  [[ -s $out ]] && { echo "já existe: $out"; continue; }
  ssh -o BatchMode=yes "$HA_HOST" "sudo docker exec $q_cont timeout -s INT $((SECS + 20)) ffmpeg -nostdin -v error -rw_timeout 15000000 -i '$url' -t $SECS -vn -ac 1 -ar 16000 -c:a pcm_s16le -f wav - </dev/null" > "$out.tmp"
  sz=$(stat -f %z "$out.tmp" 2>/dev/null || stat -c %s "$out.tmp")
  if (( sz > 16000 * 2 * 60 )); then mv "$out.tmp" "$out"; echo "ok $split $name ($((sz / 32000)) s)"; else rm -f "$out.tmp"; echo "FALHOU (sem áudio): $name"; fi
done < "$CHANNELS_FILE"
