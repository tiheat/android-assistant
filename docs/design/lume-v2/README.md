# Lume v2 — especificação aprovada e implementação

Direção visual **Lume v2** e o **Design System** do app, aprovados pelo usuário em 22/12/2026 e
implementados na camada `com.tiago.androidassistant.ui.designsystem` (o `applicationId` do app é `com.tiago.lume`; o package Kotlin não mudou, [ADR 0021](../../decisions/0021-rebrand-lume.md)).

| Arquivo | Conteúdo |
| --- | --- |
| [`design-system.md`](design-system.md) | Tokens (cores dos 4 temas × claro/escuro, tipografia, espaçamento, raios, movimento), orbe/carinha, ícones e componentes |
| [`lume-v2-especificacao.md`](lume-v2-especificacao.md) | Mudanças do v2, temas/aparência, copy de erro (variantes), carinha por estado, painel e gestos |
| [`lume-v2.html`](lume-v2.html) / [`design-system.html`](design-system.html) | Mockups interativos aprovados (abrir no navegador) |
| [`mockups/`](mockups/) | Prévias WebP dos mockups aprovados (referência visual) |
| [`previews/`](previews/) | Prints do app implementado (catálogo de previews renderizado no emulador) |

## Decisões aprovadas

1. **Temas:** Creme (padrão), Maré, Lavanda e Floresta, cada um claro/escuro.
2. **Modo de aparência:** Seguir o sistema (padrão) / Claro / Escuro, independente do tema.
3. **Aplicação imediata e persistida:** chaves `theme_id` (`creme|mare|lavanda|floresta`) e
   `appearance_mode` (`system|light|dark`) no DataStore (`SettingsRepository`), lidas pelo app e
   pelo painel do assistente; seção **Aparência** no topo de Configurações, sem botão “Salvar”.
4. **Topo da tela inicial limpo:** sem o título “Assistente” com a bolinha de status; ficam só
   “Limpar” (com conversa) e a engrenagem.
5. **Copy de erro Variante A** (clara e direta), sem “Ops”, exclamações, emoji ou linguagem fofa
   em erros/permissões; CTAs “Tentar novamente”, “Abrir ajustes”, “Abrir configurações”.
6. **Carinha em todos os estados** (desligado, baixando, ouvindo, capturando, transcrevendo,
   pensando, falando, erro, sem permissão) com movimento comedido só nas fases ativas (piscar e
   orelhas 4,8 s; boca 0,8–0,9 s; pontinhos 1,3 s), estados passivos estáticos, sem pulsos de anéis
   nem morph; fallback estático com “remover animações” e fora de primeiro plano.
7. **Painel do assistente:** só **Abrir** (primário) e **Fechar** (mute); sem “Cancelar”, “Falar de
   novo” ou retry no erro. Fechar e toque fora param a fala e fecham; arrastar para cima no
   handle/cabeçalho abre o app (folha segue o dedo, ≥ 96 dp ou ≥ 600 dp/s, saída 220 ms, entrada do
   app 240 ms, volta com mola sem quique). O painel mostra só a invocação atual.
8. **Fonte Nunito empacotada** (`res/font/nunito.ttf`, variável, SIL OFL 1.1 —
   `app/src/main/assets/licenses/OFL-1.1-Nunito.txt`), com fallback do sistema.
9. **19 ícones vetoriais locais** (`LumeIcons`), sem `material-icons-extended`.
10. **Escopo:** UI/UX + preferências locais; pipeline de voz/LLM/STT/TTS inalterado.
11. **Principal por altura disponível (ADR 0032, issue #83):** avisos logo abaixo do Lume; com
    conversa, o selo "Ouvindo 'Hey Jarvis'" sai do cabeçalho (o orbe anuncia o estado; outros estados
    seguem com selo); janela baixa (< `compactHeight` 480 dp, celular deitado) = coluna do Lume
    (orbe/estado, avisos, "Sempre ouvindo", botões) + coluna do chat (conversa + campo); teclado
    aberto esconde avisos/"Sempre ouvindo"/botões só com altura livre < `typingRoomyHeight` 600 dp.
    Ver [docs/design/README.md](../README.md#estado-de-tela-e-rotação).

**Contraste aceito (decisão do usuário, 22/12/2026):** `outlineStrong` fica em 1,6–2,4:1 (abaixo
de 3:1 não textual) e `onPrimary` sobre `tertiary` em 4,09:1 no Creme claro. Os tokens aprovados
foram mantidos; ver [ADR 0009](../../decisions/0009-design-lume-v2.md#contraste-abaixo-do-mínimo-aceito-pelo-usuário-22122026).

## Mapa da implementação

| Peça | Código |
| --- | --- |
| Temas, modo e tokens (`LumeColors`, `LumeSpacing`, `LumeRadii`, `LumeSizes`, `LumeMotion`, `LumePanelGesture`) | [`LumeTokens.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeTokens.kt), [`LumePalettes.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumePalettes.kt) (gerado de `lume-v2.html`) |
| `LumeTheme`, `AppTheme.*`, `LumeShapes`, `LumeAnimations`, reduced motion | [`LumeTheme.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeTheme.kt) |
| Tipografia (Nunito) | [`LumeTypography.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeTypography.kt) |
| Ícones | [`LumeIcons.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeIcons.kt) |
| Orbe/carinha | [`LumeOrb.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeOrb.kt) |
| Componentes (botões, selos, cartões, avisos, switch, campo, segmented, cartão de tema, bolha, composer, top bar) | [`LumeComponents.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeComponents.kt) |
| Padrão de Configurações (`LumeSettingsScaffold`, `LumeSettingsSection`, `LumeOptionList`, `LumeNote`, `LumeGrid2`) | [`LumeSettings.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeSettings.kt) |
| Folha do painel, gesto e entrada do app (`LumeAssistSheet`, `PanelGesturePolicy`, `LumeAppEnter`) | [`LumePanel.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumePanel.kt) |
| Estado → apresentação (tela principal e painel) | [`AssistantPresentation.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/assistant/AssistantPresentation.kt) |
| Layout da principal por altura (lado a lado, teclado) | [`AssistantLayout.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/assistant/AssistantLayout.kt) |
| Previews e catálogo para prints | [`LumePreviewCatalog.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/preview/LumePreviewCatalog.kt), `DesignPreviewActivity` (só debug) |

## Configurações extensíveis

> **Desde o [ADR 0033](../../decisions/0033-configuracoes-hub-e-escuta.md) (issues #86/#95)**,
> Configurações é um **hub + páginas** ([configuracoes.md](../configuracoes.md)): `LumeNavRow` por
> página, `LumeSettingsPane` com o rodapé `LumeSaveBar` + `LumeActionFeedback`, campos de modelo com
> `LumeModelField`/`LumeModelPickerSheet` e lista e detalhe (`LumeSettingsListDetail`) ≥ 600 dp. As
> seções abaixo continuam sendo as peças das páginas, mas **sem** Salvar/mensagem próprios (vão para
> o rodapé da página) e com os campos de modelo pelo seletor. Item novo: uma linha no hub ou uma
> seção numa página, seguindo esse documento. O texto abaixo é o histórico da coluna única.

A tela de Configurações era uma sequência de seções do DS:

```kotlin
LumeSettingsScaffold(título, voltar) {
    AppearanceSection(…)                         // Aparência, Tema, Prévia
    LumeSettingsSection("Sistema") { … }          // assistente padrão + fallbacks do painel
    LumeSettingsSection("Escuta") { … }           // escuta sempre ligada, bateria, Samsung
    VoiceSettingsSection(…)                       // Voz (PR #10): motor, estilos, voz/tom, salvar/amostra
    LumeSettingsSection("Transcrição da fala") { … } // motor, aviso de privacidade, modelo, Salvar/Testar
    LumeSettingsSection("Conexão") { … }          // LLM: campos, Salvar, Testar conexão
    LumeSettingsSection("Agente") { … }           // ferramentas, busca, alias bloqueado, perfis (ADR 0024)
}
```

Para uma seção nova (a **Voz** do PR #10 e a **Transcrição da fala** do PR #12 já seguem este
padrão, em `ui/settings/VoiceSettingsSection.kt` e `ui/settings/SttSettingsSection.kt`):
`LumeSettingsSection(rótulo)` + um ou mais `LumeCard`; motor
(“No aparelho” / “LiteLLM”) com `LumeSegmented`; vozes/estilos/modelos com `LumeOptionList`;
campos com `LumeTextField`; estado/aviso com `LumeBadge`/`LumeNotice`; ações com `LumeButton`
(`PRIMARY` para salvar, `SOFT` para testar) em `LumeActionRow`. Nada de cores/medidas na tela.

**Transcrição da fala** (PR #12): `TranscriptionCard`
([`SttSettingsSection.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/settings/SttSettingsSection.kt))
com `LumeSegmented` (**No aparelho** padrão com ícone de cadeado / **LiteLLM**); no aparelho, só a
explicação em `bodySmall` atenuado; no LiteLLM, `LumeNotice` `WARNING` “O áudio sai do celular”
(privacidade), `LumeTextField` do modelo (vazio = `openai/gpt-transcribe`) e **Testar transcrição**
(`SOFT`) ao lado de **Salvar** (`PRIMARY`). O cartão salva só a própria seção (a Conexão tem o
dela) e o resultado do teste/salvar aparece em `LumeNotice` dentro do cartão. Prints: telas
`settings-stt-device`, `settings-stt-litellm`, `settings-stt-testing` e `settings-stt-error` do catálogo
([`previews/settings-stt-*.webp`](previews/)); teste de UI em `TranscriptionCardDeviceTest`.

### Agente

**Agente** (ADR 0024): `AgentSettingsSection`
([`AgentSettingsSection.kt`](../../../app/src/main/java/com/tiago/androidassistant/ui/settings/AgentSettingsSection.kt)),
depois da Conexão. Um `LumeCard` “Ferramentas do agente” com `LumeSwitchRow` **Usar ferramentas**
(`Sparkle`, `PRIMARY`; ligado por padrão). Ligado: nota em `bodySmall` atenuado (“só consulta”),
`LumeSwitchRow` **Busca na web** (`Send`, `SECONDARY`), `LumeTextField` **Modelo com o celular
bloqueado** (`leve`; o desbloqueado é o Modelo da Conexão) e **Servidores MCP** (`ha`), um
`LumeDivider` e o `LumeSwitchRow` **Perfis separados para bloqueado e desbloqueado** (`Lock`,
`TERTIARY`; desligado por padrão) com o texto do trade-off: “Simples: uma chave; o app protege o
modo bloqueado. Avançado: o servidor também restringe o modo bloqueado; exige duas chaves
configuradas no LiteLLM.”. Com perfis separados, os dois campos do modo simples somem e entram dois
`LumeCard` (**Perfil bloqueado** / **Perfil desbloqueado**) com Modelo, Chave do perfil (senha,
`LumeBadge` “Salva” e “Remover chave salva”, como a da Conexão; vazia usa a da Conexão) e Servidores
MCP. Desligado “Usar ferramentas”, só a linha do switch aparece. O resultado de salvar aparece em
`LumeNotice` e **Salvar** (`PRIMARY`) fica em `LumeActionRow` no fim da seção (vale para os cartões
de perfil também). Prints: `settings-agent-default`, `settings-agent-profiles` e
`settings-agent-off` do catálogo ([`previews/settings-agent-*.webp`](previews/)).

Fases 3/4 (ADR 0026): a nota em `bodySmall` passou a explicar o que vale em cada estado
(desbloqueado consulta e controla, sensível pede “sim” por voz; bloqueado só consulta e pede
desbloqueio) e entrou um `LumeSwitchRow` **Ações simples com o celular bloqueado** (`Lock`,
`SECONDARY`; desligado por padrão) logo depois da Busca na web. Print:
`settings-agent-locked-writes`.

### Confirmação e desbloqueio

Estados das Fases 3/4 (ADR 0026), só com tokens/componentes existentes (nenhum componente novo):

- **Confirmando** (`AssistantState.Confirming`): mesma fase visual da captura (`LumeOrbPhase.CAPTURE`,
  mini ondas em movimento). Tela principal: selo “Esperando sua confirmação…”, título “Confirma?”,
  subtítulo “Diga “sim” para fazer ou “não” para cancelar.”. Painel: selo “Confirmando…”, o mesmo
  subtítulo e `LumeNote` (`Mic`) “Só um “sim” curto confirma; silêncio ou dúvida cancela.”. A
  pergunta (“Posso …? Diga sim ou não.”) aparece numa fala intermediária, depois do cartão de ações
  “Aguardando confirmação” (ADR 0030; antes ficava na bolha da resposta).
- **Esperando o desbloqueio** (há pedido pendente, painel parado): selo “Esperando o desbloqueio”,
  subtítulo “Use a digital, o rosto ou o PIN para eu continuar.” e `LumeNote` (`Lock`) com o prazo de
  2 minutos; o bouncer do sistema aparece por cima. Com a escuta contínua o cabeçalho segue “Ouvindo”
  e só a nota aparece.
- **Pedido expirado / descartado / desbloqueio não confirmado:** `LumeNote` (`Lock`) informativa em
  vez do cartão de erro do painel.
- Prints: `confirm`, `panel-confirming`, `panel-awaiting-unlock`, `panel-unlock-expired` e
  `settings-agent-locked-writes` ([`previews/fases-3-4/`](previews/fases-3-4/)).

### Conversa do modo agêntico

Issue #80 ([ADR 0030](../../decisions/0030-transparencia-modo-agentico.md)): cada turno com
ferramenta aparece em itens separados, na ordem em que acontecem — pedido do usuário, **fala
intermediária** (`LumeInterimBubble`: frase de espera, “Tentando de novo…”, texto antes da
ferramenta, pergunta de confirmação), **cartão de ações** da volta (`LumeActionCard`: uma linha por
chamada, descrição natural de `ToolPolicy.actionLabel` + desfecho) e a **resposta final** na bolha
do assistente (sem os preâmbulos concatenados). Componentes e estados na
[seção 11 do design-system](design-system.md#11-componentes-e-estados); nenhum token novo.

- A fala intermediária só aparece quando foi falada (texto sem voz não inventa frase); o cartão
  mostra a ação em curso nos dois casos.
- Confirmação: cartão “Aguardando confirmação” + a pergunta numa fala intermediária; desbloqueio:
  cartão “Aguardando desbloqueio” + a frase na resposta final; o cartão muda para o desfecho ao
  resolver (desbloqueado, não autorizado, tempo esgotado, interrompido).
- O painel sobre a tela bloqueada mostra os mesmos itens, só desta invocação.
- Prints (claro/escuro): `agent-done`, `agent-running`, `agent-search`, `confirm`,
  `panel-agent-done`, `panel-confirming`, `panel-awaiting-unlock`, `panel-unlock-expired` e
  `ds-conversation` (todos os estados do cartão) em [`previews/agente-transparencia/`](previews/agente-transparencia/).

## Prints

Gerados com o catálogo [`LumePreviewCatalog`](../../../app/src/main/java/com/tiago/androidassistant/ui/preview/LumePreviewCatalog.kt)
(as mesmas composições das `@Preview`), renderizado pela `DesignPreviewActivity` do build de debug
num emulador (instância isolada, 360×800 dp, animações no fallback estático):

```bash
adb shell am start -n com.tiago.lume/com.tiago.androidassistant.debug.DesignPreviewActivity \
  --es screen listen --es theme mare --ez dark true
adb exec-out screencap -p > listen-mare-dark.png
```

Telas: `idle`, `download`, `listen`, `capture`, `transcribe`, `think`, `speak`, `error`, `denied`,
`panel-listening`, `panel-transcribing`, `panel-thinking`, `panel-speaking`, `panel-error`,
`settings-appearance`, `settings-system`, `settings-voice-device`, `settings-voice-litellm`,
`settings-voice-custom` (PR #10), `settings-stt-device`, `settings-stt-litellm`, `settings-stt-testing`,
`settings-stt-error` (PR #12), `settings-connection`, `settings-agent-default`, `settings-agent-profiles`,
`settings-agent-off` (ADR 0024), `confirm`, `panel-confirming`, `panel-awaiting-unlock`,
`panel-unlock-expired`, `settings-agent-locked-writes` (ADR 0026), `agent-done`, `agent-running`,
`agent-search`, `panel-agent-done`, `ds-conversation` (ADR 0030), `ds-gallery`, `listen-chat`
(ADR 0032). Telas da principal aceitam o sufixo `-typing` (como se o teclado estivesse aberto;
o que sai depende da altura livre da janela).
