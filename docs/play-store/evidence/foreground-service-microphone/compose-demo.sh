#!/usr/bin/env bash
# Monta o MP4 final a partir dos segmentos de record-demo.sh: barra de legendas pt-BR
# embaixo da tela (não cobre a UI), cartão "tela apagada" entre os segmentos, H.264/yuv420p.
#
# Uso: compose-demo.sh <pasta-do-record-demo> <saída.mp4>
# Requer ffmpeg com drawtext (ex.: `mise x ffmpeg@8.1.2 -- ./compose-demo.sh ...`).
set -euo pipefail

RAW="${1:?pasta com seg-a.mp4, seg-b.mp4 e marks.txt}"
OUT="${2:?arquivo de saída .mp4}"
FONT=/System/Library/Fonts/Helvetica.ttc
W=720; H=1604; BAR=150

# Legenda = (início, fim, texto) por segmento; o fim de um passo é o início do próximo.
caption() { # $1 início $2 fim $3 texto (linhas separadas por \n literal)
  local f; f=$(mktemp "${TMPDIR:-/tmp}/cap.XXXXXX")
  printf '%b' "$3" > "$f"
  printf "drawtext=fontfile=%s:textfile=%s:fontsize=28:fontcolor=white:x=(w-text_w)/2:y=%d+(%d-text_h)/2:line_spacing=8:enable='between(t,%s,%s)'," \
    "$FONT" "$f" "$H" "$BAR" "$1" "$2"
}

seg_filter() { # $1 = lista de "início fim texto"
  local chain="pad=${W}:$((H+BAR)):0:0:color=0x1b1b1b,"
  while IFS='|' read -r s e t; do chain+=$(caption "$s" "$e" "$t"); done <<<"$1"
  echo "${chain%,}"
}

# Tempos das legendas = tempo do VÍDEO (screenrecord descarta quadros parados, então não bate
# com o relógio do record-demo.sh). Conferidos quadro a quadro; se regravar, reconfira (ver README).
FA=$(seg_filter "0|7|1. Abrir o Lume (tela inicial)\n(demonstração em emulador, dados fictícios)
7|11.5|2. Permissão de microfone\npedida pelo Android ao ligar “Sempre ouvindo”
11.5|17.5|3. Permissão concedida: “Sempre ouvindo” ligado\nescuta em primeiro plano iniciada
17.5|23.5|4. Notificação persistente do serviço em\nprimeiro plano (indicador verde de mic no topo)
23.5|30.5|5. O Android lista o Lume em “Apps ativos”\n(serviço em primeiro plano de microfone)
30.5|99|6. De volta ao app e depois à Home:\nnotificação persistente segue ativa")
FB=$(seg_filter "0|7.5|7. Tela acesa depois de apagada\n(serviço confirmado no cartão anterior)
7.5|11|8. Gaveta: notificação do Lume segue ativa\n(indicador verde de mic no topo)
11|14.5|9. Reabrir o app pela notificação\n(escuta ligada)
14.5|21|10. Ação “Parar” na notificação expandida
21|99|11. Escuta encerrada: a notificação some\ne “Sempre ouvindo” volta a “Desligado”")

OFFCARD="color=c=0x1b1b1b:s=${W}x$((H+BAR)):d=7,drawtext=fontfile=$FONT:text='Tela apagada':fontsize=52:fontcolor=white:x=(w-text_w)/2:y=200,drawtext=fontfile=$FONT:text='o serviço segue em primeiro plano':fontsize=34:fontcolor=white:x=(w-text_w)/2:y=300,drawtext=fontfile=$FONT:text='com o microfone ativo':fontsize=34:fontcolor=white:x=(w-text_w)/2:y=350,drawtext=fontfile=$FONT:text='Evidência (adb dumpsys, tela apagada)':fontsize=26:fontcolor=white:x=(w-text_w)/2:y=470,drawtext=fontfile=$FONT:text='mWakefulness=Asleep':fontsize=28:fontcolor=white:x=(w-text_w)/2:y=520,drawtext=fontfile=$FONT:text='isForeground=true · types=0x80 (microfone)':fontsize=28:fontcolor=white:x=(w-text_w)/2:y=565,drawtext=fontfile=$FONT:text='RECORD_AUDIO = foreground':fontsize=28:fontcolor=white:x=(w-text_w)/2:y=610,drawtext=fontfile=$FONT:text='(arquivo screen-off-check.txt)':fontsize=22:fontcolor=white:x=(w-text_w)/2:y=670,fps=30,format=yuv420p"

ffmpeg -y -hide_banner -loglevel error \
  -i "$RAW/seg-a.mp4" -i "$RAW/seg-b.mp4" \
  -filter_complex "[0:v]scale=${W}:${H},fps=30,${FA},format=yuv420p[a];[1:v]scale=${W}:${H},fps=30,${FB},format=yuv420p[b];${OFFCARD}[c];[a][c][b]concat=n=3:v=1:a=0[v]" \
  -map "[v]" -c:v libx264 -profile:v high -pix_fmt yuv420p -crf 26 -preset slow -movflags +faststart -an "$OUT"
ffprobe -v error -show_entries stream=codec_name,width,height,pix_fmt,duration:format=size -of default=nw=1 "$OUT"
