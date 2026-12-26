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
11.5|17.5|3. Permissão concedida, “Sempre ouvindo” ligado\nindicador de microfone na barra de status
17.5|23.5|4. Notificação persistente do serviço\nem primeiro plano (com ação “Parar”)
23.5|30|5. O Android lista o Lume em “Apps ativos”\n(serviço em primeiro plano de microfone)
30|99|6. App em segundo plano (Home):\nnotificação e microfone seguem ativos")
FB=$(seg_filter "0|7.5|7. Tela acesa depois de apagada:\no serviço seguiu em primeiro plano
7.5|12|8. Notificação do serviço e indicador\nde microfone ainda ativos
12|16|9. Reabrir o app pela notificação\n(escuta ligada)
16|23|10. Parar a escuta pela ação “Parar”\nda notificação
23|99|11. Serviço encerrado: a notificação some\ne o indicador de microfone desaparece")

OFFCARD="color=c=0x1b1b1b:s=${W}x$((H+BAR)):d=4,drawtext=fontfile=$FONT:text='Tela apagada':fontsize=52:fontcolor=white:x=(w-text_w)/2:y=(h/2)-70,drawtext=fontfile=$FONT:text='o serviço segue em primeiro plano':fontsize=34:fontcolor=white:x=(w-text_w)/2:y=(h/2)+10,drawtext=fontfile=$FONT:text='com o microfone ativo':fontsize=34:fontcolor=white:x=(w-text_w)/2:y=(h/2)+60,fps=30,format=yuv420p"

ffmpeg -y -hide_banner -loglevel error \
  -i "$RAW/seg-a.mp4" -i "$RAW/seg-b.mp4" \
  -filter_complex "[0:v]scale=${W}:${H},fps=30,${FA},format=yuv420p[a];[1:v]scale=${W}:${H},fps=30,${FB},format=yuv420p[b];${OFFCARD}[c];[a][c][b]concat=n=3:v=1:a=0[v]" \
  -map "[v]" -c:v libx264 -profile:v high -pix_fmt yuv420p -crf 26 -preset slow -movflags +faststart -an "$OUT"
ffprobe -v error -show_entries stream=codec_name,width,height,pix_fmt,duration:format=size -of default=nw=1 "$OUT"
