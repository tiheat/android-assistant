# ADR 0032 — Estado das telas sobrevive à rotação (recriação da Activity)

- **Status:** em andamento (implementado na branch `fix/estado-rotacao`; `mise run check` e
  `E2eRotationDeviceTest`/U-03 no emulador API 37 verdes; A32 `verificar`)
- **Registrado em:** 26/12/2026
- **Issue:** [#93](https://github.com/tiheat/lume-android-assistant/issues/93) (bug); renumerado de 0029 para 0032 (0029 ficou com a telemetria do Sentry, 0030/0031 reservados nos PRs #87/#92)
- **Revisão de design:** [issue #83](https://github.com/tiheat/lume-android-assistant/issues/83) (campo junto do chat deitado,
  selo após iniciar o chat, avisos abaixo do Lume, corte por altura com teclado) — no mesmo PR #78
- **Evidências:** [SettingsViewModel.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsViewModel.kt),
  [SettingsScreen.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsScreen.kt),
  [ConversationScroll.kt](../../app/src/main/java/com/tiago/androidassistant/ui/assistant/ConversationScroll.kt),
  [AssistActivity.kt](../../app/src/main/java/com/tiago/androidassistant/voice/AssistActivity.kt),
  [AssistantScreen.kt](../../app/src/main/java/com/tiago/androidassistant/ui/assistant/AssistantScreen.kt) (`AssistantContent`),
  [AssistantLayout.kt](../../app/src/main/java/com/tiago/androidassistant/ui/assistant/AssistantLayout.kt),
  [LumeTokens.kt](../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeTokens.kt) (`compactHeight`, `typingRoomyHeight`),
  [LumeComponents.kt](../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeComponents.kt) (`LumeExpandable`),
  testes JVM [SettingsViewModelTest](../../app/src/test/java/com/tiago/androidassistant/ui/settings/SettingsViewModelTest.kt)
  e [ConversationScrollTest](../../app/src/test/java/com/tiago/androidassistant/ui/assistant/ConversationScrollTest.kt),
  instrumentado [E2eRotationDeviceTest](../../app/src/androidTest/java/com/tiago/androidassistant/e2e/E2eRotationDeviceTest.kt)
  (U-06..U-08 em [docs/e2e-roteiro-device.md](../e2e-roteiro-device.md))

## Contexto

Relato do usuário: "o app perde o estado quando a orientação da tela é alterada". Girar recria a
`MainActivity`/`AssistActivity` (o manifest não declara `configChanges`, de propósito). Mapeamento
(a primeira linha é a causa do que se vê na principal; as outras são perdas reais de estado):

| Estado | Onde vivia | Sobrevivia à rotação? |
| --- | --- | --- |
| **Conversa e orbe na principal deitada** | estado ok (controlador), mas o layout empilhado dava `weight(1f)` à conversa/orbe e os controles (avisos, "Sempre ouvindo", campo, botões) tomavam a altura inteira em paisagem | **não, na tela**: a conversa e o orbe sumiam ao girar (o que o usuário vê como "perdeu o estado"); o mesmo com o teclado aberto |
| Conversa, estado da interação (Listening/Capturing/Thinking/Speaking/Confirming), pedido de desbloqueio pendente | `AssistantController` (singleton do `AppContainer`) + serviço | sim |
| Escuta/serviço, sempre ouvindo | `AssistantService` + DataStore (U-03 já cobria) | sim |
| Aviso de início/microfone negado, início da invocação do painel | `AssistantViewModel` | sim |
| Texto digitado na principal, `pendingAlways`, tela de navegação (NavHost) | `rememberSaveable` / `rememberNavController` | sim |
| **Rascunho de Configurações** (URL, modelo, chave digitada, prompt, voz, transcrição, Agente/perfis) e erros/avisos | `remember` + `LaunchedEffect(Unit)` que relia o repositório | **não**: voltava ao que estava salvo |
| **Salvar/testar conexão/testar transcrição/prévia de voz em curso** | `rememberCoroutineScope` da tela | **não**: cancelados no meio, sem aviso de resultado; a prévia parava (`DisposableEffect`) |
| Refazer o teste depois do pedido de ACCESS_LOCAL_NETWORK | lambda em `remember` + launcher capturado na corrotina | **não**: resposta perdida |
| Posição de leitura da conversa (principal e painel) | `rememberLazyListState` (saveable), mas o `LaunchedEffect` rolava ao fim em toda composição | **não**: pulava para a última mensagem |
| Seção recolhível aberta (`LumeExpandable`) | `remember` | **não** |
| Painel: pedido de desbloqueio já feito, "o usuário viu o painel" | campos da `AssistActivity` | **não**: pedia o desbloqueio de novo para o mesmo pedido |

## Decisão

1. **Sem `android:configChanges`.** Recriar é o caminho certo (recursos, tema e idioma também
   recriam); o estado é que precisa morar no lugar certo.
2. **Principal por altura disponível** (revisado pelo feedback de design,
   [issue #83](https://github.com/tiheat/lume-android-assistant/issues/83); política em
   `AssistantLayout`, tokens em `LumeSizes`):
   - janela (sem teclado) abaixo de `compactHeight` **480 dp** (celular deitado): coluna do Lume
     (orbe/estado, avisos abaixo, "Sempre ouvindo" rolando; botões fixos embaixo) ao lado da coluna
     do chat (conversa + campo juntos). O 480 dp foi mantido: o novo arranjo não pediu outro valor;
   - avisos sempre logo abaixo do Lume, em retrato e paisagem;
   - com conversa, o selo "Ouvindo 'Hey Jarvis'" sai do cabeçalho (`showHeaderChip`); o orbe anuncia
     o estado; demais estados seguem com selo;
   - teclado aberto: avisos, "Sempre ouvindo" e botões principais saem só com altura livre (janela
     menos teclado) abaixo de `typingRoomyHeight` **600 dp** — celular sim, tablet em retrato/janela
     alta não; lado a lado nunca saem (ficam na coluna do Lume).
   Rascunho, `LazyListState` e a chave de rolagem são declarados antes dos ramos do layout: a chave
   posicional do `rememberSaveable` é a mesma em retrato e paisagem. Prints e regra em
   [docs/design/README.md](../design/README.md#estado-de-tela-e-rotação).
3. **Configurações ganham um `SettingsViewModel`** (escopo da entrada de navegação) com o rascunho
   em `SettingsFormState` (estado snapshot) e o escopo das ações. O rascunho é lido do repositório
   **uma vez** (`load` ignora chamadas seguintes); salvar/testar/prévia rodam no `viewModelScope` e
   terminam mesmo com a Activity recriada; a prévia de voz para em `onCleared` (sair de
   Configurações), não na rotação. Textos das corrotinas usam o contexto do app (não seguram a
   Activity destruída). O pedido de ACCESS_LOCAL_NETWORK vira sinal no rascunho
   (`localNetworkRequested`/`retestAfterLocalNetwork`): a composição atual lança o launcher e o
   resultado refaz o teste mesmo depois de girar com o diálogo aberto.
4. **Conversa rola sozinha só quando muda** (`ConversationScroll`/`AutoScrollToEnd`): a chave
   (quantidade, tamanho da última) do último rolar fica em `rememberSaveable`; recriar com a mesma
   conversa mantém a posição restaurada. Vale para a principal e o painel.
5. **`LumeExpandable`** guarda aberto/fechado em `rememberSaveable`.
6. **Painel** salva `unlockRequestedFor` e `seenByUser` no `onSaveInstanceState`: a rotação não pede
   o desbloqueio de novo para o mesmo pedido. `unlockRequested`/`openingApp` não são restaurados (o
   callback do keyguard é da instância antiga; restaurar `true` poderia travar o fechamento).

Fora do escopo: morte do processo em Configurações descarta o rascunho não salvo (as chaves
digitadas não devem ir para o `Bundle`); o resto já é persistido.

## Validação

- JVM: `AssistantLayoutTest` (dois lados de 480 dp e 600 dp, selo), `SettingsViewModelTest` (lê uma vez, rascunho não é sobrescrito, ação no escopo do
  ViewModel e prévia parada ao limpar), `ConversationScrollTest`.
- Emulador API 37 (próprio, `E2eRotationDeviceTest`, rotação real por `requestedOrientation` e
  `recreate()`): U-06 conversa (visível na tela, `assertIsDisplayed`) + rascunho mantidos e 1 pedido
  ao LLM; U-07 continua em Configurações com URL/modelo digitados; U-08 painel girado sem nova
  invocação nem reabrir o microfone. `AssistantLayoutDeviceTest` (U-09..U-12: teclado em 360×600
  esconde, em 800×900 mantém; deitado com campo junto da conversa e avisos abaixo do Lume; selo).
  U-01..U-03 e `LumeSemanticsDeviceTest` seguem verdes.
- Contraprova: os mesmos testes com `app/src/main` da `main` falham em U-06 ("The component is not
  displayed", conversa escondida deitada) e U-07 (rascunho voltou ao salvo); U-08 passa nos dois
  (guarda de regressão: o `savedInstanceState == null` já evitava a nova invocação).
- A32: girar com o painel sobre a tela de bloqueio e com o bouncer aberto — `verificar`.
