# ADR 0008 — Assistente padrão do Android, painel, wake surface e continuidade

- **Status:** validada (A32) — wake surface em background e continuidade; confirmação da tela
  bloqueada no A32 `pendente` (emulador já validado; `verificar`)
- **Registrado em:** 22/12/2026
- **Evidências:** [AssistantInteractionService.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistantInteractionService.kt),
  [AssistActivity.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistActivity.kt),
  [WakeSurface.kt](../../app/src/main/java/com/tiago/androidassistant/voice/WakeSurface.kt),
  [AssistantSurface.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantSurface.kt),
  [AssistantRole.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistantRole.kt),
  [AssistantController.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantController.kt)
  (`DeviceLock`/`KeyguardDeviceLock` em [AssistantPorts.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantPorts.kt)
  e [AndroidAssistantPorts.kt](../../app/src/main/java/com/tiago/androidassistant/core/AndroidAssistantPorts.kt)),
  [README — Assistente padrão do Android](../../README.md#assistente-padrão-do-android),
  [PR #3](https://github.com/tiheat/android-assistant/pull/3),
  [PR #15](https://github.com/tiheat/android-assistant/pull/15)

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
  só ficam ligados no Android 12+, ver [ADR 0016](0016-assistente-android-12-voice-service.md))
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
  histórico e Configurações (API key) ficam no app, e **Abrir** pede o desbloqueio
  (`requestDismissKeyguard`). Não há entrada de texto no painel. No Lume v2 (PR #__PR__) o painel
  tem só **Abrir** e **Fechar**; Fechar/toque fora também param a fala e cancelam o turno, e o
  swipe up equivale a Abrir ([ADR 0009](0009-design-lume-v2.md)).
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
  [ADR 0016](0016-assistente-android-12-voice-service.md) o pedido é só sob evidência: na wake word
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
  zera; resposta cancelada não entra no contexto) sustenta o contexto — com o aparelho
  bloqueado, só o contexto desde o bloqueio (ver abaixo). Validado no A32 em
  21:17–21:18 (nota de estado de 22/12/2026).
- **Histórico com o aparelho bloqueado (privacidade, [PR #15](https://github.com/tiheat/android-assistant/pull/15)):** antes, as
  últimas 10 trocas iam ao LLM também nas interações sobre a tela bloqueada — qualquer pessoa
  diante do aparelho podia perguntar em voz alta "o que eu falei antes?" e ouvir a resposta. Agora
  o `AssistantController` consulta `DeviceLock` **a cada interação** (wake word, invocação do
  sistema/atalho da tela de bloqueio ou texto). Bloqueado = `KeyguardManager.isKeyguardLocked`
  **ou** `isDeviceLocked` **ou** tela apagada (`PowerManager.isInteractive == false`); valor
  desconhecido ou falha na leitura conta como bloqueado (`DeviceLockPolicy`). O
  `AssistantController` não tem default para `deviceLock` (produção usa `KeyguardDeviceLock`;
  `DeviceLock.Unlocked` é só para testes). Comportamento:
  - bloqueado, o pedido ao LLM leva só as trocas feitas **desde o bloqueio no mesmo painel**
    (contexto bloqueado efêmero, mesmo limite de 10 trocas), nunca a conversa de antes; um novo
    "Hey Jarvis" com o painel aberto continua essa conversa bloqueada;
  - o contexto bloqueado pertence a um **período de bloqueio** (`DeviceLock.lockPeriod`, contador
    incrementado por `ACTION_USER_PRESENT` — desbloqueio real — e `ACTION_SCREEN_OFF`): ao mudar
    o período, é descartado mesmo sem nenhuma interação desbloqueada nem painel fechado (ex.:
    heads-up/full-screen intent negado, "Abrir app" que só faz `finish`). Também é descartado na
    primeira interação desbloqueada, numa nova invocação do sistema, ao fechar o painel (`endInvocation`, mesmo com a escuta contínua seguindo), ao parar
    a sessão e em **Limpar**; resposta que termina depois do descarte não volta para ele;
  - desbloqueado, a continuidade é a de antes (histórico normal); as trocas feitas bloqueado também
    entram no histórico normal, porque já aparecem na conversa do app depois do desbloqueio — o
    dono vê e continua a partir delas;
  - o painel já mostrava só a troca da invocação; a resposta falada/na tela agora também não tem
    como citar a conversa anterior, porque o LLM não a recebe. Não há texto de resposta em
    notificação.
  Testes JVM em `AssistantControllerTest` (seção "tela bloqueada"): wake word e invocação
  bloqueadas sem histórico, continuidade só desde o bloqueio, volta do histórico ao desbloquear,
  descarte ao fechar o painel/nova invocação, novo período (bloquear → desbloquear sem interagir →
  bloquear; tela apagada), `stop()`/**Limpar**, limite de 10 trocas, resposta tardia e falha da
  leitura do bloqueio; `DeviceLockPolicyTest` cobre a regra pura (casos nulos) e os broadcasts.
  **Merge depende da validação no A32.**
  Validação no A32: `pendente` (`verificar`).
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
  fallback; o app **não pede automaticamente** (recomendação da nota de estado). No PR #__PR__,
  Configurações → *Abrir o painel sem ser o assistente padrão* mostra o estado de "Notificações em
  tela cheia" (`USE_FULL_SCREEN_INTENT`, Android 14+) e "Aparecer sobre outros apps" (só até o
  Android 14) com atalhos para os ajustes, deixando claro que o caminho recomendado é o assistente
  padrão (achado P2-9 da revisão). Pedir automaticamente continua não adotado — `verificar`
  decisão final do usuário.
- **Painel Lume v2:** 2 botões/gestos implementados no PR #__PR__ (`em andamento` até o merge;
  validação no A32 `pendente`). Ver [ADR 0009](0009-design-lume-v2.md).

## Links

- [README — Assistente padrão do Android](../../README.md#assistente-padrão-do-android)
- [PR #3 — abre painel do assistente ao detectar wake word fora da tela](https://github.com/tiheat/android-assistant/pull/3)
- [README — Testes](../../README.md#testes)
