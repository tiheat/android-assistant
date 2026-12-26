#!/usr/bin/env bash
# Grava os dois segmentos brutos do vídeo de demonstração do serviço em primeiro plano
# de microfone (FOREGROUND_SERVICE_MICROPHONE) do Lume, num EMULADOR com o APK debug
# (com.tiago.lume) já instalado. Não toca em aparelho físico.
#
# Uso: record-demo.sh <serial-do-emulador> <pasta-de-saída>
# Saída: <pasta>/seg-a.mp4, <pasta>/seg-b.mp4 e <pasta>/marks.txt (instantes de cada passo).
# Depois: compose-demo.sh monta o MP4 final com legendas.
set -euo pipefail

SERIAL="${1:?serial do emulador (ex.: emulator-5554)}"
OUT="${2:?pasta de saída}"
PKG=com.tiago.lume
ACT=com.tiago.androidassistant.MainActivity
SIZE=720x1604
mkdir -p "$OUT"
case "$SERIAL" in emulator-*) ;; *) echo "use apenas emulador" >&2; exit 1;; esac

A() { adb -s "$SERIAL" "$@"; }
now() { python3 -c 'import time;print(f"{time.time():.2f}")'; }
MARKS="$OUT/marks.txt"; : > "$MARKS"
T0=0
mark() { echo "$1 $(python3 -c "print(round($(now) - $T0, 2))")" | tee -a "$MARKS"; }

rec_start() { A shell "screenrecord --size $SIZE --bit-rate 4000000 --time-limit 170 /sdcard/$1.mp4" & REC=$!; sleep 1.5; T0=$(now); }
rec_stop() { sleep 0.5; A shell pkill -2 screenrecord || true; wait "$REC" 2>/dev/null || true; sleep 2; A pull "/sdcard/$1.mp4" "$OUT/$1.mp4" >/dev/null; }

# Coordenadas fixas do AVD Pixel_10_Pro_XL (1344x2992, Android 17, inglês). O uiautomator
# fica instável durante o screenrecord, então os toques usam posições medidas antes.
TOGGLE="1157 2395"      # chave "Sempre ouvindo"
ALLOW="672 1528"        # "While using the app" no diálogo de permissão
EXPAND="1209 1407"      # seta de expandir da notificação do Lume (gaveta)
OPEN_NOTIF="700 1405"   # corpo da notificação do Lume
STOP_NOTIF="314 1626"   # ação "Parar" da notificação expandida
ACTIVE_APPS="460 2836"  # rodapé "1 app is active" do painel rápido

# ---- Estado inicial limpo: serviço parado, sem permissão de microfone, tela inicial.
A shell am force-stop "$PKG"
A shell pm revoke "$PKG" android.permission.RECORD_AUDIO || true
A shell pm clear-permission-flags "$PKG" android.permission.RECORD_AUDIO user-fixed user-set || true
A shell locksettings set-disabled false || true   # mantém a tela de bloqueio (deslizar)
A shell cmd statusbar collapse
A shell input keyevent KEYCODE_HOME
A shell input keyevent 224; A shell wm dismiss-keyguard
sleep 2

# ---- Segmento A: permissão, ligar, notificação, Apps ativos, segundo plano.
rec_start seg-a
mark a1_home
sleep 2.5
A shell am start -n "$PKG/$ACT" >/dev/null
sleep 3.5
mark a2_toggle
A shell input tap $TOGGLE
sleep 4
mark a3_allow
A shell input tap $ALLOW
sleep 4.5
mark a4_shade
A shell cmd statusbar expand-notifications
sleep 2
A shell input tap $EXPAND
sleep 4
mark a5_active_apps
A shell cmd statusbar collapse; sleep 1
A shell cmd statusbar expand-settings; sleep 2
A shell input tap $ACTIVE_APPS
sleep 4.5
mark a6_background
A shell input keyevent BACK
A shell cmd statusbar collapse
sleep 1
A shell input keyevent KEYCODE_HOME
sleep 2.5
A shell cmd statusbar expand-notifications   # no Home: notificação e indicador de microfone seguem
sleep 4.5
mark a7_end
rec_stop seg-a
A shell cmd statusbar collapse

# ---- Tela apagada: confere que o serviço segue em primeiro plano com o microfone.
A shell input keyevent 26   # power: apaga a tela
sleep 4
{
  echo "== tela apagada: serviço em primeiro plano =="
  A shell dumpsys power | grep -E "mWakefulness=" | head -1 || true
  A shell dumpsys activity services "$PKG" | grep -E -o "isForeground=true foregroundId=[0-9]+ types=0x[0-9a-f]+" | head -1 || true
  A shell cmd appops get "$PKG" RECORD_AUDIO | head -1 || true
} | tee "$OUT/screen-off-check.txt"

# ---- Segmento B: acende a tela, desbloqueia, reabre pela notificação, Parar.
A shell input keyevent 224
sleep 1.5
rec_start seg-b
mark b1_lock
sleep 3.5
A shell input swipe 672 2600 672 700 300   # desbloqueia (sem PIN no emulador)
sleep 1.5
A shell cmd statusbar expand-notifications
sleep 4
mark b2_open_from_notif
A shell input tap $OPEN_NOTIF
sleep 4
mark b3_stop
A shell cmd statusbar expand-notifications
sleep 2
A shell input tap $EXPAND
sleep 2.5
A shell input tap $STOP_NOTIF
sleep 1.5
mark b4_after_stop
A shell cmd statusbar collapse
sleep 2.5
A shell cmd statusbar expand-notifications
sleep 3.5
mark b5_end
rec_stop seg-b
A shell cmd statusbar collapse
echo "ok: $OUT"
