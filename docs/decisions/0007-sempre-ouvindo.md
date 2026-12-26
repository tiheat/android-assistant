# ADR 0007 — Modo Sempre ouvindo (FGS, wake lock, restauração)

- **Status:** validada (Galaxy A32, Android 13)
- **Registrado em:** 22/12/2026
- **Evidências:** [AssistantService.kt](../../app/src/main/java/com/tiago/androidassistant/service/AssistantService.kt),
  [ListeningPolicy.kt](../../app/src/main/java/com/tiago/androidassistant/service/ListeningPolicy.kt),
  [ListeningRestore.kt](../../app/src/main/java/com/tiago/androidassistant/service/ListeningRestore.kt),
  [NetworkStatus.kt](../../app/src/main/java/com/tiago/androidassistant/core/NetworkStatus.kt),
  [SettingsRepository.kt](../../app/src/main/java/com/tiago/androidassistant/data/SettingsRepository.kt),
  [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml),
  [README — Escuta sempre ligada](../../README.md#escuta-sempre-ligada)

## Contexto

O assistente precisa ouvir "Hey Jarvis" com a tela apagada e o app fechado, sobreviver a
mortes do processo/atualizações/reinício e não travar o aparelho nem ser morto pelo gerenciador
de bateria. Android 14/15 restringem iniciar FGS de microfone pelo background.

> **Atualização (26/12/2026, [ADR 0033](0033-configuracoes-hub-e-escuta.md), issue #95):** o
> interruptor "Sempre ouvindo" e o "Parar escuta" saíram da tela principal. O modo agora é escolhido
> em Configurações › Sistema e permissões, em 3 opções (Desligada · Com o app aberto · Sempre); o
> Sempre continua gravado em `always_listening` (lida no boot e na restauração, sem mudança no
> serviço) e "Com o app aberto" usa a chave nova `listen_with_app_open` (ouve com o Lume na tela,
> não restaura). O "Parar" da notificação e o "Parar escuta agora" gravam Desligada.

## Decisão

- **Switch "Sempre ouvindo":** preferência `always_listening` no DataStore, na tela principal.
  Ligado, o serviço sobe a partir da UI visível (exigência do Android 14 para FGS de microfone) e
  mantém a escuta.
- **Serviço em primeiro plano:** `AssistantService` (FGS `microphone`) é `START_STICKY`, dono da
  sessão; notificação com estado, **Parar** e, durante uma interação, **Cancelar**. Se o sistema
  matar o processo, o serviço é recriado e volta a escutar. Tirar o app dos recentes não para a
  escuta (`onTaskRemoved`); **Parar** (notificação ou "Parar escuta") desliga também o modo, senão
  ele voltaria no boot. "Forçar parada" nos ajustes do Android desliga até o app ser aberto.
- **Wake lock:** `PARTIAL_WAKE_LOCK` (tag `Lume:listening`; era `AndroidAssistant:listening` até o [ADR 0021](0021-rebrand-lume.md)) durante a sessão inteira,
  inclusive em Listening, para a escuta seguir com a tela apagada; renovado a cada 5 min (o lock
  tem teto de 10 min) e solto em todos os caminhos (parar, erro, invocação atendida).
- **Restauração:** `ListeningRestoreReceiver` em `BOOT_COMPLETED` e `MY_PACKAGE_REPLACED`
  (atualização do app). `BOOT_COMPLETED` só chega depois do **1º desbloqueio** após reiniciar: o
  app não é `directBootAware` e DataStore/modelos ficam no armazenamento credencial-encriptado.
  **Android 15 (targetSdk 35):** `BOOT_COMPLETED` não pode iniciar FGS de microfone; se o início
  for recusado, `ListeningRestoreNotification` mostra **"Escuta pausada — toque para reativar"**
  (toque na notificação é isenção válida). No Galaxy A32 (Android 13) a restauração funciona
  sozinha, inclusive com a tela bloqueada, e o microfone não fica silenciado porque o app é o
  assistente digital do sistema.
- **Falhas e novas tentativas:** `ListeningPolicy` concentra as regras; falha de sessão (ex.:
  microfone ocupado por ligação) é tentada de novo com espera crescente 30 s, 1, 2, 4, 8 min, até
  10 min, com a notificação de pé ("Tentando de novo em…").
- **Download em rede medida (P2-8):** a restauração automática (boot, atualização, sticky e
  retry) verifica `ConnectivityManager.isActiveNetworkMetered` antes de restaurar. Se faltam
  modelos (~110 MB de STT/VAD) e a rede está medida, não baixa: `ListeningPolicy.restoreAction`
  devolve `WAIT_FOR_UNMETERED_NETWORK`, o serviço mantém a notificação "Aguardando Wi-Fi para
  baixar os modelos de voz (~110 MB)…" e tenta de novo com espera crescente (30 s … 10 min). Com
  os modelos já no disco, restaura normalmente mesmo em 4G. O caminho `UNMETERED_ONLY` também é
  reforçado em `SherpaVoiceEngineLoader.ensureModels`, que recheca a rede a cada arquivo/bloco
  do download: se o Wi-Fi cair para 4G no meio, lança `ModelLoadException` e apaga o `.part`;
  estado desconhecido/exceção conta como rede medida (fail-closed em `AndroidNetworkStatus`); o
  uso manual na UI (Iniciar escuta/invocação) usa `ALLOW_METERED` e não é bloqueado. A permissão
  `ACCESS_NETWORK_STATE` foi adicionada ao manifesto.
- **Bateria:** a tela avisa se o app está sob otimização e pede isenção
  (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`); em Samsung, passos para tirar de "Apps em
  suspensão"/"suspensão profunda", Bateria "Sem restrições" e "Manter aberto" nos recentes também
  aparecem em Configurações → *Escuta sempre ligada*.
- **Memória/consumo:** só a wake word fica carregada escutando; VAD/Whisper são criados por
  interação (ver [ADR 0005](0005-stt.md)). Com o KWS sherpa antigo no A32 (3 min tela apagada,
  Doze profundo forçado): ~42% de um núcleo, ~31 mAh/h estimados pelo batterystats. Com o
  openWakeWord: 1,8% de um núcleo do host no emulador arm64 (60 s de áudio em 1,1 s); **medição no
  A32 ainda pendente** (`verificar`). Em Doze o wake lock segue válido (FGS) e o microfone continua
  gravando.
- **Teste sem UI:** `AlwaysListeningControlDeviceTest` liga/desliga o modo via `adb shell am
  instrument`; `adb install -r app-debug.apk` dispara `MY_PACKAGE_REPLACED`. Atenção: o fim do
  `am instrument` faz "Forçar parada" do app.

## Alternativas e consequências

- **FGS `microphone` + `START_STICKY` + receiver de boot:** garante continuidade, mas depende das
  isenções de bateria do fabricante; o usuário precisa seguir os passos na Samsung/A32 e o Android
  15 exige toque na notificação quando o boot não pode iniciar FGS de microfone.
- **Sem `directBootAware`:** evita complexidade de armazenamento credencial, mas não há escuta
  antes do primeiro desbloqueio após reiniciar.
- **Validação:** no A32 (Android 13) a restauração funciona sozinha, inclusive com a tela
  bloqueada (README). Em Android 14/15 o comportamento é o fallback de notificação descrito
  acima.

## Links

- [README — Escuta sempre ligada](../../README.md#escuta-sempre-ligada)
- [README — Wake word (Permissões)](../../README.md#wake-word-openwakeword)
- [README — Testes de device](../../README.md#testes)
