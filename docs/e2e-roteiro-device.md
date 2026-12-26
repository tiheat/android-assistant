# Testes e2e: catálogo de cenários e roteiro no aparelho

Estratégia e decisões: [ADR 0017](decisions/0017-testes-e2e-ci.md). Issue: [#30](https://github.com/tiheat/lume-android-assistant/issues/30).

Este documento é o **catálogo completo** dos cenários e2e (voz, rede/LLM, ciclo de vida, UI, TTS,
release, métricas) e o **roteiro para rodar a suíte no Galaxy A32** (os cenários que dependem de
áudio, hardware ou estado reais). **E2e aqui é só teste automatizado:** cada cenário tem um ID e o teste
ou script que o verifica na coluna "Teste" (`Classe#metodo`). O que é conferido por uma pessoa
(LiteLLM real, ambiente, memória e bateria) não é e2e e fica no passo a passo de
[validacao-manual-aparelho.md](validacao-manual-aparelho.md). `E2eCatalogTest` (JVM, roda no `mise run check`) quebra se um teste
citado aqui sumir, se um cenário com ID num teste e2e não estiver aqui ou se um ID se repetir.

## Como rodar

| Comando | O que roda | Onde |
| --- | --- | --- |
| `mise run e2e-smoke` | `@Smoke` + passe de permissão negada (U-04) | emulador ou aparelho (o mesmo dos PRs) |
| `mise run e2e-full` | tudo menos `@DeviceOnly` + ciclo de vida (C-01..C-04) | emulador (o mesmo do nightly) |
| `mise run e2e-device` | tudo, inclusive `@DeviceOnly` (áudio real) + ciclo de vida | Galaxy A32 |
| `mise run e2e-lifecycle` | só C-01..C-05 pelo host (`REAL_REBOOT=true` reinicia) | qualquer um, com os APKs já instalados |
| `mise run release-smoke` | R-01..R-04 (APK release assinado com a chave de debug) | emulador ou aparelho |
| `mise run device-test` | instrumentados sem filtro, sem seed de modelos (legado) | qualquer um |

Variáveis úteis (todas opcionais):

- `ANDROID_SERIAL=<serial>` escolhe o aparelho (`adb devices` lista).
- `TEST_CLASS=com.tiago.androidassistant.e2e.E2eLlmDeviceTest` (ou `Classe#metodo`) roda só aquilo.
- `WAKE_SURFACE=false` pula os testes que mexem no papel de assistente e na Home (WakeSurface,
  Rebind, FollowUp, MicPolicy).
- `EXTRA_ARGS="-e metricsTolerance 1.5 -e speakWithinSeconds 90 -e quietSeconds 120"` passa
  argumentos ao runner.
- `PERMISSION_DENIED_PASS=false` pula o passe de permissão negada (ele revoga e reconcede o microfone).
- `USE_ROOT=false` faz o ciclo de vida não usar `adb root` mesmo no emulador (simula o aparelho:
  C-02 por `run-as`, C-04 SKIP).

Saída: relatório HTML em `app/build/reports/androidTests/connected/`, XML em
`app/build/outputs/androidTest-results/` e artefatos em `app/build/e2e-artifacts/`:
`logcat.txt`, `metrics.txt` (linhas `E2E_METRIC`), `tts-probe.txt`, `lifecycle.txt`,
`release-smoke.txt`, `permission-denied-pass.txt` e, para cada teste que falhou,
`files/e2e-artifacts/<Classe>_<metodo>.{png,txt,logcat.txt,dumpsys.txt}` (screenshot, pilha,
logcat e estado de serviços/notificações no momento da falha). No CI tudo vai para o artifact
`e2e-smoke-api35` / `e2e-full-api<N>` e o resumo aparece na página do job.

Logs ao vivo: `adb logcat -s E2E` (início/fim/falha de cada teste, métricas, avisos para falar) e
`adb logcat -s Assistant AssistantService ListeningRestore` (app).

### Como os testes são montados

- **Motores reais** (openWakeWord, Silero, Whisper tiny) com os modelos semeados de
  `app/build/device-models` (`mise run device-models`; o script copia só o que falta via `run-as`).
- **Microfone** por WAV: `ScriptedMicrophone` entrega `assets/wake/*.wav` e `assets/stt/*.wav`
  (vozes sintéticas OpenAI, ver THIRD_PARTY_NOTICES) a ~2x o tempo real. Ruído, silêncio,
  wake invertida e frases longas são gerados no teste a partir desses WAVs (sem novos assets).
- **LLM**: `OpenAiChatClient` real contra `FakeLlmServer` (MockWebServer, SSE) em
  `http://127.0.0.1` no próprio processo. Nunca há LLM real nem segredo nos testes.
- **TTS**: fake (`RecordingSynthesizer`) nos cenários de fluxo; real em
  `VoicePipelineDeviceTest`, T-02 e D-01.
- **Injeção**: `TestHooks` (só em `src/debug`; o release tem um homônimo vazio em `src/release`)
  troca microfone/TTS/configurações/bloqueio/prazos no `AppContainer`, então serviço, painel e
  tela principal usam o mesmo controlador do teste. As configurações do usuário (DataStore,
  chave) não são tocadas, exceto o modo "sempre ouvindo" em S-01/S-03/S-04/C-xx, que é salvo e
  restaurado.

## Catálogo

Categorias: **Smoke** (todo PR/push, API 35), **Full** (nightly, API 26/30/35), **DeviceOnly**
(só aparelho físico, `mise run e2e-device`), **Host** (script `adb` fora do processo do app),
**JVM** (teste de unidade, `mise run test`). Não há categoria manual: `E2eCatalogTest` falha se uma
linha do catálogo tiver outra categoria ou não citar teste/script.

### Voz (wake word, captura, STT)

| ID | Categoria | Pré-condição | Passos | Resultado esperado | Teste |
| --- | --- | --- | --- | --- | --- |
| V-01 | Smoke | escuta ligada, LLM fake | "Hey Jarvis" + "qual vai ser a previsão do tempo…" | Capturing → Transcribing → Thinking → Speaking → Listening; transcrição com "tempo/previsão"; resposta DONE; TTS falou; 1 pedido; mic reaberto; métricas M-01/M-02 | `E2eVoiceScenariosDeviceTest#v01_wakeComandoSttLlmTtsVoltaAEscutar`, `VoicePipelineDeviceTest#heyJarvisMaisComandoPassaPorTodosOsEstados` (TTS real) |
| V-02 | Full | escuta ligada | fala sem a wake word e "Hey Jarvis" invertido | nenhuma captura, nenhum pedido | `E2eVoiceScenariosDeviceTest#v02_wakeInvalidaNaoAbreCaptura`, `OpenWakeWordDeviceTest` |
| V-03 | Full | escuta ligada | 10 s de ruído branco alto (~-15 dBFS) | sem falso positivo | `E2eVoiceScenariosDeviceTest#v03_ruidoAltoNaoDisparaWake` |
| V-04 | Full | escuta ligada | 60 s de sala silenciosa | segue Listening, sem aviso | `E2eVoiceScenariosDeviceTest#v04_silencioLongoSegueEscutando` |
| V-05 | Smoke | escuta ligada | "Hey Jarvis" e ninguém fala | aviso "Não ouvi nenhum comando." com tom de erro em ~6 s; volta a escutar; nada vai ao LLM | `E2eVoiceScenariosDeviceTest#v05_wakeSemComandoExpiraComAviso` |
| V-06 | Full | escuta ligada | "Hey Jarvis" + só ruído | não trava; "não ouvi"/"não entendi" (alucinação do Whisper fica no log) | `E2eVoiceScenariosDeviceTest#v06_wakeSeguidaDeRuidoNaoTrava`; JVM: `AssistantControllerTest` ("transcricao vazia avisa…") |
| V-07 | Full | escuta ligada | 4 frases seguidas com pausas < 0,5 s | um comando só, com começo e fim | `E2eVoiceScenariosDeviceTest#v07_fraseLongaViraUmComandoInteiro` |
| V-08 | Full | escuta ligada | ~25 s de fala contínua | corta no teto do VAD (20 s) e segue; 1 pedido | `E2eVoiceScenariosDeviceTest#v08_falaAlemDoTetoECortadaESegue` |
| V-09 | Full | resposta sendo falada | invocar o assistente durante a fala | mic fechado durante a fala (sem barge-in por voz, por desenho); invocação corta o TTS e captura o próximo comando | `E2eVoiceScenariosDeviceTest#v09_bargeInExplicitoInterrompeAFalaECaptura`; JVM: `AssistantControllerTest` ("invocacao durante a fala…") |
| V-10 | Full | escuta ligada | trocar servidor/modelo do LLM e STT para LiteLLM sem parar a escuta | próximo turno usa o novo servidor/modelo e a transcrição remota | `E2eVoiceScenariosDeviceTest#v10_trocaDeConfiguracaoEmTempoDeExecucao` |
| V-11 | Full | modelos semeados | WAVs "Hey Jarvis" (3 vozes) e negativos no motor real | detecta os positivos, ignora os negativos | `WakeWordDeviceTest`, `OpenWakeWordDeviceTest`; JVM: `OpenWakeWordOnnxTest` |
| V-12 | Full | modelos semeados | Whisper/Silero com as frases de teste | transcrição com recall ≥ 0,5; VAD separa frases | `SttInferenceDeviceTest` |
| V-13 | Full | app em 2º plano, papel de assistente | 2º "Hey Jarvis" com o painel aberto | novo turno no mesmo painel, com o contexto anterior | `WakeFollowUpDeviceTest#segundoHeyJarvisComOPainelAbertoAbreNovoTurno` |
| V-14 | Full | emulador/aparelho | trocar o tema salvo (Creme, Maré, Lavanda, Floresta) | só o alias do launcher do tema fica habilitado e é o único MAIN/LAUNCHER resolvido; app não é morto; tema original restaurado | `LauncherIconDeviceTest#v14_trocarOTemaTrocaOAliasDoLauncher`; JVM: `LauncherIconTest` |

### Rede e LLM

Matriz rápida em JVM (`LlmFailureMatrixTest`, cliente real + MockWebServer) e o caminho de voz
no aparelho (`E2eLlmDeviceTest`, OkHttp do Android). Política de retry no
[ADR 0020](decisions/0020-politica-de-retry.md): **1 retry do app só antes de resposta aproveitável**
(conexão sem envio, 5xx, 429; `Retry-After` ≤ 10 s), com o aviso "Tentando de novo…" (tela > 2 s,
voz > 4 s). Nunca repete read timeout, stream cortado, SSE malformado, resposta vazia, 4xx nem 422
`budget_exceeded`. Além disso o OkHttp reenvia o POST **uma vez** se a conexão cai antes de qualquer
resposta (`retryOnConnectionFailure`, ADR 0017 decisão 6) — o pedido pode chegar duas vezes ao LiteLLM.

| ID | Categoria | Pré-condição | Passos | Resultado esperado | Teste |
| --- | --- | --- | --- | --- | --- |
| L-01 | Smoke | escuta ligada | resposta SSE em pedaços | texto inteiro na tela e falado; sem tom de erro | `E2eLlmDeviceTest#l01_respostaSseCompletaEFalada`, `LlmFailureMatrixTest` |
| L-02 | Full | escuta ligada | SSE a conta-gotas (servidor vivo e lento) | chega inteiro, sem timeout | `E2eLlmDeviceTest#l02_sseLentoChegaInteiro` |
| L-03 | Full | escuta ligada | conexão cai no meio do stream | parcial marcado como falho, "Erro do LLM: Falha de rede…", tom; 1 pedido | `E2eLlmDeviceTest#l03_quedaNoMeioDoStream` |
| L-04 | Smoke | escuta ligada | HTTP 401/403, 422 `budget_exceeded`, 429/5xx | "Chave de API inválida ou sem permissão." (e demais avisos); corpo nunca na tela; só o 422 é também falado (ADR 0024) | `E2eLlmDeviceTest#l04_errosHttpComAvisoAmigavel` |
| L-05 | Smoke | escuta ligada | HTTP 422 `budget_exceeded` (orçamento do LiteLLM) | "Orçamento de uso do LLM esgotado. Aumente o limite (budget) da chave…" (≠ rate limit) | `E2eLlmDeviceTest#l04_errosHttpComAvisoAmigavel`, `LlmFailureMatrixTest` |
| L-06 | Smoke | escuta ligada | HTTP 429 | "Limite de uso do servidor atingido. Tente novamente em instantes." (2 pedidos: 1 retry, ADR 0020) | `E2eLlmDeviceTest#l04_errosHttpComAvisoAmigavel` |
| L-07 | Smoke | escuta ligada | HTTP 500/503 | "Erro no servidor do LLM. Tente novamente em instantes." (2 pedidos: 1 retry, ADR 0020) | `E2eLlmDeviceTest#l04_errosHttpComAvisoAmigavel` |
| L-08 | JVM | — | HTTP 422 sem `budget_exceeded` | aviso genérico "(HTTP 422)" | `LlmFailureMatrixTest` |
| L-09 | Smoke | escuta ligada, teto 3 s | servidor aceita e não responde | "A resposta demorou demais…" no teto (não no readTimeout de 60 s); volta a escutar | `E2eLlmDeviceTest#l09_llmTravadoEstouraOTetoEVoltaAEscutar` |
| L-10 | Full | escuta ligada | só `data: [DONE]` | "O servidor não retornou texto." | `E2eLlmDeviceTest#l10_respostaVaziaAvisa` |
| L-11 | Full | escuta ligada | 503, 503 (retry também falha) e depois resposta boa | 1º turno avisa (2 pedidos), 2º responde | `E2eLlmDeviceTest#l11_reconectaNoProximoTurno`, `LlmFailureMatrixTest` (queda + reenvio do OkHttp) |
| L-12 | Full | escuta ligada | servidor fora do ar | "Erro do LLM: Falha de rede…" | `E2eLlmDeviceTest#l12_servidorForaDoAr` |
| L-13 | Full | escuta ligada | URL/modelo vazios | "Configure a URL base e o modelo…", nenhum pedido | `E2eLlmDeviceTest#l13_semConfiguracaoAvisa` |
| L-14 | JVM | LLM travado | "Cancelar" durante Thinking | aborta a chamada em < 2 s | `LlmFailureMatrixTest` |
| L-15 | Full | escuta ligada | 503 e depois resposta boa no mesmo turno | responde sem aviso nem tom; 2 pedidos; sem "Tentando de novo" falado (espera < 4 s) | `E2eLlmDeviceTest#l15_retryComSucessoNoMesmoTurno`, `OpenAiChatClientRetryTest` |
| L-16 | Full | escuta ligada | 429 com `Retry-After: 5` e depois resposta boa | espera ~5 s, fala "Tentando de novo…" e depois a resposta; 2 pedidos | `E2eLlmDeviceTest#l16_retryAfterLongoAvisaFalado`, `OpenAiChatClientRetryTest`, `AssistantControllerTest` |
| L-17 | Full | escuta ligada | 422 `budget_exceeded` seguido de resposta boa na fila | aviso de orçamento; 1 pedido (sem retry) | `E2eLlmDeviceTest#l17_orcamentoEstouradoNaoRepete`, `OpenAiChatClientRetryTest` |
| L-18 | Full | escuta ligada, teto 3 s | servidor aceita e não responde (read timeout/travado) | "A resposta demorou demais…"; 1 pedido (sem retry) | `E2eLlmDeviceTest#l18_semRespostaNaoRepete`; JVM: `OpenAiChatClientRetryTest` (read timeout) |

### Serviço e ciclo de vida

| ID | Categoria | Pré-condição | Passos | Resultado esperado | Teste |
| --- | --- | --- | --- | --- | --- |
| S-01 | Smoke | app aberto, permissões | iniciar o serviço; "Parar" da notificação | notificação "ouvindo"; Parar encerra serviço, notificação e mic e deixa o modo de escuta em Desligada | `E2eServiceLifecycleDeviceTest#s01_servicoIniciaComNotificacaoEPara` |
| S-02 | Full | resposta sendo falada | "Cancelar" da notificação | TTS para, volta a escutar, troca guardada | `E2eServiceLifecycleDeviceTest#s02_cancelarDaNotificacaoDuranteAFala` |
| S-03 | Smoke | sempre ouvindo ligado | restauração (caminho do boot/atualização) | volta a escutar com o serviço de pé | `E2eServiceLifecycleDeviceTest#s03_restauracaoSempreOuvindoVoltaAEscutar` |
| S-04 | Full | sempre ouvindo desligado | restauração | serviço sai, mic não abre | `E2eServiceLifecycleDeviceTest#s04_restauracaoSemSempreOuvindoNaoSobe` |
| S-05 | Full | escuta pelo serviço, 1 troca desbloqueada | apagar a tela; "Hey Jarvis" + comando | segue escutando; o pedido bloqueado leva só system + comando (sem a conversa anterior) | `E2eServiceLifecycleDeviceTest#s05_telaApagadaSegueEscutandoSemVazarContexto`; JVM: `AssistantControllerTest`, `DeviceLockPolicyTest` |
| S-06 | Full | resposta sendo falada | outro app pede foco de áudio (música) | fala para, volta a escutar | `E2eServiceLifecycleDeviceTest#s06_perdaDeFocoDuranteAFala` |
| S-07 | Full | emulador (liga de verdade num celular) | ligação em curso; comando | foco recusado: resposta só na tela, sem fala/bipe, aviso de áudio ocupado | `E2eServiceLifecycleDeviceTest#s07_chamadaEmCursoRespostaSoNaTela`; JVM: `AssistantControllerTest` ("B3 - foco recusado…") |
| S-08 | Full | escutando | o microfone falha (captura tomada por outro app/ligação) | Error "Microfone…", mic solto, sem crash; tentar de novo pelo serviço (como a UI) logo depois volta a escutar e o serviço segue de pé | `E2eServiceLifecycleDeviceTest#s08_falhaDoMicrofoneViraErroSemCrash` |
| S-09 | Full | app aberto | liga/desliga 5x seguidas | sempre volta a escutar; sem mic preso nem erro | `E2eServiceLifecycleDeviceTest#s09_ligarEDesligarRepetidasVezes` |
| S-10 | Full | mic real, papel de assistente | escutar em 2º plano, com o painel e depois de fechá-lo | o KWS não recebe zeros (política de captura concorrente) | `WakeMicPolicyDeviceTest` |
| S-11 | Full | papel de assistente | processo do serviço de voz recriado | VoiceInteractionService religa sozinho | `VoiceServiceRebindDeviceTest` |
| S-12 | Full | app em 2º plano/tela bloqueada | wake word | painel abre sobre o app/keyguard e reabre a cada wake | `WakeSurfaceDeviceTest`, `WakeFollowUpDeviceTest#painelReabreNoProximoHeyJarvisDepoisDeFechado` |
| C-01 | Host | sempre ouvindo ligado | `adb install -r` (atualização) | `MY_PACKAGE_REPLACED` restaura: serviço de pé ou notificação "toque para reativar" (Android 14+ restringe) | `.github/scripts/e2e-lifecycle.sh` |
| C-02 | Host | serviço de pé | `kill -9` no processo (como root no emulador; `run-as` no aparelho) | pid novo; serviço sticky volta e restaura. Sem root, se o `run-as` não matar o processo (`unknown pid`, API 30), sai SKIP com o motivo | `.github/scripts/e2e-lifecycle.sh` |
| C-03 | Host | serviço de pé | tela apagada por 30 s | serviço e processo seguem vivos | `.github/scripts/e2e-lifecycle.sh` |
| C-04 | Host | emulador (`adb root`) | `force-stop` + `BOOT_COMPLETED` simulado com `--include-stopped-packages` (pacote parado não recebe broadcast) | restaura ou avisa (Android 15 não deixa FGS de mic no boot) | `.github/scripts/e2e-lifecycle.sh` |
| C-05 | Host | A32, `REAL_REBOOT=true` (desbloquear quando ligar) | reboot real + 1º desbloqueio | restaura ou mostra "toque para reativar" | `.github/scripts/e2e-lifecycle.sh` com `REAL_REBOOT=true` |

### Tela, permissão e acessibilidade

| ID | Categoria | Pré-condição | Passos | Resultado esperado | Teste |
| --- | --- | --- | --- | --- | --- |
| U-01 | Smoke | permissões concedidas, modo de escuta salvo e restaurado | abrir o app, "Iniciar escuta"; Configurações › Sistema e permissões › "Parar escuta agora" | principal sem "Parar escuta"; status "Tô te esperando!", serviço sobe; Parar encerra, mostra "Escuta parada." e deixa o modo Desligada (issue #95) | `E2eUiDeviceTest#u01_iniciarEPararEscutaPelaTela` |
| U-02 | Full | app aberto | digitar e enviar | pergunta e resposta do LLM fake na conversa | `E2eUiDeviceTest#u02_textoDigitadoMostraARespostaNaTela` |
| U-03 | Full | escuta ligada pela tela | recriar a Activity (rotação/tema/idioma) | escuta continua, mic não reabre | `E2eUiDeviceTest#u03_recriarActivityMantemAEscuta` |
| U-04 | Smoke | RECORD_AUDIO revogada antes | "Iniciar escuta" → "Não permitir" | aviso "Permissão de microfone negada" + "Abrir ajustes"; nada sobe | `E2ePermissionDeniedDeviceTest#u04_microfoneNegadoAvisaEOfereceAjustes` (passe próprio) |
| U-05 | Full | — | semântica do Lume | região viva do estado, rótulos, scrim | `LumeSemanticsDeviceTest`, `TranscriptionCardDeviceTest` |
| U-06 | Full | app aberto, LLM fake | digitar e enviar texto, digitar um rascunho; girar para paisagem e voltar | conversa e rascunho continuam na tela; 1 pedido só (turno não repete) | `E2eRotationDeviceTest#u06_rotacaoMantemConversaERascunho`; JVM: `ConversationScrollTest` |
| U-07 | Full | Configurações › Conexão (pelo hub) | digitar a URL base sem salvar; girar; recriar | continua na página Conexão (em duas colunas no celular deitado) com o texto digitado e "Alterações não salvas" (nada salvo) | `E2eRotationDeviceTest#u07_rotacaoEmConfiguracoesMantemRascunho`; JVM: `SettingsViewModelTest` |
| U-08 | Full | painel da invocação capturando | girar o painel | sem nova invocação: microfone não reabre, uma captura, nada ao LLM | `E2eRotationDeviceTest#u08_rotacaoDoPainelNaoRefazAInvocacao` |
| U-09 | Full | principal com conversa, 360×600 dp (≈ 530 dp livres: celular com teclado) | teclado aberto | avisos e botões saem; conversa, estado e campo ficam | `AssistantLayoutDeviceTest#u09_tecladoComPoucaAlturaEscondeAvisosEBotoes`; JVM: `AssistantLayoutTest` |
| U-10 | Full | principal com conversa, 800×900 dp (≈ 830 dp livres: tablet com teclado) | teclado aberto | avisos e botões continuam | `AssistantLayoutDeviceTest#u10_tecladoComAlturaFolgadaMantemAvisosEBotoes`; JVM: `AssistantLayoutTest` |
| U-11 | Full | principal com conversa, 800×360 dp (deitado) | — | conversa e campo na mesma coluna (campo embaixo); Lume e avisos (abaixo dele) na outra | `AssistantLayoutDeviceTest#u11_deitadoCampoJuntoDaConversaEAvisosAbaixoDoLume` |
| U-12 | Full | principal ouvindo a wake word | com e sem conversa | com conversa, sem o selo "Ouvindo 'Hey Jarvis'" (orbe anuncia o estado); sem conversa e em outros estados, selo fica | `AssistantLayoutDeviceTest#u12_comConversaSeloOuvindoSaiEOutrosEstadosFicam`, `AssistantLayoutDeviceTest#u12_semConversaSeloOuvindoContinua`; JVM: `AssistantLayoutTest` |
| U-13 | Full | principal ouvindo e parada | — | sem "Sempre ouvindo" nem "Parar escuta" (issue #95); parada, só "Iniciar escuta" | `AssistantLayoutDeviceTest#u13_principalSemSempreOuvindoNemPararEscuta`; JVM: `AssistantPresentationTest` |
| U-14 | Full | modo "Com o app aberto", permissões | parar e retomar a Activity; parar de novo | ao voltar para a tela ouve; ao sair para; o modo continua (issue #95) | `E2eUiDeviceTest#u14_comOAppAbertoOuveAoAbrirEParaAoSair`; JVM: `AppOpenPolicyTest` |
| U-15 | Full | Configurações, backend fake | abrir Conexão pelo hub; voltar duas vezes | resumo "host · modelo", selo "Chave salva", resumo da Escuta; voltar sobe ao hub e depois fecha | `SettingsHubDeviceTest#u15_hubAbrePaginaEVoltarSobe`; JVM: `SettingsViewModelTest` |
| U-16 | Full | Conexão sem mudança | digitar a chave; voltar; voltar no hub; "Salvar tudo" | Salvar só habilita com mudança; "Alterações não salvas" e selo "Não salvo"; diálogo "Descartar alterações?" salva e fecha | `SettingsHubDeviceTest#u16_salvarPorPaginaENaoSalvoPedeConfirmacaoAoSair`; JVM: `SettingsViewModelTest` |
| U-17 | Full | Testar conexão com HTTP 401 | testar; abrir Detalhes; fechar | resumo "Chave recusada pelo servidor." acima do rodapé; Detalhes com status/tipo, sem a chave nem o corpo HTTP; Fechar some | `SettingsHubDeviceTest#u17_resultadoCurtoComDetalhesRecolhiveis`; JVM: `SettingsModelsTest` |
| U-18 | Full | Voz LiteLLM, lista fake | abrir o seletor do modelo de voz; "Mostrar todos"; escolher | abre só com modelos de voz; sem "Digitar outro nome"/"Atualizar lista"; escolha vai ao rascunho | `SettingsHubDeviceTest#u18_seletorPreFiltradoMostrarTodosEEscolha`; JVM: `ModelCatalogTest`, `SettingsViewModelTest` |
| U-19 | Full | Sistema e permissões, modo Sempre ouvindo | trocar para "Com o app aberto"; "Parar escuta agora" | 3 opções, "Ouvindo agora", bateria só no Sempre; parar vira Desligada com "Escuta parada." | `SettingsHubDeviceTest#u19_cartaoEscutaTresOpcoesEPararAgora`; JVM: `SettingsViewModelTest` |
| U-20 | Full | janela 840×600 dp | tocar Agente na lista | hub e detalhe lado a lado; o detalhe troca para Agente | `SettingsHubDeviceTest#u20_duasColunasListaEDetalhe` |

### Voz de saída (TTS)

| ID | Categoria | Pré-condição | Passos | Resultado esperado | Teste |
| --- | --- | --- | --- | --- | --- |
| T-01 | Full | — | sondar `TextToSpeech` e `isLanguageAvailable(pt-BR)` | registra motor e pt-BR (`TTS_PROBE`); nunca falha por falta de voz, mas falha se o sistema tem motor que o app não enxerga (`<queries>` TTS_SERVICE, Android 11; no API 26 o `pm query-services` não lista motores e a checagem fica inerte) | `E2eTtsProbeDeviceTest#t01_sondaMotorEVozPtBr` |
| T-02 | Full | imagem com pt-BR | falar uma frase com o motor real | `Completed` em até 30 s | `E2eTtsProbeDeviceTest#t02_falaRealEmPtBrQuandoDisponivel` |
| T-03 | Full | — | voz remota (LiteLLM) ligada no AppContainer | fala pelo remoto com reserva do Android | `RemoteTtsWiringDeviceTest`, `PcmPlayerDeviceTest` |

### Release

| ID | Categoria | Pré-condição | Passos | Resultado esperado | Teste |
| --- | --- | --- | --- | --- | --- |
| R-01 | Smoke | — | `assembleRelease -PreleaseDebugSigning=true` | libs nativas arm64-v8a + x86_64 (sherpa, ORT), sem x86/armv7; informa o alinhamento de 16 KB | `.github/scripts/release-smoke.sh` |
| R-02 | Smoke | emulador com o debug | `install -r` do release e abrir | instala por cima, abre sem crash | `.github/scripts/release-smoke.sh` |
| R-03 | Smoke | permissões | "Iniciar escuta" | notificação "ouvindo" (motores nativos carregados). **Passe fraco** (`WEAK`) se o microfone do emulador não abrir: os modelos e o openWakeWord carregaram, mas só o R-04 exercita o sherpa-onnx; no aparelho o esperado é o texto de escuta | `.github/scripts/release-smoke.sh` |
| R-04 | Smoke | Android 12+ | `KEYCODE_ASSIST` | invocação captura sem `UnsatisfiedLinkError`/crash nem erro de JNI/R8 no processo do app (`NoSuchFieldError`, `NoSuchMethodError`, `ClassNotFoundException`, `JNI DETECTED ERROR`; o release usa R8, [ADR 0025](decisions/0025-r8-minify-release.md)) | `.github/scripts/release-smoke.sh` |

### Métricas de não-regressão

| ID | Categoria | Pré-condição | Passos | Resultado esperado | Teste |
| --- | --- | --- | --- | --- | --- |
| M-01 | Smoke | — | V-01 (emulador) / D-01 (A32) | latência por etapa (`listening_ready_ms`, `capture_ms`, `transcribe_ms`, `think_to_speech_ms`, `speech_to_listening_ms`, `turn_total_ms`) abaixo do teto | `E2eVoiceScenariosDeviceTest#v01_wakeComandoSttLlmTtsVoltaAEscutar` |
| M-02 | Smoke | — | V-01 / D-01 / S-09 | PSS escutando e depois do turno abaixo do teto | `E2eVoiceScenariosDeviceTest#v01_wakeComandoSttLlmTtsVoltaAEscutar` |

Tetos em `app/src/androidTest/assets/e2e/metrics-baseline.json` (perfis `emulator` e `device`).
São folgados de propósito: pegam regressão grosseira, não ruído do emulador do CI. Ajuste só com
dados (artifact `metrics.txt` de vários runs) no PR que muda o desempenho. Bateria não tem teste
automatizado: a medição fica na [validação manual](validacao-manual-aparelho.md#5-memória-e-bateria).

### Só no aparelho físico (áudio real)

| ID | Categoria | Pré-condição | Passos | Resultado esperado | Teste |
| --- | --- | --- | --- | --- | --- |
| D-01 | DeviceOnly | A32, silêncio no ambiente | quando o log pedir: "Hey Jarvis" … bipe … "que horas são?" | comando chega ao LLM fake, resposta falada pelo TTS real, volta a escutar; métricas `device` | `E2eRealAudioDeviceOnlyTest#d01_vozRealHeyJarvisComandoEResposta` |
| D-02 | DeviceOnly | A32 | 60 s (ou `quietSeconds`) de conversa/TV SEM a wake word | nenhuma captura | `E2eRealAudioDeviceOnlyTest#d02_semWakeWordNaoDisparaComAudioReal` |

## Roteiro no Galaxy A32

### Preparação (uma vez)

1. Opções do desenvolvedor → Depuração USB ligada; conecte o cabo e aceite a chave.
2. No Mac, na raiz do repositório:

   ```bash
   adb devices                      # anote o serial do A32
   export ANDROID_SERIAL=<serial>
   mise run deps && mise run device-models   # AAR nativo e modelos (~114 MB, uma vez)
   ```
3. Os testes instalam o **APK debug** por cima (mesma assinatura do seu debug: dados e
   configurações ficam). Se o app no aparelho for de outra assinatura, desinstale antes.
4. **Tire o PIN/senha/padrão durante o roteiro** (Configurações → Tela de bloqueio → Tipo de
   bloqueio → Deslizar ou Nenhum) e ponha de volta no fim. Os testes acendem a tela e tiram o
   keyguard com `wm dismiss-keyguard`, que **não destrava PIN**: com PIN, a tela fica no bloqueio
   e os testes de UI/painel falham por tempo esgotado. Se preferir manter o PIN, fique com o
   aparelho na mão e **desbloqueie sempre que a tela acender no bloqueio** (o log `E2E` mostra o
   teste atual). Isso afeta em especial:
   - **S-05** (apaga a tela de propósito e espera o keyguard): com "Nenhum" ele é pulado (sem
     bloqueio não há o que testar); com "Deslizar" roda inteiro; com PIN, desbloqueie depois que a
     resposta for pedida, quando o log mostrar `FIM …s05…`.
   - **C-03** (tela apagada 30 s) e o fim do ciclo de vida: com PIN, desbloqueie quando a tela
     acender, senão os passos seguintes (C-04/tocar em "Iniciar escuta") não acham a tela.
5. Deixe o aparelho com volume de mídia audível e, para D-01, num lugar silencioso.
6. Num segundo terminal, acompanhe: `adb logcat -s E2E Assistant AssistantService ListeningRestore`.

### O que os scripts mudam no aparelho e como volta

| Estado | Quem muda | Restauração automática | Se precisar restaurar à mão |
| --- | --- | --- | --- |
| Assistente padrão (papel *Assistente digital*) | `run-instrumented.sh`, testes `WakeSurface*`/`WakeFollowUp*`, `release-smoke.sh` | `trap` de saída dos scripts volta ao assistente de antes (`cmd role get-role-holders` no início) | Configurações → Apps → Apps padrão → **App assistente digital** → escolha o anterior (ex.: Google); ou `adb shell cmd role add-role-holder android.app.role.ASSISTANT <pacote> 0` |
| "Sempre ouvindo" | S-01/S-03/S-04, ciclo de vida | `@After` do teste + backup em `files/e2e-always-listening.backup` (restaurado no próximo teste se a instrumentação morrer) + `trap` dos scripts com o valor de antes do run | Tela principal do app → **Sempre ouvindo** |
| Permissão de microfone | passe U-04 (revoga e concede de volta) | script concede de novo no fim | Configurações → Apps → Assistente → Permissões → Microfone |
| APK instalado | `release-smoke.sh` instala o release | reinstala o debug no fim (`RESTORE_DEBUG=false` mantém o release) | `mise run install` |
| Tela de bloqueio do emulador | S-05 liga o keyguard de deslizar só no emulador | volta no fim do teste | — |

O fim de cada `am instrument` força a parada do app: se você usava o "sempre ouvindo", o valor é
restaurado, mas a escuta só volta ao abrir o app (ou no próximo boot/atualização).

### 1. Suíte automatizada no aparelho (≈ 30-40 min)

```bash
mise run e2e-device
```

- Quando aparecer `>>> FALE AGORA` no log (D-01), diga **"Hey Jarvis"**, espere o bipe e diga
  **"que horas são?"**. Você deve ouvir "Teste do assistente concluído. A voz funcionou.".
- Em D-02 (`>>> NÃO diga a wake word`), converse normalmente ou deixe a TV ligada por 60 s.
- No fim, o ciclo de vida (C-01..C-04) roda pelo host; C-04 aparece como SKIP (sem `adb root` no
  aparelho de produção) e C-02 depende do `run-as` conseguir matar o processo do app: se não
  conseguir, sai SKIP com o motivo (com root, no emulador do CI, ele sempre roda). O modo "sempre ouvindo" volta ao valor que você tinha.
- Resultado: `BUILD SUCCESSFUL`, `Ciclo de vida: 0 falha(s)` e o HTML em
  `app/build/reports/androidTests/connected/index.html`. Métricas do A32 em
  `app/build/e2e-artifacts/metrics.txt` (perfil `device`).

Rodar um cenário só: `TEST_CLASS=com.tiago.androidassistant.e2e.E2eLlmDeviceTest#l04_errosHttpComAvisoAmigavel mise run e2e-device`.

### 2. Reboot real (C-05)

```bash
REAL_REBOOT=true mise run e2e-lifecycle
```

Com o "sempre ouvindo" ligado pelo script, o aparelho reinicia; **desbloqueie** quando ligar.
Esperado: `C-05 PASS`. Até o Android 14 a escuta volta sozinha; no Android 15+ o sistema não deixa
o boot iniciar o serviço de microfone e aparece a notificação "toque para reativar".

### 3. Release no aparelho (opcional)

`mise run release-smoke` instala o APK **release assinado com a chave de debug** por cima do
debug (mantém modelos e configurações). Esperado: R-01..R-04 PASS. Para voltar ao debug:
`mise run install`.

### 4. Depois: validação manual (não é e2e)

Uso real com o LiteLLM de verdade, ambiente, memória/bateria e diagnóstico da wake word:
[validacao-manual-aparelho.md](validacao-manual-aparelho.md) (a skill de usuário
`validar-aparelho` conduz o passo a passo).
