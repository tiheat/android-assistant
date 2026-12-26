# Configurações: redesign (hub + páginas)

> **Status: aprovado e implementado** (issues [#86](https://github.com/tiheat/lume-android-assistant/issues/86)
> e [#95](https://github.com/tiheat/lume-android-assistant/issues/95); decisão e estado no
> [ADR 0033](../decisions/0033-configuracoes-hub-e-escuta.md)). As questões abertas seguiram a
> proposta (§10) e o seletor ficou sem "Digitar outro nome" e sem "Atualizar lista". O que a
> implementação ajustou e os prints das telas reais estão em [§12](#12-implementação). Os mockups
> abaixo são a proposta aprovada (referência visual).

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
| 3 | Escuta | Escuta sempre ligada: bateria (estado, “Permitir sem restrição”, “Abrir ajustes de bateria”), passos para Samsung. Na tela principal ficam hoje os controles Sempre ouvindo, Ouvir com o app aberto e Parar escuta (saem, #95) | Sem salvar |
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
│  ├─ Sistema e permissões    → escuta (modo, parar, bateria) · assistente padrão · alternativas do painel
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
| Conexão | ![Conexão, página inteira, Creme claro](configuracoes/mockups/conexao-creme-claro.webp) | ![Conexão com erro de validação, Maré escuro](configuracoes/mockups/conexao-mare-escuro.webp) |
| Voz | ![Voz, Creme claro](configuracoes/mockups/voz-creme-claro.webp) | ![Voz LiteLLM, Maré escuro](configuracoes/mockups/voz-mare-escuro.webp) |
| Agente | ![Agente, Creme claro](configuracoes/mockups/agente-creme-claro.webp) | ![Agente, Maré escuro](configuracoes/mockups/agente-mare-escuro.webp) |
| Sistema e permissões | ![Sistema, Creme claro](configuracoes/mockups/sistema-creme-claro.webp) | ![Sistema com escuta Sempre, Maré escuro](configuracoes/mockups/sistema-mare-escuro.webp) |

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
| Interruptor “Sempre ouvindo”, “Ouvir com o app aberto” e “Parar escuta” (**tela principal**, #95) | Sistema › Escuta (modo em 3 opções + **Parar escuta agora**) | sim | **saem da tela principal**; ver §5.3 |
| Escuta sempre ligada: bateria e botões (Escuta) | Sistema › Escuta (aparece com o modo Sempre) | sim | os pré-requisitos de bateria ficam junto do modo que depende deles |
| Passos para Samsung (Escuta) | Sistema › Escuta (recolhido) | não | |
| Motor da voz No aparelho/LiteLLM (Voz) | Voz › Voz do Lume | sim | selo Nuvem/No aparelho |
| Aviso de privacidade da voz (Voz) | Voz › Voz do Lume | sim (LiteLLM) | |
| Estilo do Lume: Lume/Suave/Animado (Voz) | Voz › Voz do Lume | sim (LiteLLM) | |
| Voz atual e lista de vozes (Voz e tom) | Voz › Avançado · voz e tom (recolhido) | não | selo “Personalizado” na linha recolhida quando foge do estilo |
| Tom e jeito de falar (Voz e tom) | Voz › Avançado | não | |
| Modelo de voz (Voz e tom) | Voz › Voz do Lume, **seletor** (§5.2) | sim (LiteLLM) | saiu do Avançado: com o seletor, virou escolha simples |
| Ouvir amostra (Voz) | Voz › Voz do Lume (botão SOFT) | sim (LiteLLM) | usa a Conexão do rascunho, como hoje |
| Salvar voz (Voz) | Rodapé fixo **Salvar** da página Voz | sim | grava voz e transcrição juntas (Q3) |
| Motor da transcrição No aparelho/LiteLLM | Voz › Transcrição | sim | |
| Aviso “O áudio sai do celular” | Voz › Transcrição | sim (LiteLLM) | |
| Modelo de transcrição | Voz › Transcrição, **seletor** (§5.2) | sim (LiteLLM) | “Padrão” = vazio |
| Testar transcrição | Voz › Transcrição (botão SOFT) | sim (LiteLLM) | |
| Salvar (Transcrição) | Rodapé fixo da página Voz | — | fundido com Salvar voz |
| URL base (Conexão) | Conexão › Servidor LiteLLM | sim | erro e aviso de HTTP, como hoje |
| Modelo (Conexão) | Conexão › Servidor LiteLLM, **seletor** (§5.2) | sim | |
| API key, selo Salva, Remover chave salva (Conexão) | Conexão › Servidor LiteLLM | sim | campo sensível, ver §6 |
| Prompt do sistema (Conexão) | Conexão › Avançado (recolhido) | não | ver Q4 (alternativa: Agente) |
| Salvar / Testar conexão (Conexão) | Rodapé fixo da página Conexão | sim | |
| Pedido de ACCESS_LOCAL_NETWORK (no teste) | Conexão, no Testar conexão | — | igual a hoje; status opcional em Sistema (Q5) |
| Usar ferramentas (Agente) | Agente › Ferramentas | sim | |
| Nota bloqueado/desbloqueado (Agente) | Agente › Ferramentas | sim | |
| Busca na web (Agente) | Agente › Ferramentas | sim | |
| Ações simples com o celular bloqueado (Agente) | Agente › Ferramentas | sim | |
| Modelo com o celular bloqueado (Agente) | Agente › Modelos e servidores, **seletor** | sim (perfil único) | atalho “Abrir Conexão” para o modelo desbloqueado |
| Servidores MCP (Agente) | Agente › Modelos e servidores | sim (perfil único) | |
| Perfis separados e trade-off (Agente) | Agente › Avançado › **Perfis separados** (subpágina) | não | linha com resumo “Desligado/Ligado” |
| Perfil bloqueado e desbloqueado: modelo (**seletor**, com a chave do perfil), chave, servidores | Subpágina Perfis separados | — | com perfis ligados, a seção de modelos/servidores da página Agente dá lugar a um aviso que leva à subpágina |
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
- **Sucesso e erro:** sempre na área de resultado acima do rodapé fixo (§5.1), nunca no meio da
  página. Erros de campo continuam também no próprio campo.
- **Dependências entre páginas:** Voz e Transcrição no LiteLLM e o modelo desbloqueado do Agente
  mostram uma `LumeNote` com o atalho **Abrir Conexão**. Testes e amostras continuam usando a Conexão
  do rascunho.
- **Sistema:** sem salvar. O modo de escuta vale na hora; os demais itens abrem o ajuste do Android e o estado é relido no `ON_RESUME`.
- **Busca:** não recomendo. São cerca de 30 itens em 5 páginas, com resumos no hub. Reavaliar se
  passar de 8 páginas.

### 5.1 Área de resultado no rodapé (decidido pelo usuário)

Decidido pelo usuário em 26/12/2026, no comentário da #86. Todo resultado de **salvar, testar, ouvir
amostra ou remover chave**, em qualquer página, aparece num lugar só: na **área de resultado**
(`LumeActionFeedback`, componente novo), **logo acima do rodapé fixo** com Salvar/Testar. Nada
aparece no meio da página nem abaixo da seção que originou a ação.

**Posição e layout**
- A área faz parte do bloco inferior ancorado (`LumeSaveBar`), acima dos botões, no mesmo
  `surfaceRaised`. O bloco inteiro sobe com o `imePadding`. Com o teclado aberto, a área continua
  visível entre o conteúdo e o teclado.
- O tom segue o `LumeNotice`: `successContainer`/`errorContainer`/`warningContainer`, com o ícone
  Check ou Warning. Uma linha com o **resumo curto** (`titleSmall`) e, abaixo dele, o botão
  **Detalhes** quando houver detalhe. O botão **Fechar** (×, alvo de 48 dp) fica no canto.
- **Página sem rodapé** (altura compacta < 480 dp, em que o Salvar sobe para a barra do título):
  a área flutua ancorada ao pé da página (ou do painel de detalhe, em duas colunas), com sombra e
  margem `settingsH`. **Duas colunas** (≥ 600 dp): fica só no painel de detalhe, na largura do
  conteúdo (até 560 dp).
- Uma mensagem por página. Uma ação nova substitui a anterior.

**Detalhes recolhíveis**
- **Detalhes** abre e recolhe, abaixo do resumo, uma caixa `surface` com borda `outline` e
  `bodySmall`. Ela traz linhas *rótulo: valor* e tem no máximo cerca de 168 dp; acima disso rola por
  dentro. Fechada, só o resumo aparece.
- O conteúdo cobre o que hoje só se vê pelo adb: ação, tipo do erro (`LlmException.*`), status
  HTTP, host e rota (sem query), modelo, tempo, horário e, no caso de rede local, o estado da
  permissão. **Nunca** mostra a chave nem o cabeçalho `Authorization` (aparece “a do rascunho (não
  exibida)”). O trecho do corpo da resposta HTTP também não aparece, como hoje
  (`LlmException.Http.body` é só para log); ver Q10.
- **Copiar detalhes** (ícone Copy, novo) copia o mesmo texto, que nunca contém segredo. O clipboard
  é marcado como sensível (`EXTRA_IS_SENSITIVE`) por precaução. No Android 13+ quem confirma a cópia
  é o sistema; no 12 e abaixo, o app mostra “Detalhes copiados.” na própria área.
- Cada página guarda o estado aberto ou fechado e ele sobrevive à rotação (`rememberSaveable`).

**Duração e dispensa**
- **Sucesso:** fica até a próxima edição na página, a próxima ação ou **Fechar**. Também some após 8
  s, mas só com os detalhes fechados e sem TalkBack ligado (com leitor de tela não some sozinho).
- **Erro:** **persiste** até a próxima ação (salvar ou testar de novo), até a edição do campo
  ligado ao erro ou até **Fechar**.
- **Em andamento** (“Testando conexão…”, “Salvando…”): resumo neutro sem detalhes, no lugar da
  mensagem anterior. O botão da ação mostra o mesmo texto.
- **Validação:** o erro fica no campo, e a área mostra um resumo (“Corrija a URL base: use
  https://.”). Tocar no resumo leva ao primeiro campo com erro.

**Acessibilidade**
- `liveRegion = Polite` para sucesso e andamento e `Assertive` para erro. O foco não se move.
- **Detalhes** é `Role.Button` com `stateDescription` “recolhido”/“expandido” e descrição “Detalhes
  do erro” ou “Detalhes do resultado”. **Fechar** tem a descrição “Fechar mensagem”.
- O tom nunca é a única pista: sempre há ícone e texto. Com fonte em 200%, o resumo quebra linha e os
  detalhes rolam por dentro.

**Textos (resumo curto; o que hoje é longo vai para Detalhes)**

| Página · ação | Resultado | Resumo (proposta) | Texto de hoje |
| --- | --- | --- | --- |
| Conexão · Salvar | ok | Conexão salva. | Configurações salvas. |
| Conexão · Salvar | validação | Corrija a URL base: use https://. / Informe o modelo. | (só no campo) |
| Conexão · Salvar | falha ao gravar | Não foi possível salvar a Conexão. | mensagem da exceção |
| Conexão · Testar | ok | Conexão testada com sucesso. | Tudo certo: conexão OK (“…”) |
| Conexão · Testar | ok sem texto | Conexão OK, mas sem texto na resposta. | Conexão OK, mas o servidor não retornou texto. |
| Conexão · Testar | 401/403 | Chave recusada pelo servidor. | Chave de API inválida ou sem permissão. |
| Conexão · Testar | 404 | Modelo não encontrado no servidor. | igual |
| Conexão · Testar | 429 | Limite de uso atingido. Tente em instantes. | Limite de uso do servidor atingido… |
| Conexão · Testar | orçamento | Orçamento do LiteLLM esgotado. | Orçamento de uso do LLM esgotado. Aumente… |
| Conexão · Testar | 5xx | Erro no servidor do LiteLLM. | Erro no servidor do LLM… |
| Conexão · Testar | tempo esgotado | O servidor não respondeu em 30 s. | Tempo esgotado ao aguardar resposta do servidor |
| Conexão · Testar | rede | Sem conexão com o servidor. | Falha de rede: … |
| Conexão · Testar | rede local negada | Permissão de rede local negada. + ação **Abrir ajustes** | texto longo (vai para Detalhes) |
| Conexão · Remover chave salva | ok | Chave removida. | igual |
| Voz · Salvar | ok | Voz e transcrição salvas. (com um Salvar só, Q3) | Voz salva. / Transcrição salva. |
| Voz · Ouvir amostra | sem Conexão | Configure a Conexão para ouvir a amostra. + **Abrir Conexão** | Preencha uma URL base válida… |
| Voz · Ouvir amostra | erro | Não foi possível gerar a amostra. | Não foi possível gerar a amostra. + causa |
| Voz · Testar transcrição | ok | Transcrição testada com sucesso. | Tudo certo: … respondeu. |
| Voz · Testar transcrição | 404 | Modelo de transcrição não encontrado. | mensagem do HTTP |
| Voz · Testar transcrição | outros | mesmos resumos do Testar conexão | — |
| Agente · Salvar | ok | Agente salvo. | igual |
| Perfis · Remover chave | ok | Chave do perfil bloqueado removida. / …desbloqueado… | Chave removida. |
| Qualquer · Salvar | falha ao gravar | Não foi possível salvar. | mensagem da exceção |
| Seletor de modelos | erro | Não foi possível listar os modelos. (dentro do seletor, §5.2) | — |

As mensagens usam a copy Variante A: frase curta, ponto final, sem “Ops” e sem exclamação. A
explicação longa, como a da permissão de rede local do Android 17, vai para os Detalhes.

| Estado | Creme claro | Maré escuro |
| --- | --- | --- |
| Sucesso, detalhes fechados | ![](configuracoes/mockups/conexao-sucesso-creme-claro.webp) | ![](configuracoes/mockups/conexao-sucesso-mare-escuro.webp) |
| Sucesso, detalhes abertos | ![](configuracoes/mockups/conexao-sucesso-detalhes-creme-claro.webp) | ![](configuracoes/mockups/conexao-sucesso-detalhes-mare-escuro.webp) |
| Erro, detalhes fechados | ![](configuracoes/mockups/conexao-erro-creme-claro.webp) | ![](configuracoes/mockups/conexao-erro-mare-escuro.webp) |
| Erro, detalhes abertos | ![](configuracoes/mockups/conexao-erro-detalhes-creme-claro.webp) | ![](configuracoes/mockups/conexao-erro-detalhes-mare-escuro.webp) |
| Erro com teclado aberto / erro do Testar transcrição | ![](configuracoes/mockups/conexao-erro-teclado-creme-claro.webp) | ![](configuracoes/mockups/voz-erro-transcricao-mare-escuro.webp) |

### 5.2 Seletor de modelos do servidor (pedido do usuário)

Pedido do usuário em 26/12/2026, no comentário da #86: em vez de digitar o nome, o usuário
**escolhe numa lista de modelos que o LiteLLM oferece**. Vale para **todos os campos de modelo**:

| Campo | Tipo filtrado por padrão | Chave usada na busca |
| --- | --- | --- |
| Conexão · Modelo | Conversa | a da Conexão (rascunho) |
| Voz · Modelo de voz | Voz (TTS) | a da Conexão |
| Voz · Modelo de transcrição | Transcrição (STT); primeira opção “Padrão (openai/gpt-transcribe)” = campo vazio | a da Conexão |
| Agente · Modelo com o celular bloqueado | Conversa | a da Conexão (no modo simples, a mesma chave serve os dois estados) |
| Perfis · Modelo (bloqueado e desbloqueado) | Conversa | a **chave do perfil**; vazia usa a da Conexão. Cada chave vê só os próprios modelos |

**Endpoints do LiteLLM** (doc oficial, sem teste no servidor real):
1. **`GET /v1/models`** (OpenAI-compatível): devolve `data[].id` com os nomes públicos
   (`model_name`, inclusive aliases como `leve` e `medio`). A lista **já respeita a chave**: o campo
   `models` da chave virtual esconde o modelo de `/v1/models` e bloqueia o uso, e
   `model_info.discoverable: false` só esconde
   ([Restrict Model Access](https://docs.litellm.ai/docs/proxy/model_access)). **Não diz o tipo**
   do modelo.
2. **Tipo do modelo:** o LiteLLM guarda `model_info.mode` (`chat`, `completion`, `responses`,
   `embedding`, `audio_speech`, `audio_transcription`, `image_generation`, `rerank`…). Sem `mode`
   vem `null` e é tratado como `chat`
   ([campos do model_info](https://docs.litellm.ai/docs/proxy/model_cost_map_fields)). Esse campo
   sai em **`GET /model/info`**, a lista com as chaves de provedor mascaradas
   ([Model Management](https://docs.litellm.ai/docs/proxy/model_management)), e em
   **`GET /model_group/info`**, por grupo de modelo.
3. **Proposta:** `GET /v1/models` é a fonte da lista, porque respeita a chave. Depois vem **uma**
   chamada de enriquecimento (`/model_group/info`, com `/model/info` de reserva) só para ler o `mode`
   dos ids da lista. Mapeamento: `chat`/`completion`/`responses`/`null` → **Conversa**,
   `audio_speech` → **Voz**, `audio_transcription` → **Transcrição**, o resto → **Outros** (aparece
   só em “Mostrar todos”).
4. **Se o enriquecimento falhar ou for negado** (403 para chave virtual, versão antiga): a lista vem
   sem tipo, com o selo “sem tipo informado no servidor”. Uma heurística pelo nome sugere o filtro
   (`tts`/`speech` → Voz; `transcribe`/`whisper`/`stt` → Transcrição; `embed` → Outros) e o selo diz
   “provável”. Nada é escondido: **Mostrar todos** (no rodapé) tira o pré-filtro.
5. **A confirmar no servidor real**, com a chave do próprio usuário e sem colar segredos no PR/log:
   - se `/v1/models` com a chave virtual lista só os modelos dela (aliases incluídos);
   - se `/model_group/info` ou `/model/info` aceita chave virtual ou exige a master key, e se filtra
     pela chave;
   - se os modelos de TTS e STT têm `mode` preenchido no `config.yaml` (do contrário, a heurística
     entra; recomendação: preencher `model_info.mode` no servidor);
   - qual é a versão do LiteLLM.

**Componente** (DS Lume v2, só tokens):
- `LumeModelField`: parece um `LumeTextField`, mas é somente leitura. Mostra o valor atual, um
  `LumeBadge` com o tipo e o chevron. Tocar abre o seletor (`Role.Button`, descrição “Modelo: medio,
  conversa. Escolher modelo”).
- `LumeModelPickerSheet`: folha inferior no padrão `LumeAssistSheet` (handle, `surfaceRaised`, raio
  `xl` no topo, `scrim`). Tem título “Escolher modelo” e contexto (“Modelo de voz ·
  litellm.casa.lan”), **busca** por nome (`LumeTextField`, filtra por substring, com o teclado abrindo a folha
  em altura total) e a lista em `LumeOptionList` (id, selo do tipo, “atual” com Check). **Sem chips
  de filtro** (feedback do usuário na #86): cada campo já exige uma categoria fixa, então a folha
  abre **pré-filtrada** por ela (Conexão e perfis = Conversa; Voz = TTS; Transcrição = STT). Modelos
  de tipo desconhecido aparecem na lista com o selo “sem tipo informado”. Rodapé discreto, com uma
  só ação de texto: **Mostrar todos** (tira o pré-filtro). **Não há** “Digitar outro nome” nem
  “Atualizar lista” (decidido pelo usuário): só se escolhe o que o servidor oferece, e a lista
  recarrega sozinha (ver “Quando buscar”). Tocar numa linha escolhe e fecha. O valor entra no
  rascunho e o hub mostra `Não salvo`.
- Em tablet e duas colunas, a folha ocupa no máximo 560 dp (`panelSheetMaxWidth`), centralizada. Em
  altura compacta, abre em altura total.

**Estados**
- **Carregando:** “Buscando modelos em litellm.casa.lan…” e 3 linhas de esqueleto
  (`surfaceContainer`). Com “remover animações”, ficam paradas.
- **Lista:** valor atual no topo. Se ele não estiver na lista, aparece com o selo “não encontrado
  no servidor” (aviso), sem ser apagado.
- **Vazio** (pré-filtro sem itens): “Nenhum modelo de voz nesta chave.” com **Mostrar todos**.
- **Erro:** a mesma `LumeActionFeedback` de §5.1, **dentro da folha** (“Não foi possível listar os
  modelos.” com Detalhes: endpoint, tipo do erro, tempo; nunca a chave), a frase “O modelo atual
  (medio) continua valendo.” e a ação **Tentar de novo** (repete a busca da abertura, não é um atualizar manual). O valor atual
  **nunca** muda por falha.
- **Sem digitação manual:** o campo de modelo só muda pelo seletor. Um valor já salvo que não está
  na lista continua valendo e aparece com o selo “não encontrado no servidor”. Servidor sem
  `/v1/models`: o seletor mostra o erro e o valor atual segue em uso (ver Q12).

**Quando buscar e cache**
- A lista **recarrega ao abrir o seletor** (toda vez; se houver cache, aparece na hora e é
  atualizada em segundo plano) e **após um Testar conexão** que dá certo, em segundo plano e sem
  mensagem a mais. Não há botão de atualizar.
- O cache fica **em memória** no `SettingsViewModel`, com a chave *URL base normalizada +
  identificador da chave*. O identificador é um hash local da chave, que nunca é persistido nem
  enviado. O cache só evita tela vazia enquanto a nova busca roda.
  Nada vai para o DataStore.
- **Mudou a URL ou a chave no rascunho:** o cache daquela conexão é descartado. Na próxima abertura
  o seletor busca de novo. Se a folha estiver aberta, ela refaz a busca sozinha.
- A rede segue as regras do Testar conexão: HTTPS em release, pedido de ACCESS_LOCAL_NETWORK quando
  o host é da LAN, timeout de 10 s.
- **Privacidade:** a URL, a chave e a lista não vão para logs nem para o Sentry (`SentryScrubber`).
  Em log de debug sai só a contagem de modelos e o status.

| Seletor | Creme claro | Maré escuro |
| --- | --- | --- |
| Conexão, busca “me” | ![](configuracoes/mockups/seletor-conexao-creme-claro.webp) | ![](configuracoes/mockups/seletor-conexao-mare-escuro.webp) |
| Modelo de voz (TTS) | ![](configuracoes/mockups/seletor-tts-creme-claro.webp) | ![](configuracoes/mockups/seletor-tts-mare-escuro.webp) |
| Modelo de transcrição (STT) | ![](configuracoes/mockups/seletor-stt-creme-claro.webp) | ![](configuracoes/mockups/seletor-stt-mare-escuro.webp) |
| Vazio (pré-filtro sem itens) / Carregando / erro ao listar | ![](configuracoes/mockups/seletor-carregando-creme-claro.webp) | ![](configuracoes/mockups/seletor-erro-mare-escuro.webp) |

### 5.3 Escuta em Sistema e permissões (issue #95)

Feedback do usuário: a tela principal fica mais minimalista, sem **Sempre ouvindo**, **Ouvir com o
app aberto** nem **Parar escuta**. Tudo vai para **Configurações › Sistema e permissões**, num
cartão **Escuta** no topo da página, antes do Assistente padrão.

- **Modo em 3 opções** (`LumeOptionList`, vale na hora, sem Salvar): **Desligada**, **Com o app
  aberto** (ouve só com o Lume na tela) e **Sempre** (também com a tela apagada; mostra a
  notificação fixa). Um selo no cartão diz **Ouvindo agora** ou **Parada**.
- **Parar escuta agora** (SOFT) aparece só enquanto ouve. Faz o mesmo que o “Parar” da notificação:
  muda o modo para **Desligada** e mostra “Escuta parada.” na área de resultado (§5.1).
- **Bateria** (aviso, “Permitir sem restrição”, “Abrir ajustes de bateria”, passos para Samsung)
  aparece **dentro do cartão, só com o modo Sempre**, que é o único que depende dela.
- O hub resume o estado em **Sistema e permissões** (“Escuta: sempre · bateria otimizada”).
- Impactos a checar na implementação (#95): persistência entre reinícios e boot, notificação em
  primeiro plano, assistente nativo e painel, tela bloqueada, textos de permissão, e2e e Play Store.

| Estado | Creme claro | Maré escuro |
| --- | --- | --- |
| Sempre, ouvindo, bateria otimizada / bateria ok | ![](configuracoes/mockups/sistema-creme-claro.webp) | ![](configuracoes/mockups/sistema-mare-escuro.webp) |
| Com o app aberto | ![](configuracoes/mockups/sistema-app-aberto-creme-claro.webp) | |
| Parada, depois de Parar escuta agora | ![](configuracoes/mockups/sistema-parada-creme-claro.webp) | ![](configuracoes/mockups/sistema-parada-mare-escuro.webp) |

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
| `LumeSaveBar` | `surfaceRaised`, borda `outline`, `LumeActionRow`, dica com ponto `tertiary`, `imePadding` | rodapé fixo das páginas, com a área de resultado em cima |
| `LumeActionFeedback` | tons do `LumeNotice`, resumo `titleSmall`, **Detalhes** recolhível (`LumeExpandable` com `rememberSaveable`), Fechar, Copiar detalhes, `liveRegion` | resultado de salvar/testar (§5.1); também flutuante, sem rodapé |
| `LumeModelField` | aparência de `LumeTextField`, só leitura, `LumeBadge` do tipo e chevron | todos os campos de modelo (§5.2) |
| `LumeModelPickerSheet` | folha no padrão `LumeAssistSheet`, `LumeTextField` de busca, `LumeOptionList`, rodapé de ações de texto | seletor de modelos |
| `LumeSettingsListDetail` | `LumeSettingsScaffold` em duas colunas | ≥ 600 dp |
| `LumeIcons.ChevronRight`, `Link`, `Info`, `Phone`, `Copy` (Close já existe) | mesmo traço de 1,9 e grade de 24 | linha do hub, Conexão, Sobre, Sistema |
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
10. **Q10: Detalhes com trecho do corpo HTTP?** Hoje o corpo da resposta nunca vai para a tela
    (`LlmException.Http.body` é só para log). Proposta: manter assim e mostrar status, tipo, host,
    rota, modelo e tempo. A alternativa é mostrar até 300 caracteres do corpo, sem cabeçalhos, só em
    Detalhes.
11. **Q11: sucesso some sozinho após 8 s** (proposta, exceto com TalkBack ou com os detalhes
    abertos) ou fica até a próxima ação, como o erro?
12. **Q12: seletor de modelos.** Antes de implementar, confirmar no servidor real (§5.2, item 5)
    quais endpoints a chave virtual pode ler e se TTS e STT têm `model_info.mode`. Aceita a heurística
    pelo nome quando não tiver?

13. **Q13: modo de escuta como 3 opções** (Desligada · Com o app aberto · Sempre, proposta) ou dois
    interruptores separados como hoje? A proposta evita estados inválidos.

**Já decidido pelo usuário (26/12/2026, #86):** resultado de salvar/testar sempre acima do rodapé
fixo; mensagens curtas e específicas; detalhes técnicos em “Detalhes” recolhível (§5.1); seletor de
modelos do servidor em todos os campos de modelo, sem chips de filtro (pré-filtro pelo campo, busca por nome e “Mostrar todos” no rodapé), sem “Digitar outro nome” nem “Atualizar lista” (recarrega ao abrir e após Testar conexão); controles de escuta fora da tela principal, em Sistema e permissões (§5.3, #95).

## 11. Depois da aprovação (feito)

Itens executados na implementação (ver §12):

1. Componentes e ícones novos no DS, com `@Preview` e entradas no `LumePreviewCatalog`.
2. O grafo `settings/*` e o `SettingsViewModel` compartilhado, sobre o PR #78.
3. Páginas montadas com as seções existentes (`ConnectionCard`, `VoiceSettingsSection`,
   `TranscriptionCard`, `AgentSettingsSection`, `AssistantRoleSection`, `AlwaysListeningSection`,
   `PanelFallbackSection`, `AppearanceSection`), sem mudar a lógica de salvar, testar e validar,
   exceto o que for decidido em Q3.
4. Testes de UI e e2e (IDs novos no catálogo de `docs/e2e-roteiro-device.md`), mais um ADR com a
   decisão e o índice atualizado.
5. Prints reais das previews no PR e revisão da página na Play Store (screenshots de Configurações).

## 12. Implementação

Código: [`SettingsScreen.kt`](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsScreen.kt)
(`SettingsScreen` com estado e `SettingsContent` sem dependência do contêiner, usado também pelas
previews e testes), [`SettingsPages.kt`](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsPages.kt),
[`SettingsViewModel.kt`](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsViewModel.kt),
[`SettingsModels.kt`](../../app/src/main/java/com/tiago/androidassistant/ui/settings/SettingsModels.kt),
DS em [`LumeSettingsNav.kt`](../../app/src/main/java/com/tiago/androidassistant/ui/designsystem/LumeSettingsNav.kt),
lista de modelos em [`ModelCatalog.kt`](../../app/src/main/java/com/tiago/androidassistant/llm/ModelCatalog.kt).

O que mudou em relação à proposta:

- **Navegação:** a página aberta fica no `SettingsViewModel` (não num grafo `settings/*` do NavHost),
  para o mesmo ViewModel servir uma ou duas colunas e sobreviver à rotação sem dividir o rascunho
  entre rotas. Voltar e a seta sobem um nível; de fora, a rota `settings?page=CONNECTION` abre a
  página (aviso "Abrir configurações" da principal).
- **Tela principal (#95):** saíram o cartão "Sempre ouvindo" e o "Parar escuta". Ficou o
  **Iniciar escuta** avulso (escuta sob demanda, como antes) e o **Cancelar** do turno; o modo e o
  parar ficam no cartão Escuta. A dica da principal continua apontando para "Iniciar escuta".
- **Modo "Com o app aberto":** começa quando o Lume volta para a tela e para quando ele sai
  (`MainActivity.onStart`/`onStop`, depois do turno em curso; girar não conta). Não restaura no boot.
- **Edição e mensagem:** qualquer edição na página some com a mensagem anterior (sucesso ou erro);
  o andamento ("Testando…") só sai com o resultado.
- **Validação:** tocar no resumo "Corrija a URL base…" rola a página até os campos do topo.
- **Seletor:** o valor atual aparece no topo com o selo "atual" (e "não encontrado no servidor"
  quando a última lista não o tem); na transcrição, "Padrão (openai/gpt-transcribe)" é a primeira
  opção. O cache em memória mostra a lista na hora e ela é buscada de novo a cada abertura; um
  Testar conexão que dá certo atualiza a lista da Conexão em segundo plano.
- **Aparência:** sem o cartão de prévia (Q6), como no mockup.
- **Sobre o Lume (Q2):** versão, privacidade (com link para a política) e licenças (link para
  `THIRD_PARTY_NOTICES.md`).

### Prints das telas reais

Gerados no emulador API 37 (Pixel 7, 1080×2400, 420 dpi) com a `DesignPreviewActivity`
(`LumePreviewCatalog`, dados fictícios, sem rede) e, onde indicado, com o app de verdade. Ficam em
[`configuracoes/prints/`](configuracoes/prints/).

| Tela | Creme claro | Maré escuro |
| --- | --- | --- |
| Hub | ![](configuracoes/prints/settings-hub-creme-claro.webp) | ![](configuracoes/prints/settings-hub-mare-escuro.webp) |
| Hub, primeira vez / não salvo | ![](configuracoes/prints/settings-hub-first-creme-claro.webp) | ![](configuracoes/prints/settings-hub-dirty-mare-escuro.webp) |
| Conexão, sucesso | ![](configuracoes/prints/settings-connection-creme-claro.webp) | ![](configuracoes/prints/settings-connection-details-mare-escuro.webp) |
| Conexão, erro (fechado / Detalhes) | ![](configuracoes/prints/settings-connection-error-creme-claro.webp) | ![](configuracoes/prints/settings-connection-error-details-mare-escuro.webp) |
| Conexão, validação | ![](configuracoes/prints/settings-connection-validation-creme-claro.webp) | |
| Voz (LiteLLM) / erro do Testar transcrição | ![](configuracoes/prints/settings-voice-litellm-creme-claro.webp) | ![](configuracoes/prints/settings-stt-error-mare-escuro.webp) |
| Agente / Perfis separados | ![](configuracoes/prints/settings-agent-default-creme-claro.webp) | ![](configuracoes/prints/settings-agent-profiles-mare-escuro.webp) |
| Sistema e permissões, Sempre | ![](configuracoes/prints/settings-system-creme-claro.webp) | ![](configuracoes/prints/settings-system-battery-ok-mare-escuro.webp) |
| Com o app aberto / Parada | ![](configuracoes/prints/settings-system-app-open-creme-claro.webp) | ![](configuracoes/prints/settings-system-stopped-mare-escuro.webp) |
| Aparência / Sobre | ![](configuracoes/prints/settings-about-creme-claro.webp) | ![](configuracoes/prints/settings-appearance-mare-escuro.webp) |
| Seletor: Conexão / busca | ![](configuracoes/prints/settings-picker-chat-creme-claro.webp) | ![](configuracoes/prints/settings-picker-search-mare-escuro.webp) |
| Seletor: voz / transcrição sem tipo | ![](configuracoes/prints/settings-picker-tts-creme-claro.webp) | ![](configuracoes/prints/settings-picker-stt-mare-escuro.webp) |
| Seletor: carregando / vazio / erro | ![](configuracoes/prints/settings-picker-loading-creme-claro.webp) ![](configuracoes/prints/settings-picker-empty-creme-claro.webp) | ![](configuracoes/prints/settings-picker-error-mare-escuro.webp) |
| Celular deitado (lista e detalhe, altura compacta) | ![](configuracoes/prints/paisagem-agente-creme-claro.webp) | ![](configuracoes/prints/paisagem-voz-erro-mare-escuro.webp) |
| Tablet 1280×800 (lista e detalhe) | ![](configuracoes/prints/tablet-agente-creme-claro.webp) | ![](configuracoes/prints/tablet-sistema-mare-escuro.webp) |
| App real: Conexão com o teclado / principal sem controles de escuta | ![](configuracoes/prints/app-conexao-teclado-creme-claro.webp) | ![](configuracoes/prints/principal-ouvindo-mare-escuro.webp) |
