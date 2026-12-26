#!/usr/bin/env bash
# Coleta guiada de voz real no A32 para avaliar o spike "oi, lume" (ADR 0027).
#
# Usa o modo de diagnóstico `collect=1` do próprio app (build debuggable): o app grava janelas de
# 30 s do mesmo AudioRecord que alimenta a wake word em files/diag/collect/. O limiar vai a 1.0
# durante a coleta para o hey_jarvis não disparar (nada de STT/LLM, nenhum áudio sai do aparelho).
# O Mac dá as deixas (voz "Luciana" + bipe) e anota os instantes no relógio do aparelho; depois
# `pull` copia as janelas para $WW_DATA/real/ (fora do git) e `teardown` restaura o wake.conf.
#
#   tools/wakeword/a32_collect.sh setup      # grava wake.conf de coleta e limpa collect/
#   tools/wakeword/a32_collect.sh run [S..]  # roteiro guiado (todas as sessões ou só as citadas)
#   tools/wakeword/a32_collect.sh pull       # copia janelas + manifesto para $WW_DATA/real/<data>/
#   tools/wakeword/a32_collect.sh teardown   # apaga wake.conf e as gravações do aparelho
#
# Pré-requisitos: A32 por USB (ANDROID_SERIAL), app Lume debug com "Sempre ouvindo" ligado.
set -euo pipefail

PKG=${PKG:-com.tiago.lume}
# Sem serial pessoal no repo: informe o aparelho via ambiente (ex.: adb devices).
: "${ANDROID_SERIAL:?defina ANDROID_SERIAL com o serial do aparelho (veja adb devices)}"
export ANDROID_SERIAL
WW_DATA=${WW_DATA:-$HOME/.cache/lume-wakeword}
STAMP_FILE=$WW_DATA/real/.current
VOICE=${VOICE:-Luciana}
CUE_EVERY=${CUE_EVERY:-4}
PREP=${PREP:-20}

# adb shell junta os argumentos numa string só: o comando vai inteiro, entre aspas, para o sh remoto
adb_sh() { adb shell "run-as $PKG sh -c '$1'"; }
dev_ms() { adb shell date +%s%3N | tr -d '\r'; }
speak() { say -v "$VOICE" "$1"; }
tick() { afplay /System/Library/Sounds/Tink.aiff & }
done_sound() { afplay /System/Library/Sounds/Glass.aiff; }

# id|tipo|repetições ou segundos|instrução falada
SESSIONS=(
  "p1_perto|pos|20|Sessão um. Celular na mão, a uns trinta centímetros, voz normal. A cada bipe, diga a frase de ativação uma vez."
  "p2_mesa_1m|pos|20|Sessão dois. Celular na mesa, você a um metro, voz normal. A cada bipe, diga a frase uma vez."
  "p3_longe_3m|pos|15|Sessão três. Afaste-se uns três metros do celular, ou vá para o outro lado do cômodo. A cada bipe, diga a frase."
  "p4_variado|pos|20|Sessão quatro. Celular a um metro. A cada bipe, diga a frase variando: rápido, devagar, baixinho, mais alto, como se estivesse cansado."
  "p5_bolso|pos|15|Sessão cinco. Coloque o celular no bolso, ou na bolsa, e fique em pé. A cada bipe, diga a frase."
  "p6_tv|pos|20|Sessão seis. Ligue a TV ou uma música em volume normal. Celular na mesa a um metro. A cada bipe, diga a frase."
  "j1_perto|jar|10|Sessão de comparação. Celular na mão, a trinta centímetros. A cada bipe, diga hey jarvis, em inglês."
  "j2_mesa_1m|jar|10|Celular na mesa, você a um metro. A cada bipe, diga hey jarvis."
  "j6_tv|jar|10|Com a TV ou música ligada em volume normal, celular a um metro. A cada bipe, diga hey jarvis."
  "n1_fala|neg|180|Sessão sete, sem a frase de ativação. Desligue a TV. Durante três minutos, fale normalmente: conte como foi seu dia, leia algo em voz alta. Não diga a frase de ativação."
  "n2_parecidas|neg|120|Sessão oito, sem a frase de ativação. Durante dois minutos, leia em voz alta a lista de frases parecidas, devagar, e repita a lista se acabar. As frases são: oi, tudo bem. oi, Lucas. oi, Luma. o lume. volume. liga a luz. oi, Lula. lume. oi, lumi. vou lá."
  "n3_tv|neg|600|Sessão nove. Ligue a TV ou música em volume normal e não fale nada por dez minutos. O celular fica na mesa."
)

cmd_setup() {
  mkdir -p "$WW_DATA/real"
  adb_sh 'mkdir -p files/diag && rm -rf files/diag/collect && printf "threshold=1.0\ncollect=1\nmax_files=1000\n" > files/diag/wake.conf && cat files/diag/wake.conf'
  date +%Y%m%d-%H%M > "$STAMP_FILE"
  echo "pronto: ligue 'Sempre ouvindo' no Lume; as janelas aparecem em files/diag/collect a cada 30 s"
}

cmd_run() {
  local stamp; stamp=$(cat "$STAMP_FILE")
  local man=$WW_DATA/real/$stamp.manifest.tsv
  local want=("$@")
  speak "Vamos começar. Cada sessão começa depois desta voz e termina com um som de sino."
  for s in "${SESSIONS[@]}"; do
    IFS='|' read -r id kind n text <<<"$s"
    if ((${#want[@]})) && [[ ! " ${want[*]} " =~ " $id " ]]; then continue; fi
    speak "$text"
    speak "Você tem $PREP segundos para se preparar."
    sleep "$PREP"
    speak "Começando."
    sleep 1
    local start; start=$(dev_ms)
    local cues=()
    if [[ $kind != neg ]]; then
      for ((i = 0; i < n; i++)); do
        cues+=("$(dev_ms)"); tick; sleep "$CUE_EVERY"
      done
    else
      sleep "$n"
    fi
    local end; end=$(dev_ms)
    done_sound
    printf '%s\t%s\t%s\t%s\t%s\n' "$id" "$kind" "$start" "$end" "$(IFS=,; echo "${cues[*]:-}")" >>"$man"
    echo "[$id] ok ($(((end - start) / 1000)) s)"
  done
  speak "Fim da coleta. Obrigado."
  echo "aguarde 35 s para a última janela ser gravada antes do pull"
}

cmd_pull() {
  local stamp; stamp=$(cat "$STAMP_FILE")
  local out=$WW_DATA/real/$stamp
  mkdir -p "$out/collect"
  for f in $(adb_sh 'ls files/diag/collect' | tr -d '\r' | grep '\.wav$'); do
    [[ -s $out/collect/$f ]] || adb exec-out run-as "$PKG" cat "files/diag/collect/$f" >"$out/collect/$f"
  done
  cp -f "$WW_DATA/real/$stamp.manifest.tsv" "$out/manifest.tsv" 2>/dev/null || true
  echo "$(ls "$out/collect" | wc -l | tr -d ' ') janelas em $out"
}

cmd_teardown() {
  adb_sh 'rm -rf files/diag/collect files/diag/kws_last.wav files/diag/wake.conf'
  echo "wake.conf e gravações removidos do aparelho (cópias locais ficam em $WW_DATA/real)"
}

case ${1:-} in
  setup) cmd_setup ;;
  run) shift; cmd_run "$@" ;;
  pull) cmd_pull ;;
  teardown) cmd_teardown ;;
  *) sed -n 2,16p "$0"; exit 1 ;;
esac
