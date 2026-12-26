# ADR 0033 — Configurações em hub + páginas, seletor de modelos e escuta em Sistema e permissões

- **Status:** em andamento (implementado na branch `feat/configuracoes-hub-86-95`; JVM, guardrail
  e `mise run check` verdes; `mise run e2e-smoke` (inclui U-01 novo) e `SettingsHubDeviceTest`,
  `AssistantLayoutDeviceTest`, `TranscriptionCardDeviceTest`, `E2eUiDeviceTest` (U-14) e
  `E2eRotationDeviceTest` (U-07) verdes no emulador API 37 em 26/12/2026; servidor LiteLLM real
  (endpoints do seletor), A32 e Play Console `verificar`)
- **Registrado em:** 26/12/2026
- **Issues:** [#86](https://github.com/tiheat/lume-android-assistant/issues/86) (redesign, aprovado
  pelo usuário em 26/12/2026) e [#95](https://github.com/tiheat/lume-android-assistant/issues/95)
  (escuta fora da tela principal). Proposta: [PR #88](https://github.com/tiheat/lume-android-assistant/pull/88).
- **Numeração:** 0029 (telemetria), 0030 (transparência) e 0032 (rotação) estão na `main`; 0031 é do
  PR #92 (aberto). Este é o 0033.
- **Design:** [docs/design/configuracoes.md](../design/configuracoes.md) (especificação, mockups e a
  seção *Implementação*). Este ADR registra só a decisão e o estado.
- **Evidências:** [SettingsScreen.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsScreen.kt)
  (`SettingsScreen`/`SettingsContent`), [SettingsPages.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsPages.kt)
  (hub, páginas, cartão Escuta, Sobre, seletor), [SettingsViewModel.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsViewModel.kt)
  (rascunho, salvar por página, resultados, seletor, escuta; `SettingsBackend`),
  [SettingsModels.kt](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsModels.kt)
  (páginas, campos de modelo, mensagens), [LumeSettingsNav.kt](../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeSettingsNav.kt)
  (componentes novos do DS), [ModelCatalog.kt](../../app/src/main/java/com/tiago/androidassistant/llm/ModelCatalog.kt)
  (`/v1/models` + tipo), [AppOpenListening.kt](../../app/src/main/java/com/tiago/androidassistant/service/AppOpenListening.kt)
  e [SettingsRepository.kt](../../app/src/main/java/com/tiago/androidassistant/data/SettingsRepository.kt)
  (`ListeningMode`); testes JVM `SettingsViewModelTest`, `SettingsModelsTest`, `ModelCatalogTest`,
  `AppOpenPolicyTest`, `SettingsRepositoryTest`, `AssistantPresentationTest`; instrumentados
  `SettingsHubDeviceTest` (U-15..U-20), `AssistantLayoutDeviceTest` (U-13), `E2eUiDeviceTest`
  (U-01, U-14), `E2eRotationDeviceTest` (U-07) em [docs/e2e-roteiro-device.md](../e2e-roteiro-device.md)

## Decisão

1. **Hub + páginas (opção A).** Hub com Assistente (Conexão · Voz · Agente), Celular e app (Sistema e
   permissões · Aparência) e Sobre (Q1 e Q2 conforme a proposta: Aparência no segundo grupo; página
   "Sobre o Lume" com versão, privacidade e licenças). Cada linha (`LumeNavRow`) mostra resumo e
   selo (Chave salva / Configurar / N avisos / Tudo certo / Não salvo); sem URL base, o hub abre com
   "Configure a Conexão primeiro". Perfis separados é subpágina do Agente (Avançado). Prompt do
   sistema fica em Conexão › Avançado (Q4); sem cartão de prévia na Aparência (Q6); "Remover chave"
   sem confirmação (Q7); nomes da proposta (Q8); duas colunas também no celular deitado (Q9).
2. **Navegação.** A página aberta fica no `SettingsViewModel` (sobrevive à rotação e à troca entre
   uma e duas colunas) em vez de um grafo `settings/*` do NavHost: é o mesmo comportamento (voltar
   do sistema e a seta sobem um nível) sem dividir o ViewModel entre rotas. Quem chega de fora usa a
   rota `settings?page=CONNECTION` (aviso "Abrir configurações" da principal). Largura ≥ 600 dp
   (`sizes.settingsWideWidth`): lista (`settingsListPane`, 320 dp) e detalhe (até 560 dp); altura
   < 480 dp: Salvar sobe para a barra do título e o resultado flutua no pé da página.
3. **Salvar por página (Q3 a).** Um rascunho só no `SettingsViewModel` (o do ADR 0032), com o que
   está gravado guardado para o selo "Não salvo". Rodapé fixo (`LumeSaveBar`) com Salvar
   (desabilitado sem mudança) e Testar conexão na Conexão; Voz salva voz e transcrição juntas;
   Perfis salva com o Agente. Sair com rascunho: "Descartar alterações?" com Salvar tudo, Descartar
   e Continuar editando. A lógica de salvar/testar/validar saiu da tela para o ViewModel
   (`SettingsBackend`), sem mudar o que é gravado.
4. **Área de resultado (§5.1).** `LumeActionFeedback` acima dos botões do rodapé (ou flutuante sem
   rodapé), uma por página, com os resumos da tabela do design, **Detalhes** recolhível (ação, tipo
   do erro, status HTTP, host e rota, modelo, chave "a do rascunho (não exibida)", rede local,
   duração e horário — nunca a chave, o `Authorization` nem o corpo HTTP, Q10), **Copiar detalhes**
   (clipboard marcado como sensível) e **Fechar**. Sucesso some em 8 s (Q11), menos com os detalhes
   abertos ou com TalkBack; erro fica até a próxima ação, edição ou Fechar. `liveRegion` educado para
   sucesso/andamento e assertivo para erro.
5. **Seletor de modelos (§5.2).** Todos os campos de modelo (Conexão, voz, transcrição, bloqueado e
   os dois perfis) viram `LumeModelField` + `LumeModelPickerSheet`: `GET /v1/models` (respeita a
   chave; o perfil usa a própria chave, vazia cai na da Conexão) e uma chamada de tipo
   (`/model_group/info`, reserva `/model/info`); sem tipo, heurística pelo nome com "(provável)" e
   aviso; pré-filtro pela categoria do campo, busca por nome e só **Mostrar todos** no rodapé; erro
   com **Tentar de novo**. **Sem "Digitar outro nome" e sem "Atualizar lista"** (decisão do usuário,
   26/12/2026): a lista recarrega a cada abertura e depois de um Testar conexão que deu certo. Cache
   só em memória no ViewModel por URL normalizada + hash local da chave. Valor salvo fora da lista
   continua valendo, com o selo "não encontrado no servidor". Nada de URL, chave ou lista em log.
6. **Escuta em Sistema e permissões (#95, Q13).** Cartão **Escuta** no topo com o modo em 3 opções
   (`ListeningMode`: Desligada · Com o app aberto · Sempre), selo "Ouvindo agora"/"Parada", **Parar
   escuta agora** só enquanto ouve (igual ao "Parar" da notificação: modo Desligada) e bateria
   (aviso, botões, passos da Samsung) só no modo Sempre. A tela principal perdeu o cartão "Sempre
   ouvindo" e o "Parar escuta"; ficou o **Iniciar escuta** avulso (sessão sob demanda, como antes:
   para ao tirar o app dos recentes) para não deixar a voz sem entrada na principal.
   - **Persistência:** a chave `always_listening` continua sendo a do boot/restauração (ADR 0007);
     a nova `listen_with_app_open` marca o modo "Com o app aberto". Quem tinha Sempre ligado continua
     no Sempre; quem não tinha fica em Desligada (antes a escuta sob demanda não era salva).
   - **Com o app aberto:** `MainActivity.onStart` liga a escuta (FGS de microfone com a Activity
     visível) e `onStop` desliga depois do turno em curso (girar não conta; voltar antes cancela).
     Não restaura no boot e não mostra a notificação além da do serviço enquanto ouve.
   - **Parar** (notificação e Configurações) grava Desligada, senão o Sempre voltaria no boot e o
     "Com o app aberto" na próxima abertura.

## Consequências

- Configurações deixa de ser uma coluna de ~6 telas: estado de relance no hub, um Salvar claro por
  página e aviso antes de perder edições. A principal fica mais limpa.
- Mensagens novas, curtas, com a explicação técnica nos Detalhes (antes só no adb).
- O seletor depende de `/v1/models` no servidor; sem ele, o valor salvo segue em uso e o seletor
  mostra o erro (Q12). Quem usava um nome que a chave não lista não consegue mais digitá-lo.
- Componentes novos no DS: `LumeNavRow`, `LumeNavGroup`, `LumeSaveBar`, `LumeActionFeedback`,
  `LumeSettingsPane`, `LumeSettingsListDetail`, `LumeModelField`, `LumeModelOptionRow`,
  `LumeSkeletonRows`, `LumeModelPickerSheet`, `LumeConfirmDialog`; ícones `ChevronRight`, `Link`,
  `Info`, `Phone`, `Copy`, `Search`; tokens `settingsWideWidth`, `settingsListPane`,
  `feedbackDetailsMaxHeight`, `skeletonRow`, `pickerListMaxHeight` e `feedbackAutoDismissMs`.
- Privacidade e Play Store: nenhum dado novo sai do aparelho; o seletor só lista modelos no servidor
  que o próprio usuário configurou, com a mesma chave. Data safety inalterado; screenshots de
  Configurações na Play mudam (ver PR).

## Pendências (`verificar`)

- Servidor LiteLLM real com a chave virtual do usuário (§5.2 item 5): se `/v1/models` lista só os
  modelos da chave, se `/model_group/info` ou `/model/info` aceitam chave virtual e se TTS/STT têm
  `model_info.mode`. Sem isso, a heurística entra (o código cobre os dois casos).
- A32: modo "Com o app aberto" ao apagar a tela e voltar, Sempre após reboot (C-05), Parar da
  notificação e de Configurações, TalkBack no hub e na área de resultado, fonte 200%.
- Play Console: trocar os screenshots de Configurações e revisar a descrição (escuta em
  Configurações).
- Conflito previsto com o PR #92 (`AssistantScreen`/`AssistantPresentation`): quem entrar depois faz
  o rebase; aqui só saíram o cartão "Sempre ouvindo", o `STOP` e o `onAlwaysListening`.
