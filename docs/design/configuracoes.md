# Configurações: proposta de redesign (hub + páginas)

> **Status: proposta para validação**, issue [#86](https://github.com/tiheat/lume-android-assistant/issues/86).
> Nada aqui está implementado. A tela de produção (`ui/settings/SettingsScreen.kt`) não mudou. Depois
> da aprovação, uma sessão futura implementa com tokens e componentes do DS, testes e prints das
> telas reais, e registra a decisão num ADR.

Os mockups são HTML gerados por [`configuracoes/mockups/gerar.py`](configuracoes/mockups/gerar.py),
que lê as cores de `LumePalettes.kt`. Medidas, raios e tipografia seguem `LumeTokens.kt` e
`LumeTypography.kt`. Os prints em WebP saem do Chrome headless a 360 dp de largura e 2×. São
referência visual e podem diferir do Compose em detalhes de pixel. Para regerar:
`python3 -I docs/design/configuracoes/mockups/gerar.py --render`.

## 1. Diagnóstico da tela atual (main em `b132949`)

Hoje a tela é uma única coluna rolável (`LumeSettingsScaffold`) com 7 grupos e cerca de 30
controles, nesta ordem:

| # | Seção (rótulo) | Conteúdo | Como salva |
| --- | --- | --- | --- |
| 1 | Aparência / Tema / Prévia | Modo (Sistema/Claro/Escuro), 4 cartões de tema, prévia com orbe e selos | Na hora (sem botão) |
| 2 | Sistema | Assistente padrão do Android (estado e botão); Abrir o painel sem ser o assistente padrão (tela cheia e sobreposição, com estado e atalho) | Sem salvar (abre ajustes do Android; relê no `ON_RESUME`) |
| 3 | Escuta | Escuta sempre ligada: bateria (estado, “Permitir sem restrição”, “Abrir ajustes de bateria”), passos para Samsung | Sem salvar |
| 4 | Voz | Motor No aparelho/LiteLLM. No LiteLLM: aviso de privacidade, Estilo do Lume (Lume/Suave/Animado), Voz e tom (voz atual, lista de 13 vozes, tom, modelo de voz) | **Salvar voz** + **Ouvir amostra** |
| 5 | Transcrição da fala | Motor No aparelho/LiteLLM. No LiteLLM: aviso de privacidade e modelo de transcrição | **Salvar** + **Testar transcrição** |
| 6 | Conexão | URL base, Modelo, API key (selo “Salva”, “Remover chave salva”), Prompt do sistema | **Salvar** + **Testar conexão** (pede ACCESS_LOCAL_NETWORK quando precisa) |
| 7 | Agente | Usar ferramentas, nota de bloqueado/desbloqueado, Busca na web, Ações simples com o celular bloqueado, Modelo com o celular bloqueado, Servidores MCP, Perfis separados (2 cartões: modelo, chave e servidores) | **Salvar** |

Problemas:

1. **A tela é longa e não dá visão geral.** Com Voz e Transcrição no LiteLLM e perfis separados, são
   mais de 6 telas de rolagem. Não dá para ver de relance o que está configurado ou com problema.
2. **A ordem contradiz as dependências.** A Conexão é pré-requisito da conversa, da voz LiteLLM, da
   transcrição LiteLLM e do Agente, mas fica no sexto lugar. Quem abre Configurações pela primeira
   vez rola por Aparência e Sistema antes de achar o essencial.
3. **São quatro botões “Salvar” independentes**, além de seções que salvam na hora e seções sem
   salvar. Não fica claro o que um “Salvar” grava. Hoje, salvar a Conexão não grava uma mudança feita
   na Voz, e sair da tela perde as edições sem aviso.
4. **Voz e Transcrição estão separadas por nada**, e uma depende da Conexão, que está mais abaixo.
5. **Itens raros ficam no meio dos frequentes.** Fallback do painel, passos da Samsung, prompt do
   sistema, servidores MCP e perfis separados aparecem com o mesmo peso dos ajustes do dia a dia.
6. **Paisagem e tablet:** a coluna ocupa a largura toda. O layout compacto do PR #78 resolve a
   principal, mas Configurações continua numa coluna só.

## 2. Opções avaliadas

| | A. Hub + páginas (recomendada) | B. Página única em sanfona | C. Abas |
| --- | --- | --- | --- |
| Ideia | Lista de grupos com resumo e estado; cada grupo abre a própria página | Os mesmos grupos como cartões recolhíveis com resumo, na mesma tela | Abas no topo (Conexão, Voz, Agente, Sistema, Aparência) |
| Visão geral | Ótima: resumo e selo de estado por grupo | Boa enquanto tudo está fechado | Ruim: só a aba atual |
| Salvar | Um por página, num rodapé fixo; fica claro o que grava | Continua um por cartão (como hoje) | Um por aba |
| Escala (itens futuros) | Ótima: página nova ou linha nova | Média: a tela volta a crescer | Ruim: 5 abas já não cabem em 360 dp |
| Tablet/paisagem | Lista e detalhe lado a lado | Coluna única | Abas largas, conteúdo estreito |
| Navegação | Rotas novas (grafo `settings/*`), voltar do sistema | Nenhuma rota nova | Estado de aba |
| Custo | Médio (grafo, ViewModel compartilhado, `LumeNavRow`) | Baixo | Médio |
| Mockup | [hub](#3-estrutura-recomendada) | [opção B](configuracoes/mockups/opcao-b-sanfona-creme-claro.webp) | [opção C](configuracoes/mockups/opcao-c-abas-creme-claro.webp) |

**Recomendação: A, hub com páginas e um híbrido leve.** Itens avançados ficam recolhidos dentro da
página (`LumeExpandable`) ou numa subpágina (Perfis separados). Em tela larga, lista e detalhe ficam
lado a lado. B resolve pouco: a tela continua longa e com vários “Salvar”. C não cabe em 360 dp e
esconde o estado dos outros grupos.

## 3. Estrutura recomendada

```
Configurações (hub)
├─ ASSISTENTE
│  ├─ Conexão                 → servidor LiteLLM, modelo, API key · Avançado: prompt do sistema
│  ├─ Voz                     → Voz do Lume (respostas) · Transcrição (o que você diz)
│  └─ Agente                  → ferramentas, busca, ações bloqueado, modelo bloqueado, MCP
│     └─ Perfis separados     → (subpágina, avançado)
├─ CELULAR E APP
│  ├─ Sistema e permissões    → assistente padrão · escuta com tela apagada · alternativas do painel
│  └─ Aparência               → modo · tema (aplica na hora)
└─ SOBRE  (a decidir: não existe hoje)
   └─ Sobre o Lume            → versão, licenças, privacidade
```

- **Ordem:** a ordem segue as dependências e a frequência de uso. O assistente (Conexão → Voz →
  Agente) vem antes do aparelho (Sistema → Aparência). Hoje a Aparência fica no topo, por decisão do
  Lume v2 ([lume-v2/README.md](lume-v2/README.md), decisão 3). Aqui ela desce para o segundo grupo;
  ver a questão Q1.
- **Linha do hub** (`LumeNavRow`, componente novo): ícone tonal, título, resumo do estado atual em
  uma ou duas linhas, selo opcional e chevron. A linha inteira é tocável, com no mínimo 48 dp.
  Resumos e selos:
  - Conexão: host e modelo; selo `Chave salva` (sucesso) ou `Configurar` (aviso) quando a URL está
    vazia ou é inválida (HTTP em release).
  - Voz: motor da fala e estilo, motor da transcrição.
  - Agente: ferramentas ligadas ou desligadas, busca, perfil único ou separados.
  - Sistema: selo `N avisos` (assistente padrão inativo, bateria otimizada, tela cheia bloqueada) ou
    `Tudo certo`.
  - Aparência: tema e modo.
  - Qualquer página com rascunho não salvo mostra o selo `Não salvo` (terciário).
- **Primeira vez:** sem URL base, o hub mostra no topo um `LumeNotice` de aviso, “Configure a
  Conexão primeiro”, com a ação **Configurar**.

### Mockups (celular retrato, 360 dp)

| Tela | Creme claro | Maré escuro |
| --- | --- | --- |
| Hub | ![Hub, Creme claro](configuracoes/mockups/hub-creme-claro.webp) | ![Hub primeira vez, Maré escuro](configuracoes/mockups/hub-mare-escuro.webp) |
| Conexão | ![Conexão OK, Creme claro](configuracoes/mockups/conexao-creme-claro.webp) | ![Conexão com erros, Maré escuro](configuracoes/mockups/conexao-mare-escuro.webp) |
| Voz | ![Voz, Creme claro](configuracoes/mockups/voz-creme-claro.webp) | ![Voz LiteLLM, Maré escuro](configuracoes/mockups/voz-mare-escuro.webp) |
| Agente | ![Agente, Creme claro](configuracoes/mockups/agente-creme-claro.webp) | ![Agente, Maré escuro](configuracoes/mockups/agente-mare-escuro.webp) |
| Sistema e permissões | ![Sistema, Creme claro](configuracoes/mockups/sistema-creme-claro.webp) | ![Sistema sem assistente padrão, Maré escuro](configuracoes/mockups/sistema-mare-escuro.webp) |

Outros estados e temas:

| Tela | Print |
| --- | --- |
| Hub com Voz não salva · Lavanda claro | ![](configuracoes/mockups/hub-lavanda-claro.webp) |
| Hub com tudo certo · Floresta escuro | ![](configuracoes/mockups/hub-floresta-escuro.webp) |
| Agente › Perfis separados · Creme claro | ![](configuracoes/mockups/agente-perfis-creme-claro.webp) |
| Aparência · Maré escuro | ![](configuracoes/mockups/aparencia-mare-escuro.webp) |
| Tablet 1280×800, lista e detalhe (Agente) · Creme claro | ![](configuracoes/mockups/duas-colunas-tablet-creme-claro.webp) |
| Celular deitado 800×360, lista e detalhe (Voz) · Maré escuro | ![](configuracoes/mockups/duas-colunas-paisagem-mare-escuro.webp) |
| Opção B, sanfona · Creme claro | ![](configuracoes/mockups/opcao-b-sanfona-creme-claro.webp) |
| Opção C, abas · Creme claro | ![](configuracoes/mockups/opcao-c-abas-creme-claro.webp) |

## 4. Mapeamento: item atual → novo local

| Item atual (seção de hoje) | Novo local | Visível por padrão? | Observação |
| --- | --- | --- | --- |
| Modo Sistema/Claro/Escuro (Aparência) | Aparência › Modo | sim | aplica na hora, como hoje |
| 4 temas (Tema) | Aparência › Tema | sim | aplica na hora |
| Prévia com orbe e selos (Prévia) | Aparência (opcional) | — | o próprio tema já aplica na hora; ver Q6 |
| Nota “valem na hora” | Aparência, rodapé | sim | |
| Assistente padrão do Android (Sistema) | Sistema › Assistente | sim | estado no selo do hub |
| Notificações em tela cheia (Sistema) | Sistema › Alternativas (recolhido) | aberto só sem assistente padrão | conta no selo de avisos quando bloqueada e o app não é o padrão |
| Aparecer sobre outros apps (Sistema) | Sistema › Alternativas (recolhido) | idem | “Não se aplica” no Android 15+ |
| Escuta sempre ligada: bateria e botões (Escuta) | Sistema › Escuta | sim | o interruptor “Sempre ouvindo” **continua na tela principal**; aqui ficam só os pré-requisitos do sistema |
| Passos para Samsung (Escuta) | Sistema › Escuta (recolhido) | não | |
| Motor da voz No aparelho/LiteLLM (Voz) | Voz › Voz do Lume | sim | selo Nuvem/No aparelho |
| Aviso de privacidade da voz (Voz) | Voz › Voz do Lume | sim (LiteLLM) | |
| Estilo do Lume: Lume/Suave/Animado (Voz) | Voz › Voz do Lume | sim (LiteLLM) | |
| Voz atual e lista de vozes (Voz e tom) | Voz › Avançado · voz, tom e modelo (recolhido) | não | selo “Personalizado” na linha recolhida quando foge do estilo |
| Tom e jeito de falar (Voz e tom) | Voz › Avançado | não | |
| Modelo de voz (Voz e tom) | Voz › Avançado | não | |
| Ouvir amostra (Voz) | Voz › Voz do Lume (botão SOFT) | sim (LiteLLM) | usa a Conexão do rascunho, como hoje |
| Salvar voz (Voz) | Rodapé fixo **Salvar** da página Voz | sim | grava voz e transcrição juntas (Q3) |
| Motor da transcrição No aparelho/LiteLLM | Voz › Transcrição | sim | |
| Aviso “O áudio sai do celular” | Voz › Transcrição | sim (LiteLLM) | |
| Modelo de transcrição | Voz › Transcrição | sim (LiteLLM) | |
| Testar transcrição | Voz › Transcrição (botão SOFT) | sim (LiteLLM) | |
| Salvar (Transcrição) | Rodapé fixo da página Voz | — | fundido com Salvar voz |
| URL base (Conexão) | Conexão › Servidor LiteLLM | sim | erro e aviso de HTTP, como hoje |
| Modelo (Conexão) | Conexão › Servidor LiteLLM | sim | |
| API key, selo Salva, Remover chave salva (Conexão) | Conexão › Servidor LiteLLM | sim | campo sensível, ver §6 |
| Prompt do sistema (Conexão) | Conexão › Avançado (recolhido) | não | ver Q4 (alternativa: Agente) |
| Salvar / Testar conexão (Conexão) | Rodapé fixo da página Conexão | sim | |
| Pedido de ACCESS_LOCAL_NETWORK (no teste) | Conexão, no Testar conexão | — | igual a hoje; status opcional em Sistema (Q5) |
| Usar ferramentas (Agente) | Agente › Ferramentas | sim | |
| Nota bloqueado/desbloqueado (Agente) | Agente › Ferramentas | sim | |
| Busca na web (Agente) | Agente › Ferramentas | sim | |
| Ações simples com o celular bloqueado (Agente) | Agente › Ferramentas | sim | |
| Modelo com o celular bloqueado (Agente) | Agente › Modelos e servidores | sim (perfil único) | atalho “Abrir Conexão” para o modelo desbloqueado |
| Servidores MCP (Agente) | Agente › Modelos e servidores | sim (perfil único) | |
| Perfis separados e trade-off (Agente) | Agente › Avançado › **Perfis separados** (subpágina) | não | linha com resumo “Desligado/Ligado” |
| Perfil bloqueado e desbloqueado: modelo, chave, servidores | Subpágina Perfis separados | — | com perfis ligados, a seção de modelos/servidores da página Agente dá lugar a um aviso que leva à subpágina |
| Salvar (Agente) | Rodapé fixo; vale para Agente e Perfis | sim | um rascunho só |
| *(novo, a decidir)* versão, licença Nunito, política | Sobre o Lume | — | Q2; não existe hoje |

## 5. Fluxos, estados e validação

- **Navegação.** Grafo aninhado `settings` com as rotas `hub`, `connection`, `voice`, `agent`,
  `agent/profiles`, `system` e `appearance`. O voltar do sistema e a seta do topo sobem um nível.
  Quem chega de fora vai direto à página certa, por exemplo o CTA “Abrir configurações” de um erro de
  conexão abre a página Conexão.
- **Rascunho.** Um `SettingsViewModel` no escopo do grafo `settings`, que estende o do PR #78, guarda
  o rascunho de todas as páginas. Navegar entre o hub e as páginas e girar a tela não perde nada. A
  página com rascunho mostra “Alterações não salvas” no rodapé e `Não salvo` no hub.
- **Salvar por página.** O rodapé fixo (`LumeSaveBar`, componente novo) tem **Salvar** (PRIMARY) e,
  quando houver, a ação de teste (SOFT): Testar conexão na Conexão. Na Voz, Ouvir amostra e Testar
  transcrição ficam dentro dos cartões, perto do que testam. O botão Salvar fica desabilitado sem
  mudanças. Aparência e Sistema não têm rodapé.
- **Sair com rascunho** (voltar no hub com alguma página `Não salvo`): diálogo “Descartar alterações?”
  com **Salvar tudo**, **Descartar** e **Continuar editando**. Ver Q3.
- **Carregando:** ao abrir, os campos aparecem desabilitados até a leitura do repositório, que é
  rápida (DataStore). Sem shimmer.
- **Salvando e testando:** o botão mostra o texto de andamento (“Testando…”) e os campos da página
  ficam bloqueados, como hoje.
- **Sucesso e erro:** um `LumeNotice` logo acima do rodapé, no cartão afetado, com a copy de hoje
  (Variante A). Erros de campo aparecem no próprio campo (`supporting` com erro). Erro de rede local
  traz a ação **Abrir ajustes**.
- **Dependências entre páginas:** Voz e Transcrição no LiteLLM e o modelo desbloqueado do Agente
  mostram uma `LumeNote` com o atalho **Abrir Conexão**. Testes e amostras continuam usando a Conexão
  do rascunho.
- **Sistema:** sem salvar. Cada item abre o ajuste do Android e o estado é relido no `ON_RESUME`.
- **Busca:** não recomendo. São cerca de 30 itens em 5 páginas, com resumos no hub. Reavaliar se
  passar de 8 páginas.

## 6. Campos sensíveis (API keys)

- As chaves (Conexão e dos dois perfis) nunca voltam ao campo. O campo fica vazio, com o selo
  **Salva** e a ajuda “Deixe em branco para manter”. **Remover chave salva** fica em vermelho e não
  pede confirmação, como hoje; ver Q7.
- O resumo do hub mostra só “Chave salva”, nunca parte da chave. O host da URL aparece no resumo por
  ser útil e não ser segredo, mas não vai para a telemetria (`SentryScrubber`).
- O campo usa `PasswordVisualTransformation` e `KeyboardType.Password`, sem autocorreção nem
  sugestões.

## 7. Celular deitado e tablet

- **Largura ≥ 600 dp** (tablet, celular deitado ou janela larga): lista e detalhe lado a lado. A
  lista do hub fica à esquerda (300–360 dp) e a página à direita, com a linha ativa em
  `primaryContainer`. O conteúdo da página vai até 560 dp (`sizes.panelSheetMaxWidth`).
- **Altura compacta** (`AppTheme.sizes.compactHeight`, 480 dp, do PR #78): sem rodapé fixo.
  **Salvar** sobe para a barra do título como botão compacto, ao lado do selo `Não salvo`, para não
  roubar altura.
- Menos de 600 dp de largura: uma página por vez, como nos mockups em retrato.

## 8. Acessibilidade

- Linha do hub: `Role.Button`, com descrição única que junta título, resumo e selo (ex.: “Sistema e
  permissões, 1 aviso, bateria otimizada”). Alvo de pelo menos 48 dp.
- Título de página e rótulos de seção com `heading()`, para o TalkBack navegar por títulos.
- Estado nunca só por cor: os selos sempre têm texto, como hoje.
- O `LumeNotice` de resultado entra como `liveRegion = Polite`, para ler “Configurações salvas” e
  os erros.
- Com fonte em 200%, resumos e selos quebram linha (o selo fica abaixo do resumo justamente por
  isso) e o rodapé empilha os botões se não couberem.
- Ordem de foco: topo → conteúdo → rodapé. Com o teclado aberto, o rodapé sobe junto com o
  `imePadding`, como no scaffold de hoje.
- Movimento: as transições entre páginas usam `AppTheme.animations`, que respeita “remover
  animações”.

## 9. Notas de Design System

Só tokens e componentes do Lume v2. Nada hardcoded nas telas. O que falta e entraria na camada
`ui/designsystem`:

| Peça nova | Base | Uso |
| --- | --- | --- |
| `LumeNavRow` | `LumeIconTile` + `titleMedium` + `bodySmall` (`muted`) + `LumeBadge` + chevron | linhas do hub e “Perfis separados” |
| `LumeNavGroup` (opcional) | `LumeCard` sem padding, linhas com `LumeDivider` | grupos do hub |
| `LumeSaveBar` | `surfaceRaised`, borda `outline`, `LumeActionRow`, dica com ponto `tertiary` | rodapé fixo das páginas |
| `LumeSettingsListDetail` | `LumeSettingsScaffold` em duas colunas | ≥ 600 dp |
| `LumeIcons.ChevronRight`, `Link`, `Info`, `Phone` | mesmo traço de 1,9 e grade de 24 | linha do hub, Conexão, Sobre, Sistema |
| Token `sizes.settingsListPane` (≈ 320 dp) | `LumeSizes` | largura da lista em duas colunas |

Seções, cartões, campos, segmentados, listas de opção, avisos, selos e botões continuam os de hoje.

## 10. Questões abertas para decidir

1. **Q1: posição da Aparência.** Proposta: grupo “Celular e app”, depois do Sistema. A alternativa é
   manter no topo, como aprovado no Lume v2.
2. **Q2: criar “Sobre o Lume”** (versão, licença Nunito OFL, política de privacidade)? Hoje não
   existe. Se não, a linha some do hub.
3. **Q3: salvar.** (a) um Salvar por página com rascunho compartilhado e diálogo ao sair (proposta);
   (b) salvar automático ao sair de cada página; (c) manter um Salvar por cartão como hoje. Também:
   Voz e Transcrição num Salvar só (proposta) ou separados?
4. **Q4: Prompt do sistema.** Fica em Conexão › Avançado (proposta, mesmo salvar de hoje) ou vai
   para Agente?
5. **Q5: status da permissão de Rede local** (Android 17) em Sistema? Hoje ela só é pedida no Testar
   conexão.
6. **Q6: o cartão Prévia** da Aparência sai, já que o tema aplica na hora, ou fica?
7. **Q7: “Remover chave salva”** pede confirmação?
8. **Q8: nomes.** “Sistema e permissões” ou só “Sistema”? “Voz do Lume · respostas” e “Transcrição
   · o que você diz” ou “Fala” e “Escuta”? Ordem dentro de Voz: a fala primeiro (proposta) ou a
   transcrição?
9. **Q9: duas colunas no celular deitado** (≥ 600 dp de largura) ou só em tablet?

## 11. Depois da aprovação

Uma sessão futura (issue de implementação ligada à #86):

1. Componentes e ícones novos no DS, com `@Preview` e entradas no `LumePreviewCatalog`.
2. O grafo `settings/*` e o `SettingsViewModel` compartilhado, sobre o PR #78.
3. Páginas montadas com as seções existentes (`ConnectionCard`, `VoiceSettingsSection`,
   `TranscriptionCard`, `AgentSettingsSection`, `AssistantRoleSection`, `AlwaysListeningSection`,
   `PanelFallbackSection`, `AppearanceSection`), sem mudar a lógica de salvar, testar e validar,
   exceto o que for decidido em Q3.
4. Testes de UI e e2e (IDs novos no catálogo de `docs/e2e-roteiro-device.md`), mais um ADR com a
   decisão e o índice atualizado.
5. Prints reais das previews no PR e revisão da página na Play Store (screenshots de Configurações).
