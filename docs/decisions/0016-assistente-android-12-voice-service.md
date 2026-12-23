# ADR 0016 — Assistente digital só no Android 12+ e religamento do serviço de voz sob evidência

- **Status:** em andamento (PR `fix/p2-voice-service`); validação no A32 e em Android 8–11 `pendente`
- **Registrado em:** 22/12/2026
- **Origem:** achados P2-1 e P2-2 da revisão geral do repositório
- **Evidências:** [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml),
  [values/bools.xml](../../app/src/main/res/values/bools.xml),
  [values-v31/bools.xml](../../app/src/main/res/values-v31/bools.xml),
  [AssistantRole.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistantRole.kt),
  [AssistantRoleSection.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/AssistantRoleSection.kt),
  [AssistantSurface.kt (`VoiceRebindPolicy`)](../../app/src/main/java/com/tiago/androidassistant/core/AssistantSurface.kt),
  [WakeSurface.kt (`VoiceServiceBinding`)](../../app/src/main/java/com/tiago/androidassistant/voice/WakeSurface.kt),
  testes [`VoiceAssistantManifestTest`](../../app/src/test/java/com/tiago/androidassistant/voice/VoiceAssistantManifestTest.kt),
  [`AssistantRoleTest`](../../app/src/test/java/com/tiago/androidassistant/voice/AssistantRoleTest.kt),
  [`WakeSurfacePolicyTest`](../../app/src/test/java/com/tiago/androidassistant/core/WakeSurfacePolicyTest.kt),
  [`VoiceAssistantEligibilityDeviceTest`](../../app/src/androidTest/java/com/tiago/androidassistant/voice/VoiceAssistantEligibilityDeviceTest.kt),
  [`VoiceServiceRebindDeviceTest`](../../app/src/androidTest/java/com/tiago/androidassistant/voice/VoiceServiceRebindDeviceTest.kt)

## P2-1 — `recognitionService` stub quebrava o ditado por voz no Android 8–11

### Contexto

O schema de `voice-interaction-service` exige `recognitionService`. O app declara um stub
(`AssistantRecognitionService`) que responde `ERROR_CLIENT`. No Android 12+ o atributo não tem
efeito; até o Android 11 o sistema usa o reconhecedor do assistente escolhido como reconhecedor
de voz padrão (`voice_recognition_service`), então escolher o app como assistente quebrava o
ditado/`SpeechRecognizer` de todos os outros apps. `minSdk` é 26.

### Decisão

- Os três componentes de assistente digital (`AssistantInteractionService`,
  `AssistantSessionService`, `AssistantRecognitionService`) têm
  `android:enabled="@bool/voice_assistant_supported"`: `false` em `values`, `true` em
  `values-v31`. Até o Android 11 o app não aparece em *Assistente digital* nem como reconhecedor.
- `AssistantRole.isSupported` lê o mesmo recurso; `isDefault`, `VoiceServiceBinding.isAssistant`
  e a política de religamento devolvem "não" quando não há suporte (o religamento alternaria o
  componente para ENABLED e o ligaria à força).
- **Migração (sobra de versões antigas):** um estado gravado em tempo de execução vence o
  manifest, e o religamento antigo podia deixar `COMPONENT_ENABLED_STATE_ENABLED` explícito no
  serviço de voz. [`LegacyAssistantCleanup`](../../app/src/main/java/com/tiago/androidassistant/voice/LegacyAssistantCleanup.kt)
  volta os três componentes a `DEFAULT` (`DONT_KILL_APP`; vale o manifest = desligado) uma vez por
  processo em `MainActivity.onCreate`, `AssistantService.onCreate` e `ListeningRestoreReceiver`
  (boot e `MY_PACKAGE_REPLACED`). Lógica pura e injetável (`ComponentStates`), testada em
  `LegacyAssistantCleanupTest`. O `PACKAGE_CHANGED` resultante deve fazer o sistema reavaliar o
  assistente e o reconhecedor (`verificar` em update real API 29/30).
- **Reconhecedor padrão preso no stub:** o app não pode escrever `voice_recognition_service`
  (`WRITE_SECURE_SETTINGS`). Se ainda apontar para o stub, fica um aviso no log e a seção de
  Configurações mostra a orientação com o botão **Abrir Entrada de voz**
  (`ACTION_VOICE_INPUT_SETTINGS`).
- Configurações → *Assistente padrão do Android* mostra um texto explicando a limitação e esconde o
  botão de escolha até o 11 (estados e previews em `AssistantRoleCard`).
- **Não muda:** `minSdk` 26; wake word, escuta em FGS, restauração no boot, `MainActivity`,
  `AssistActivity` e o painel fora do app (notificação/full-screen intent ou direto com "Aparecer
  sobre outros apps", até o Android 14) em todas as versões.

### Alternativas descartadas

- **Subir `minSdk` para 31:** resolveria, mas é decisão de produto (exclui aparelhos com Android
  8–11); não tomada aqui.
- **Reconhecedor real (delegar ao reconhecedor do sistema ou usar o Whisper on-device):** escopo
  maior (latência, privacidade, ciclo de vida de um `RecognitionService` público); fica como
  possibilidade futura se o assistente em Android ≤ 11 for desejado.

## P2-2 — religamento do `VoiceInteractionService` sem evidência

### Contexto

`VoiceServiceBinding.checkSoon` rodava 5 s depois de todo `MainActivity.onStart` e
`AssistantService.onCreate` e alternava o estado do componente DEFAULT↔ENABLED sempre que o
serviço ainda não estava vinculado. Riscos: `PACKAGE_CHANGED` desnecessário quando o sistema
demora mais de 5 s para vincular no boot, efeitos colaterais no papel/OEM, rebind derrubando uma
sessão aberta e `isAssistant` divergente em OEMs.

### Decisão

- Removido o `checkSoon` (`MainActivity` e `AssistantService`). O religamento só é pedido no
  caminho da wake word (`SystemAssistantSurface`, ação `REBIND_THEN_SHOW_SESSION`).
- `VoiceRebindPolicy.decide` (JVM, pura) devolve `VoiceRebindDecision`. Pede (`REQUEST`) só se:
  Android 12+, serviço sem vínculo (`active == null`), app é o assistente, **nenhuma tela do app
  ou painel visível** (`AppVisibility`), **processo no ar há ≥ 30 s** (`STARTUP_GRACE_MS`) e
  último pedido há ≥ 15 s (`MIN_INTERVAL_MS`, mantido). Senão devolve o motivo
  (`SKIP_UNSUPPORTED`, `SKIP_ACTIVE`, `SKIP_NOT_ASSISTANT`, `SKIP_SESSION_VISIBLE`,
  `SKIP_STARTUP_GRACE`, `SKIP_RATE_LIMIT`).
- Dentro da carência, a wake word não alterna o componente: espera até 3 s o sistema vincular
  sozinho e, se não vier, usa o fallback: painel direto com "Aparecer sobre outros apps" (até o
  Android 14) ou notificação.
- **Falha ao alternar o componente:** `lastRequestMs` e a contagem de `REQUEST` só mudam depois
  de `setComponentEnabledSetting` dar certo; uma falha vai para o log com um contador próprio e
  não consome o intervalo de 15 s.
- **Notificações desligadas no fallback** (`POST_NOTIFICATIONS` negada ou canal desligado),
  inclusive na carência/intervalo: decisão mais segura = **não pedir permissão a partir do segundo
  plano nem tentar outra superfície**. `WakePanelNotification` registra
  `painel da wake word sem superfície: notificações desligadas` e retorna; a interação por voz
  segue (a resposta é falada) e o painel aparece ao abrir o app. A permissão é pedida no fluxo
  de **Iniciar escuta**.
- **Diagnóstico:** cada decisão vai para o log `WakeSurface` com a contagem acumulada por motivo
  na vida do processo (`religar serviço de voz (wake word): REQUEST #1; acumulado={REQUEST=1}`);
  `VoiceServiceBinding.diagnostics()` expõe o mapa.
- `VoiceServiceBinding.startupGraceMs` é ajustável só para testes instrumentados (o
  `am instrument` acabou de subir o processo).

### Consequências

- Depois de uma parada forçada, o **botão/gesto de assistente** só volta a funcionar quando uma
  wake word fora da tela disparar o religamento (ou o sistema religar por troca de
  assistente/atualização). Antes, abrir o app recuperava em 5 s. Ver pendências.
- Na primeira wake word até 30 s depois do processo subir sem serviço vinculado, o painel vem
  pelo fallback (direto com "Aparecer sobre outros apps" ou notificação) em vez da sessão; sem
  notificações, só a voz.

## Validação

- `mise run check` (testes JVM, APK debug, lint) e `compileDebugAndroidTestKotlin` passaram no PR.
- Emulador API 37: `VoiceAssistantEligibilityDeviceTest` OK (2/2);
  `VoiceServiceRebindDeviceTest.wakeWordReligaOServicoDeVozEAbreOPainel` OK (log `REQUEST #1`,
  sessão aberta ~1,2 s depois). `semOPapelCaiNaNotificacaoDoPainel` falhou na 1ª execução porque
  a reinstalação deixou `POST_NOTIFICATIONS` negada (a política decidiu
  `FULL_SCREEN_NOTIFICATION` corretamente). Ao repetir com a permissão, o emulador estava com
  o UiAutomation ocupado por outro processo e não houve resultado (`verificar`). O teste agora
  concede `POST_NOTIFICATIONS` via `UiAutomation.grantRuntimePermission` (Android 13+) e só
  pula (`assumeTrue`) se as notificações continuarem desligadas; reexecução `pendente`.
- `VoiceAssistantEligibilityDeviceTest.ate11LimpaEstadoExplicitoGravadoPorVersaoAntiga`: só roda
  em API ≤ 30 (`pendente`, sem imagem local).

## Pendências

- **Validação no A32 (Android 13)** — `pendente`: reboot com escuta sempre ligada (sem
  `PACKAGE_CHANGED` no boot; `adb logcat -s WakeSurface`), Forçar parada + wake word fora da tela
  (religa após 30 s), atualização (`adb install -r`), troca de assistente para outro app e de volta,
  e wake word com o painel aberto (não religa).
- **Validação em Android 8–11** (emulador API 26–30, sem imagem local na data) — `pendente`:
  app não aparece em *Assistente digital*, ditado de outro app funciona,
  `VoiceAssistantEligibilityDeviceTest`.
- **Quem já tinha escolhido o app como assistente no Android ≤ 11 e atualiza** — `verificar` em
  update real API 29/30 (sem imagem local): instalar a versão anterior, escolher o app como
  assistente, provocar o religamento (estado `ENABLED` explícito), atualizar e conferir
  `pm dump com.tiago.androidassistant | grep -A3 enabledComponents`,
  `settings get secure voice_interaction_service` e `settings get secure voice_recognition_service`
  (o stub não pode continuar como reconhecedor; se continuar, a seção orienta *Entrada de voz*).
- **Prints das previews** de `AssistantRoleCard` (12+ assistente/não assistente, ≤ 11, ≤ 11 com
  stub como reconhecedor, escuro) — `pendente`: renderizar no Android Studio e anexar ao PR #20.
- **Decisão do usuário:** aceitar que, depois de uma parada forçada, o botão de assistente só
  se recupere na próxima wake word fora da tela (alternativa: um gatilho manual em Configurações).
- **Decisão do usuário:** manter o assistente digital desligado até o Android 11 (escolha desta
  correção) ou, no futuro, subir `minSdk` para 31 ou implementar um reconhecedor real.
- **Carência de 30 s:** valor inicial; ajustar com os logs do A32 (tempo real até `onReady` no boot).

## Links

- [ADR 0008 — Assistente padrão, painel, wake surface e continuidade](0008-assistente-painel-continuidade.md)
- [README — Assistente padrão do Android](../../README.md#assistente-padrão-do-android)
