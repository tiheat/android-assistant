# Evidência: serviço em primeiro plano de microfone (Lume)

Vídeo de demonstração para a declaração de **serviços em primeiro plano** da Play Console
(permissão `FOREGROUND_SERVICE_MICROPHONE`, tipo `microphone`). Gravado em **25/12/2026**.

- Arquivo: `lume-fgs-microphone-demo.mp4` (H.264 High / yuv420p, 720×1754 retrato, ~68 s, ~1,3 MB, sem áudio).
- Cópia fora do repo: `~/Documents/Lume/lume-fgs-microphone-demo.mp4`.
- App: `com.tiago.lume` 0.1.1 (build debug) no emulador **Pixel_10_Pro_XL** (Android 17, 1344×2992,
  gravado a 720×1604 + barra de legendas). Dados fictícios; nenhuma URL, chave ou rede pessoal aparece.
  Não foi usado aparelho físico.

## Declaração no manifesto

`AndroidManifest.xml`: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` e
`<service android:name=".service.AssistantService" android:foregroundServiceType="microphone" />`.
O serviço só entra em primeiro plano quando o usuário liga **Sempre ouvindo** (ou toca em
*Iniciar escuta*) e mostra uma notificação persistente com a ação **Parar**.

## Roteiro (legendas do vídeo, tempos conferidos nos quadros)

| # | Tempo | Legenda | O que se vê |
| --- | --- | --- | --- |
| 1 | 0–7 s | Abrir o Lume | Home do Android e app aberto, “Sempre ouvindo” desligado. |
| 2 | 7–13 s | Permissão de microfone | Diálogo “Allow Lume to record audio?” (permissão revogada antes). |
| 3 | 13–18 s | Permissão concedida: “Sempre ouvindo” ligado | A partir de 13,0 s o rótulo muda para “Ouvindo ‘Hey Jarvis’” (vídeo gravado antes da issue #90; hoje o texto é “Ouvindo “oi, Lume”” com o selo Experimental — o comportamento do FGS não mudou) e aparece “Parar escuta” (antes: “Desligado” e “Carregando a voz”); a legenda 2 cobre esse trecho. O indicador verde de mic aparece no canto da barra de status em alguns quadros, mas a legenda não depende dele. |
| 4 | 18–23,5 s | Notificação persistente do serviço em primeiro plano | Gaveta com a notificação do Lume e o indicador verde de microfone no topo. |
| 5 | 23,5–30,5 s | O Android lista o Lume em “Apps ativos” | Painel rápido → “1 app is active” → lista com Lume. |
| 6 | 30,5–35 s | De volta ao app e depois à Home | Home do Android e gaveta com a notificação do Lume ainda ativa. Na Home não há indicador de mic visível; a legenda só afirma a notificação. |
| — | 35–42 s | Tela apagada | Cartão com o texto do `dumpsys` feito com a tela apagada (`screen-off-check.txt`): `mWakefulness=Asleep`, `isForeground=true types=0x80 (microfone)`, `RECORD_AUDIO = foreground`. |
| 7 | 42–49,5 s | Tela acesa depois de apagada | Tela de bloqueio e Home. |
| 8 | 49,5–53 s | Gaveta: notificação segue ativa | Notificação do Lume e indicador verde de mic no topo. |
| 9 | 53–56,5 s | Reabrir o app pela notificação | App ouvindo, “Sempre ouvindo” ligado. |
| 10 | 56,5–63 s | Ação “Parar” na notificação expandida | Gaveta com “Parar”; o toque encerra a escuta. |
| 11 | 63–68 s | Escuta encerrada | Notificação do Lume ausente da gaveta e app com “Sempre ouvindo” em “Desligado”. O vídeo não mostra o indicador de mic após Parar, então não afirma isso. |

## Onde anexar na Play Console

Play Console → app Lume → **Política e programas → Conteúdo do app → Permissões de serviço em
primeiro plano** (*Foreground service permissions*) → declaração de **Microfone**
(`FOREGROUND_SERVICE_MICROPHONE`): descreva o uso (escuta de wake word “oi, Lume” enquanto o usuário
mantém “Sempre ouvindo” ligado, com notificação persistente e botão Parar) e **anexe o MP4** (ou cole um link
não listado do vídeo). A Play aceita link de vídeo (YouTube, não listado) ou arquivo; se pedir link,
suba o MP4 como não listado.

## Como foi gravado / regravar

1. Emulador limpo com o APK debug instalado (`mise run build` + `adb install -r`), tema claro, inglês.
2. `./record-demo.sh emulator-5554 <pasta>`: revoga o microfone, grava dois segmentos com `screenrecord`
   e dirige a UI por `adb input` (coordenadas do AVD Pixel_10_Pro_XL; ajuste para outro AVD).
   Recusa serial que não seja `emulator-*`.
3. `mise x ffmpeg@8.1.2 -- ./compose-demo.sh <pasta> saida.mp4`: legendas pt-BR, cartão “Tela apagada”,
   H.264/yuv420p. Os tempos das legendas são tempo de vídeo (o `screenrecord` descarta quadros parados e
   não bate com o relógio): após regravar, confira os quadros e ajuste os tempos no `compose-demo.sh`.

Observações: o emulador não tem PIN, então a “tela bloqueada” é o deslize simples; o microfone do
emulador é virtual (silêncio), o que não muda o uso do serviço.
