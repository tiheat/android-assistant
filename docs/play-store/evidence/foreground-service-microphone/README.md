# Evidência: serviço em primeiro plano de microfone (Lume)

Vídeo de demonstração para a declaração de **serviços em primeiro plano** da Play Console
(permissão `FOREGROUND_SERVICE_MICROPHONE`, tipo `microphone`). Gravado em **25/12/2026**.

- Arquivo: `lume-fgs-microphone-demo.mp4` (H.264 High / yuv420p, 720×1754 retrato, ~65 s, ~1,3 MB, sem áudio).
- Cópia fora do repo: `~/Documents/Lume/lume-fgs-microphone-demo.mp4`.
- App: `com.tiago.lume` 0.1.1 (build debug) no emulador **Pixel_10_Pro_XL** (Android 17, 1344×2992,
  gravado a 720×1604 + barra de legendas). Dados fictícios; nenhuma URL, chave ou rede pessoal aparece.
  Não foi usado aparelho físico.

## Declaração no manifesto

`AndroidManifest.xml`: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` e
`<service android:name=".service.AssistantService" android:foregroundServiceType="microphone" />`.
O serviço só entra em primeiro plano quando o usuário liga **Sempre ouvindo** (ou toca em
*Iniciar escuta*) e mostra uma notificação persistente com a ação **Parar**.

## Roteiro (legendas do vídeo)

| # | Tempo | O que aparece |
| --- | --- | --- |
| 1 | 0–7 s | Tela inicial do Android e abertura do Lume (“Sempre ouvindo” desligado). |
| 2 | 7–11 s | Diálogo do Android “Allow Lume to record audio?” ao ligar “Sempre ouvindo” (permissão revogada antes). |
| 3 | 11–17 s | Permissão concedida (“While using the app”); “Sempre ouvindo” ligado, indicador verde de microfone na barra de status. |
| 4 | 17–23 s | Gaveta de notificações: notificação persistente do Lume (serviço em primeiro plano). |
| 5 | 23–30 s | Painel rápido → “1 app is active” → “Active apps” lista o Lume (Gerenciador de tarefas em primeiro plano). |
| 6 | 30–35 s | App em segundo plano (Home); notificação e indicador de microfone seguem ativos. |
| — | 4 s | Cartão “Tela apagada”: `dumpsys` com a tela apagada confirmou `isForeground=true types=0x80 (microphone)` e `RECORD_AUDIO` em uso (ver `screen-off-check.txt`). |
| 7–8 | 0–12 s | Tela reacesa: notificação e indicador de microfone ainda ativos. |
| 9 | 12–16 s | Reabertura do app tocando na notificação (escuta ligada). |
| 10 | 16–23 s | Ação **Parar** da notificação expandida encerra a escuta. |
| 11 | 23–26 s | Notificação some e o indicador de microfone desaparece. |

## Onde anexar na Play Console

Play Console → app Lume → **Política e programas → Conteúdo do app → Permissões de serviço em
primeiro plano** (*Foreground service permissions*) → declaração de **Microfone**
(`FOREGROUND_SERVICE_MICROPHONE`): descreva o uso (escuta de wake word “Hey Jarvis” enquanto o usuário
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
