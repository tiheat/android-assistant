# ADR 0008 — Assistente padrão do Android, painel, wake surface e continuidade

- **Status:** validada (A32) — wake surface em background e continuidade; confirmação da tela
  bloqueada no A32 `pendente` (emulador já validado; `verificar`)
- **Registrado em:** 22/12/2026
- **Evidências:** [AssistantInteractionService.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistantInteractionService.kt),
  [AssistActivity.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistActivity.kt),
  [WakeSurface.kt](../../app/src/main/java/com/tiago/androidassistant/voice/WakeSurface.kt),
  [AssistantSurface.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantSurface.kt),
  [AssistantRole.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistantRole.kt),
  [README — Assistente padrão do Android](../../README.md#assistente-padrão-do-android),
  [PR #3](https://github.com/tiheat/android-assistant/pull/3)

## Contexto

Além da wake word própria, o app pode ser o **assistente digital do sistema** (`RoleManager.ROLE_ASSISTANT`)
via `VoiceInteractionService` do SDK público. O hotword do sistema
(`HotwordDetectionService`/`AlwaysOnHotwordDetector`) exige app de sistema, então a wake word
continua sendo a do próprio app. Era preciso também abrir o painel quando "Hey Jarvis" dispara
com o app fora da tela, inclusive com a tela bloqueada/apagada, sem abrir por cima quando o app
já está visível, e recuperar o serviço de voz após o sistema o deixar desvinculado.

## Decisão

### Assistente padrão e painel (na `main`)

- **Serviços:** `AssistantInteractionService` (`VoiceInteractionService`),
  `AssistantSessionService`/`AssistantSession`, `AssistantRecognitionService` (stub do schema que
  responde erro; no Android 12+ o atributo não tem efeito; no Android 8–11 viraria o reconhecedor
  padrão e quebraria a digitação por voz de outros apps — por isso os componentes de assistente
  só ficam ligados no Android 12+, ver [ADR 0014](0014-assistente-android-12-e-religamento.md))
  e `AssistActivity` (painel da invocação);
  metadata em `res/xml/voice_interaction_service.xml`. Escolha via Configurações → *Assistente
  padrão do Android* → `ACTION_VOICE_INPUT_SETTINGS` (caminho no Galaxy: *Aplic. auxílio
  aparelho*; fallback *Apps padrão*).
- **Invocação:** botão/gesto do sistema (ex.: segurar Início, `KEYCODE_ASSIST`) com o app em
  segundo plano, tela bloqueada ou apagada. A `AssistantSession` abre a `AssistActivity`: painel
  inferior translúcido que aparece sobre a tela de bloqueio e acende a tela. A invocação já é
  explícita, então o painel captura o comando sem "Hey Jarvis".
- **Sessão de uma interação:** sem escuta ligada, `AssistantController.invoke` abre microfone já
  durante a carga dos motores (~3 s; o que for dito entra no buffer), o prazo de 6 s sem fala conta
  a partir do bipe e, no fim (resposta falada, erro ou nada ouvido), microfone, motores, wake lock
  e serviço são soltos. Com a escuta contínua ligada, a invocação só antecipa a próxima interação
  e a escuta continua depois; invocar durante uma resposta interrompe e escuta de novo.
- **Fechar/tela:** voltar, Fechar, Home e toque fora encerram a sessão da invocação; apagar a tela
  pelo botão de energia não corta a resposta em curso; a tela fica acesa só enquanto há sessão.
  Na tela bloqueada a resposta é falada e mostrada no painel, que só exibe a troca desta invocação;
  histórico e Configurações (API key) ficam no app, e **Abrir app** pede o desbloqueio
  (`requestDismissKeyguard`). Não há entrada de texto no painel.
- **Privacidade da tela:** `setDisabledShowContext` desliga o contexto da tela; o assistente não
  recebe `AssistStructure` nem screenshot do app em uso.
- **Limitações conhecidas:** sem hotword do sistema; `recognitionService` é stub; sem entrada de
  texto no painel.

### Wake surface (PR #3, merge `0174211`)

- **Disparo fora da tela:** quando "Hey Jarvis" é detectado com o app fora da tela (outra tela,
  home, tela bloqueada ou apagada), `AssistantSurface`/`WakeSurface` abre o mesmo painel via
  `VoiceInteractionService.showSession()` (o sistema mantém o serviço do assistente vinculado com
  permissão de abrir atividades em segundo plano). O painel só acompanha a interação já iniciada,
  sem invocar de novo; com a tela principal visível, nada abre por cima.
- **Serviço de voz desvinculado:** após parada forçada (Forçar parada, `am instrument`, algumas
  atualizações) o sistema mantém o app como assistente, mas não religa o serviço de voz
  (`dumpsys voiceinteraction`: `mBound=true mService=null`). `VoiceServiceBinding` recupera
  alternando o estado declarado do próprio componente entre DEFAULT e ENABLED (continua
  habilitado), o que faz o sistema religar o serviço; a sessão abre em ~1 s. Desde o
  [ADR 0014](0014-assistente-android-12-e-religamento.md) o pedido é só sob evidência: na wake word
  fora da tela, após 30 s do processo no ar, sem tela/painel visível e no máximo a cada 15 s (a
  verificação 5 s após abrir o app/subir a escuta foi removida).
- **Fallback sem o papel de assistente:** notificação com full-screen intent
  (`USE_FULL_SCREEN_INTENT`, `SYSTEM_ALERT_WINDOW`, `TURN_SCREEN_ON`): abre o painel com a tela
  bloqueada ou apagada e vira heads-up com o aparelho em uso (no Android 14+ o full-screen intent
  pode estar negado e fica só o heads-up). Com o aparelho em uso, o painel só abre direto se o
  usuário der **"Aparecer sobre outros apps"** (até o Android 14); senão fica a notificação
  (tocar abre).
- **Ciclo de tela:** a tela fica acesa só durante a interação/preparo; acende com
  `showWhenLocked`/`turnScreenOn` + `ScreenWaker`; com a tela apagada, o painel sai ao fim da
  resposta para não reaparecer sobre o bloqueio, e só fecha por tela apagada se o painel já tiver
  sido visto com a tela ligada.
- **Continuidade da conversa:** um novo "Hey Jarvis" com o painel aberto continua a conversa; o
  histórico em memória (últimas 10 trocas completas no LLM; até 100 mensagens na tela; **Limpar**
  zera; resposta cancelada não entra no contexto) sustenta o contexto. Validado no A32 em
  21:17–21:18 (nota de estado de 22/12/2026).
- **Testes adicionados no PR #3:** `WakeSurfacePolicyTest`, `AppVisibilityTest`,
  `WakeSurfaceDeviceTest`, `VoiceServiceRebindDeviceTest`, `WakeFollowUpDeviceTest`,
  `WakeMicPolicyDeviceTest` e casos de superfície em `AssistantControllerTest`.
- **Validação:** `mise run check` e `compileDebugAndroidTestKotlin` passaram no PR #3; CI do PR #3
  passou. A descrição do PR registra que os testes instrumentados (`-e wakeSurface true`) não
  foram executados naquela validação; a nota de estado de 22/12/2026 registra o wake surface em
  background e a continuidade validados no A32 e a **tela bloqueada validada em emulador,
  pendente de confirmação no A32** (`verificar`).

## Alternativas e consequências

- **`showSession()`:** caminho oficial e confiável com o papel de assistente; sem o papel, o
  fallback é notificação/full-screen intent, mais sujeito a restrições do Android 14+.
- **Recuperação do `VoiceServiceBinding`:** contorna um estado do sistema sem API privilegiada;
  alternar o estado do componente é um workaround a monitorar em novas versões do Android.
- **"Aparecer sobre outros apps" (`SYSTEM_ALERT_WINDOW`):** a permissão já está declarada para o
  fallback, mas pedir ao usuário é decisão pendente; a nota de estado recomenda **não pedir
  agora** e manter o caminho por assistente padrão/notificação. `verificar` decisão final.
- **Painel Lume v2:** o comportamento de 2 botões/gestos foi aprovado; a implementação está em
  andamento em sessão própria, fora da `main` na consulta (`verificar`). Ver
  [ADR 0009](0009-design-lume-v2.md).

## Links

- [README — Assistente padrão do Android](../../README.md#assistente-padrão-do-android)
- [PR #3 — abre painel do assistente ao detectar wake word fora da tela](https://github.com/tiheat/android-assistant/pull/3)
- [README — Testes](../../README.md#testes)
