# Lume v2 — especificação (rodadas 2 e 3)

**Status:** aprovada pelo usuário em 22/12/2026 (inclui o feedback da rodada 3: erros claros e adultos, sem interjeições informais e carinha do Lume presente em todos os estados) e implementada no app — ver [README](README.md) e [ADR 0009](../../decisions/0009-design-lume-v2.md). Esta cópia versionada substitui a proposta local `docs/design-proposals/04-lume-v2/` (fora do repositório).

## Arquivos desta versão

| Arquivo | Conteúdo |
|---|---|
| [`lume-v2.html`](lume-v2.html) | Mockup completo interativo: 9 estados da principal, 4 temas × claro/escuro, Configurações com seletor de tema/aparência, 5 estados do painel, fluxo/gestos e tabela de movimento |
| [`design-system.html`](design-system.html) | Design System visual: paletas dos 4 temas, orbe, tipografia, espaçamento, raios, elevação, movimento, ícones e componentes/estados |
| [`design-system.md`](design-system.md) | Especificação formal do Design System (tokens, tabelas de cores, Compose, componentes) |
| [`lume-v2-especificacao.md`](lume-v2-especificacao.md) | Este documento (mudanças, temas, painel, gestos, decisões) |
| [`mockups/*.webp`](mockups/) | 24 prévias 720×1600 (2×) dos mockups aprovados (as do painel/gestos ficam no HTML) |
| [`previews/`](previews/) | Prints das `@Preview`/catálogo do app implementado (gerados no emulador) |

## 1. O que mudou em relação à Lume v1

1. **Design System formalizado.** Tokens de cor (4 temas × claro/escuro), tipografia, espaçamento, raios, elevação/superfície, movimento, ícones e componentes/estados descritos em `design-system.md` + página visual `design-system.html`, com nomes prontos para virar `LumeColors`, `LumeTypography`, `LumeSpacing`, `LumeMotion` e `LumeTheme` em Compose.
2. **Temas selecionáveis + modo de aparência.** Nova seção **Aparência** no topo de Configurações: modo **Seguir o sistema / Claro / Escuro** (controle segmentado) e **4 temas** (Creme, Maré, Lavanda, Floresta) em cartões com prévia clara/escura, selo de seleção e prévia no tema atual. Aplica na hora e fica salvo (sem botão “Salvar” para aparência).
3. **Orbe e superfícies usam tokens do tema.** Antes as cores do orbe/chips eram fixas da paleta Creme; agora cada tema define também os gradientes do orbe por estado (`orb-*`), garantindo contraste do rosto/ondas nos dois modos.
4. **Painel do assistente simplificado e com gestos.**
   - Removidos os botões **Cancelar** e **Falar de novo** (e o antigo trio de ações).
   - Ficam **somente dois botões**: **Abrir** (primário) e **Fechar** (variante `mute`).
   - **Tocar fora** no scrim fecha e cancela/para a fala.
   - **Arrastar para cima** abre o app com transição definida (folha acompanha o dedo; solta e abre; senão volta com mola).
   - Estados do painel atualizados: **Escutando, Transcrevendo, Pensando (streaming), Falando, Erro**.
   - Erro não tem “tentar de novo” no painel: mostra mensagem curta e mantém só Abrir/Fechar; para tentar de novo, fecha e chama de novo pela wake word/botão de assistente.
5. **Botões do painel com semântica nova:** “Fechar” na variante mute substitui tanto o antigo Cancelar quanto o fechar; “Abrir” é a ação principal única. O arraste é atalho equivalente a “Abrir”.
6. **Acessibilidade e consistência:** todos os 8 pares tema/modo verificados ≥ 4,5:1; alvos de toque 44–52 dp (48 dp no painel e ícones); ícones acompanhados de texto/estado; `contentDescription` e ação de acessibilidade equivalentes ao swipe.
7. **Documentação e galeria atualizadas:** a galeria principal passa a destacar Lume v2 e mantém Silêncio, Estação e Lume v1 como histórico/arquivo.
8. **Rodada 3 — erros claros e adultos.** Toda interjeição informal e linguagem fofa saiu de erros e permissões (telas, painel, docs e prévias). Copy padrão adotada nos mockups = **Variante A (clara e direta)**: “Escuta indisponível”, “Não foi possível carregar os modelos de voz”, “Não consegui falar com o assistente”, “Permissão de microfone necessária” — com instrução útil e CTA objetivo (“Tentar novamente”, “Abrir ajustes”). Variantes B e C propostas na seção 2b.
9. **Rodada 3 — carinha do Lume em todos os estados.** O rosto deixou de sumir em captura, transcrição, pensamento e fala: agora todos os 9 estados da principal, o painel (5 estados) e a galeria de temas têm carinha, variando olhos/sobrancelhas/boca/orelhas com animação sutil por fase e fallback estático em “remover animações”. Em “pensando” e “falando”, a tela principal ganhou um orbe compacto de 96 dp com a carinha acima do selo de estado. Detalhes e contrapontos nas seções 2c e em `design-system.md`.

## 2. Temas e modo de aparência

### Temas propostos (dentro da linguagem Lume)

| Tema | Personalidade | Primária | Secundária | Terciária | Claro / Escuro |
|---|---|---|---|---|---|
| **Creme** (padrão) | Acolhedor, quente, o Lume original | Terracota | Ameixa | Mel/âmbar | Creme `#FBF3EA` / Cacau `#1B1411` |
| **Maré** | Fresco, luminoso, costeiro | Verde-água | Coral | Areia/âmbar | Espuma `#F1F7F6` / Mar profundo `#0E1A1D` |
| **Lavanda** | Suave, noturno, delicado | Ameixa-violeta | Rosa | Mel | Lilás-creme `#F8F2FA` / Ameixa escura `#17111D` |
| **Floresta** | Natural, terroso, calmo | Verde-musgo | Ameixa selvagem | Argila | Musgo-claro `#F3F6EE` / Musgo escuro `#11170F` |

- Tokens completos (fundo, superfícies, tinta, texto secundário, linhas, primária/secundária/terciária + soft/on-soft, sucesso, aviso, erro, scrim, glows e 12 cores de orbe) em `design-system.md` e `design-system.html`.
- **Modo de aparência:** `Sistema` (segue o claro/escuro do Android, padrão), `Claro`, `Escuro`. Independente do tema: ex.: Maré + Escuro, Creme + Sistema, Lavanda + Claro.
- **Onde fica:** Configurações → seção **Aparência** (topo): cartão “Modo de aparência” com segmented + cartão “Escolha um tema” com grade 2×2 + nota “As mudanças valem na hora e ficam salvas” + cartão “Prévia”.
- **Telas de exemplo:** `v2-settings-appearance-creme-light.webp` (Sistema + Creme), `v2-settings-appearance-mare-dark.webp` (Escuro + Maré); telas principais nos 8 temas/modos (`v2-theme-*.webp`); estados extras em outros temas (`v2-xtra-*.webp`); painel em Maré escuro (`v2-panel-escuta-mare-dark.webp`).
- **Persistência sugerida:** DataStore existente, chaves `theme_id` (`creme|mare|lavanda|floresta`) e `appearance_mode` (`system|light|dark`), padrão `creme` + `system`; `AssistActivity` lê o mesmo tema/modo.
- **Padrão em caso de dúvida:** Creme + Sistema.

### Contraste AA verificado (WCAG 2.x, texto normal ≥ 4,5:1)

| Tema | Modo | ink/bg | muted/bg | muted/surface | muted/surface2 | onPrimary/primary | onPrimarySoft/primarySoft | onSecondarySoft/secondarySoft | onSuccessSoft/successSoft | onWarningSoft/warningSoft | onErrorSoft/errorSoft |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Creme | claro | 12.46 | 5.27 | 5.62 | 4.71 | 4.83 | 7.51 | 8.96 | 7.14 | 7.56 | 7.85 |
| Creme | escuro | 15.95 | 7.84 | 7.10 | 6.28 | 9.83 | 9.31 | 8.98 | 9.05 | 10.07 | 9.16 |
| Maré | claro | 12.50 | 5.45 | 5.82 | 4.87 | 5.47 | 8.19 | 7.08 | 7.35 | 7.36 | 8.39 |
| Maré | escuro | 15.82 | 8.19 | 7.21 | 6.10 | 9.87 | 9.76 | 9.79 | 9.45 | 10.14 | 9.15 |
| Lavanda | claro | 13.43 | 6.20 | 6.66 | 5.41 | 6.64 | 9.44 | 7.20 | 7.01 | 7.34 | 8.16 |
| Lavanda | escuro | 16.42 | 8.50 | 7.71 | 6.76 | 8.41 | 9.88 | 9.66 | 9.70 | 10.34 | 9.48 |
| Floresta | claro | 12.73 | 5.32 | 5.68 | 4.81 | 6.15 | 8.26 | 9.05 | 7.25 | 7.44 | 8.16 |
| Floresta | escuro | 16.34 | 9.00 | 8.01 | 6.84 | 8.70 | 9.47 | 9.43 | 9.61 | 10.21 | 9.27 |

Todos os pares acima passam; o menor valor é **4,71** (Creme claro, `muted` sobre `surface2`). Também foram checados `on-tertiary-soft/tertiary-soft` nos 8 pares (todos ≥ 4,5:1). O orbe e os glows são decorativos; o estado sempre aparece em texto/selo com contraste AA.

## 2b. Copy de erro — variantes para o usuário escolher

Regra para todas: **sem interjeições informais, exclamação, emoji, diminutivo ou linguagem fofa** em erros e permissões. Formato: título curto e claro → instrução útil → ação objetiva. A carinha pode ficar abatida/séria, mas o texto é adulto. **Os mockups e prévias usam a Variante A**; as demais ficam como opção de copy.

| Situação | Variante A — Clara e direta (**padrão nos mockups**) | Variante B — Curta/minimal | Variante C — Mais técnica/objetiva |
|---|---|---|---|
| Falha ao carregar modelos (tela principal) | Título **“Escuta indisponível”**; cartão **“Não foi possível carregar os modelos de voz”** + “Verifique a conexão com a internet e tente novamente.”; CTA **“Tentar novamente”** | “Não foi possível iniciar a escuta” + “Confira a internet e tente novamente.”; CTA “Tentar novamente” | “Erro ao carregar modelos de voz (KWS/VAD/STT)” + “Verifique conexão e armazenamento e tente novamente.”; CTA “Tentar novamente” |
| Falha de LLM/rede no painel | Selo **“Não consegui responder”**; sub “A resposta não foi concluída.”; cartão **“Não consegui falar com o assistente”** + “Verifique a conexão ou as configurações no app. Feche e chame novamente para tentar.” | Selo “Sem resposta”; cartão “Não consegui responder agora.” + “Confira a conexão e tente de novo pelo botão de assistente.” | Selo “Falha na resposta”; cartão “Falha ao obter resposta do assistente” + “Verifique a conexão ou a configuração do LLM em Configurações.” |
| Falha de áudio/STT (quando ocorrer) | **“Não deu para entender o áudio”** + “Tente novamente em um lugar mais silencioso ou fale mais perto do microfone.” | “Não entendi o áudio.” + “Tente de novo mais perto do microfone.” | “Falha no reconhecimento de fala” + “Áudio não reconhecido. Repita em ambiente mais silencioso.” |
| Microfone negado | Chip **“Microfone bloqueado”**; título **“Permissão de microfone necessária”** + “O assistente precisa do microfone para ouvir. Você ainda pode digitar ou abrir os ajustes do app.”; ação “Abrir ajustes” | Chip “Microfone bloqueado”; título “Permissão necessária” + “Abra os ajustes do app ou digite sua mensagem.” | “Acesso ao microfone negado (RECORD_AUDIO)” + “Conceda a permissão em Ajustes do app ou digite a mensagem.” |
| Erro de TTS (aviso não bloqueante) | “Não consegui reproduzir a fala” + “A resposta continua disponível na tela.” | “Falha na fala.” + “Leia a resposta na tela.” | “Falha na síntese de voz (TTS)” + “Resposta exibida em texto.” |

Recomendação: **Variante A** (equilíbrio entre clareza, tom adulto e tamanho curto em 360 dp). A variante C é mais útil se o usuário quiser linguagem de diagnóstico; a B é a mais enxuta, porém menos explicativa.

## 2c. Carinha do Lume em todos os estados — proposta e contraponto

O feedback foi atendido: a carinha **nunca some**. Em cada estado mudam olhos, sobrancelhas, boca, orelhas (duas saliências arredondadas atrás do blob, visíveis só em escuta/captura), cor e selo. As ondas e pontinhos que antes substituíam o rosto agora fazem parte da expressão (boca em barras / pontinhos acima dos olhos).

| Estado | Expressão | Movimento sutil (só na fase ativa) | Fallback estático (“remover animações”) |
|---|---|---|---|
| Desligado | olhos fechados + sorriso | nenhum | igual |
| Baixando | olhos fechados + sorriso; anel de progresso real | nenhum (só progresso real) | igual |
| Ouvindo “Hey Jarvis” | olhos abertos + sorriso + orelhas atentas | piscada 1×/4,8 s; orelhas inclinam levemente no mesmo ciclo | olhos abertos + orelhas paradas |
| Ouvindo você (captura) | olhos atentos + boca em 5 barras + orelhas | boca 0,9 s (4–11 dp), orelhas 3,4 s | olhos atentos + barras na altura base |
| Transcrevendo | olhar para cima + 3 pontinhos + sorriso pequeno | pontinhos 1,3 s (3 dp) | olhar para cima + pontinhos fixos |
| Pensando (streaming) | mesma de transcrição; na tela principal vira orbe compacto de 96 dp acima do selo | pontinhos 1,3 s | igual estático |
| Falando | olhos abertos + boca em 5 barras | boca 0,8 s | olhos abertos + barras na altura base |
| Erro | sobrancelhas inclinadas + olhos abertos + boca franzida + selo de alerta | nenhum | igual |
| Sem permissão | olhos abertos + boca reta + selo de microfone cortado | nenhum | igual |
| Painel (todos os 5 estados) | a mesma expressão do estado, em orbe de 48 dp (escala ~0,72) | só as animações da fase ativa (escuta/fala/pensamento) | expressão estática equivalente |

**Contraponto (distração e bateria):** animar a carinha continuamente em um assistente sempre-ouvindo pode (1) distrair em uso prolongado, (2) competir com a leitura do texto de estado e (3) gerar repaint/CPU desnecessários com a tela ligada. Por outro lado, a carinha estática em todos os estados já comunica fase e dá personalidade; o movimento é um extra. **Equilíbrio proposto (e aplicado nos mockups):**
- a identidade do estado **não depende do movimento**: cor + selo + formato dos olhos/boca mudam mesmo com animação desligada;
- animações só nas fases ativas, com amplitude baixa e períodos longos quando possível (piscada/orelhas 4,8 s; boca 0,8–0,9 s; pontinhos 1,3 s);
- estados passivos (desligado, baixando, erro, sem permissão) **100% estáticos**;
- removidos por padrão os loops que existiam antes (pulsos de anéis e morph contínuo do blob): anéis agora são contorno estático e o blob tem forma fixa;
- animações devem pausar quando a tela/painel não está em primeiro plano e com escala de animação 0 do Android;
- opção futura: preferência “Animações do Lume” (completa / reduzida / desligada) se o usuário quiser controle extra; padrão recomendado = o equilíbrio acima.

**Recomendação:** aprovar a carinha em todos os estados com o movimento comedido acima. Se a preocupação com bateria/distração pesar mais, usar apenas transição de expressão ao mudar de fase (fade/spring de ~180–220 ms) e manter os loops desligados — a leitura continua clara.

> As prévias WebP (e o modo `?shot=...` do mockup) congelam as animações no **estado estático equivalente** para captura determinística; no HTML interativo sem `?shot` as animações sutis rodam (e são desligadas por `prefers-reduced-motion`).

## 3. Painel do assistente — comportamento, estados e gestos

O painel aparece ao ser chamado pela **wake word** ou pelo **botão/gesto de assistente**, sobre a tela bloqueada ou sobre outro app. Continua mostrando **somente a troca da invocação atual** (privacidade sobre a tela bloqueada preservada).

### Ações (sempre só duas)

| Ação | Aparência | Efeito |
|---|---|---|
| **Abrir** | Primário (preenchido `primary`/`on-primary`, 48 dp, flex maior) | Encerra a invocação, cancela o turno e **interrompe a fala/TTS**, fecha o painel e abre o app na tela principal. Se a tela estiver bloqueada, pede desbloqueio (fluxo atual de `KeyguardManager.requestDismissKeyguard`). Equivale ao swipe up. |
| **Fechar** | Variante **mute** (texto `muted`, sem preenchimento/borda, 48 dp) | Cancela o turno, **interrompe a fala/TTS** e fecha o painel. Substitui os antigos “Cancelar” e “Fechar”. |
| **Tocar fora** (scrim) | Área fora da folha | Mesmo efeito de Fechar: cancela/para a fala e fecha. |
| **Arrastar para cima** | Gestos na folha (handle/cabeçalho ou área não rolável) | Puxa a folha para cima acompanhando o dedo; passando do limite, solta e abre o app com animação; abaixo do limite, volta com mola. |

- `Falar de novo` foi **removido**: para tentar de novo, o usuário fecha e invoca de novo pela wake word/botão de assistente (ou abre o app).
- Em erro não há botão de retry: a mensagem orienta abrir o app ou fechar e chamar de novo.
- Botão físico Voltar/Home e apagar a tela mantêm o comportamento atual (sair do painel encerra a invocação; tela apagada durante resposta deixa a fala terminar).

### Estados do painel

| Estado | `data-st` | Selo / subtítulo | Conteúdo | Ações |
|---|---|---|---|---|
| **Escutando** | `capture` | “Escutando…” / “Pode falar — eu envio quando você terminar.” | Carinha 48 dp com olhos atentos, boca em ondas e orelhas + nota de privacidade “Sua fala fica só neste aparelho até virar texto.” | Abrir · Fechar · toque fora · swipe up |
| **Transcrevendo** | `transcribe` | “Transcrevendo…” / “Só um instante — o texto aparece já já.” | Carinha 48 dp com olhar para cima + 3 pontinhos + nota “Tudo acontece aqui no aparelho.” | idem |
| **Pensando** | `think` | “Pensando…” / “A resposta aparece aqui conforme chega.” | Carinha 48 dp com olhar para cima + pontinhos; bolha do usuário + bolha do Lume em streaming com pontinhos e “recebendo…” | idem |
| **Falando** | `speak` | “Falando…” / “Volto a te ouvir quando eu terminar.” | Carinha 48 dp com olhos abertos + boca em barras (animada); troca completa (pergunta + resposta) + nota “Fechar ou tocar fora interrompe a fala e fecha o painel.” | idem (Fechar/toque fora interrompem o TTS) |
| **Erro** | `error` | “Não consegui responder” / “A resposta não foi concluída.” | Carinha 48 dp abatida (sobrancelhas, boca franzida) + cartão de erro: “Não consegui falar com o assistente. Verifique a conexão ou as configurações no app. Feche e chame novamente para tentar.” | Abrir (para revisar) · Fechar · toque fora |

Cores dos estados vêm dos tokens do tema ativo (ver `design-system.md`, seção 4). O painel nos mockups aparece em Creme claro/escuro e há uma amostra em Maré escuro para provar a herança do tema.

### Gestos e animação do swipe up

1. **Início do arraste:** só em área de arraste (handle de 48 dp + cabeçalho/topo da folha ou qualquer área não rolável). A lista de mensagens continua com scroll normal; não interceptar o scroll.
2. **Durante o arraste:** a folha segue o dedo em Y; `progresso = clamp(-dy / 220 dp, 0, 1)`. Escala da folha `1 → 0,96`; scrim de `38% → 24%` de opacidade. Dica muda para “Solte para abrir o app” (ícone de seta para cima).
3. **Limite para abrir:** distância ≥ **96 dp** **ou** velocidade de fling para cima ≥ **600 dp/s**.
4. **Soltar antes do limite:** volta para a posição de repouso em **180 ms** com mola sem quique (`Spring.DampingRatioNoBouncy`, stiffness `MediumLow`), scrim e escala retornam.
5. **Confirmar (soltar além do limite):**
   - 0–220 ms: folha continua subindo (+120 dp), encolhe para 0,94 e some em fade (`EmphasizedDecelerateEasing`); scrim some em 160 ms.
   - A invocação é encerrada, o TTS/turno é cancelado e o app abre (MainActivity). Se bloqueado, o desbloqueio do sistema ocorre antes de mostrar o app.
   - Entrada do app: `fadeIn` 200 ms com atraso de 40 ms + `slideInVertically` de +24 dp para 0 em 240 ms (`EmphasizedDecelerateEasing`).
6. **Fechar (botão Fechar, toque fora, Voltar/Home):** folha desce +28 dp e some em 160 ms (`FastOutLinearIn`); scrim some em 140 ms; cancelamento/parada de TTS ocorre no início da animação.
7. **Reduzir animações:** se a escala de animação do Android estiver em 0, o arraste continua acompanhando o dedo, mas a confirmação e a abertura usam fade curto (≤ 100 ms); pulsos/ondas ficam estáticos.
8. **Acessibilidade:** o gesto é um atalho; o botão “Abrir” faz exatamente o mesmo. Adicionar ação de acessibilidade “Abrir” e rótulos claros nos botões do painel.

### Mapeamento em Compose (quando implementar)

- `AssistActivity`/`AssistPanel`: `Box` com scrim clicável (toque sem ripple ou `pointerInput` de toque) + `Surface` da folha com `Modifier.pointerInput` (`detectVerticalDragGestures`) e `graphicsLayer { translationY; scaleX; scaleY; alpha }`; `Animatable` para snap/commit/close; `KeyguardManager` e `onStop` atuais preservados.
- `AssistantViewModel`: expor ações `closePanelAndCancel()` (Fechar/toque fora) e `openAppFromPanel()` (Abrir/swipe) ou reutilizar `cancelTurn` + `endInvocation`; `Abrir` deve cancelar/parar TTS antes de abrir o app. Nenhuma mudança no pipeline de voz/LLM.
- Tema: `AssistActivity` deve envolver o conteúdo com o mesmo `LumeTheme` lido do DataStore (em vez do `AndroidAssistantTheme` antigo), para o painel herdar tema e modo de aparência.

## 4. Tela principal e Configurações

- **Principal:** os 9 estados de Lume v1 foram mantidos com o novo sistema de tokens e agora com carinha em todos eles (inclusive um orbe compacto de 96 dp em “pensando” e “falando”); o erro da principal tem um único CTA “Tentar novamente” e copy adulta (Variante A) — “Escuta indisponível” + “Não foi possível carregar os modelos de voz” + instrução. A permissão negada usa “Permissão de microfone necessária” no lugar de linguagem fofa. Nada de nova função.
- **Configurações:** nova seção Aparência no topo (descrita acima); “Voz e sistema” e “Conexão LLM” mantêm campos, validações, “Remover chave salva”, passos Samsung, salvar/testar e feedback, agora com tokens do tema.
- **Preferências:** tema e modo de aparência aplicam imediatamente e persistem; “Salvar”/“Salvar configurações” continuam cuidando dos campos de conexão/voz (não é necessário salvar aparência).
- **Erros e permissões (rodada 3):** toda interjeição informal e linguagem fofa foram removidas de telas, painel, mockups e docs; cópia padrão = Variante A (seção 2b), com CTA “Tentar novamente” / “Abrir ajustes” e instrução útil. O painel de erro permanece com só Abrir/Fechar.
- **Carinha em todos os estados (rodada 3):** expressão/olhar/boca/orelhas em todos os estados, animação sutil só nas fases ativas e fallback estático equivalente; sem pulsos de anéis nem morph contínuo por padrão (seção 2c).

## 5. Pontos para o usuário decidir antes de implementar

1. **Temas:** aprovar os 4 (Creme, Maré, Lavanda, Floresta) e os nomes, ou enxugar/trocar algum? Qual deve ser o padrão (sugestão: Creme)?
2. **Modo padrão:** “Seguir o sistema” ou fixar claro/escuro de início?
3. **Aplicação imediata:** tema/modo aplicam na hora sem “Salvar” (como no mockup)? Aparência entra no topo de Configurações?
4. **Fonte:** empacotar Nunito (arredondada, fiel aos mockups) ou usar a fonte do sistema (Roboto) nesta primeira versão?
5. **Painel — “Abrir”:** confirmar que Abrir (e o swipe) encerra a invocação, interrompe a fala e abre o app (pedindo desbloqueio se necessário)?
6. **Painel — erro:** confirmar que não há “tentar de novo” no painel; tentar de novo é fechar e chamar de novo (e “Abrir” leva ao app para revisar configurações).
7. **Gestos:** confirmar limites (96 dp / 600 dp/s), área de arraste (handle/cabeçalho) e que tocar fora = Fechar.
8. **Copy de erro (rodada 3):** escolher a variante — **A (clara/direta, usada nos mockups)**, B (curta/minimal) ou C (mais técnica) — e confirmar remoção total de interjeições informais/linguagem fofa.
9. **Carinha e movimento (rodada 3):** aprovar a carinha em todos os estados com o equilíbrio proposto (loops sutis só nas fases ativas, estáticos nos passivos, sem pulsos/morph contínuos, fallback estático) ou preferir carinha 100% estática / uma preferência “Animações do Lume” (completa/reduzida/desligada)?
10. **Ícones:** aprovar os ~19 ícones vetoriais locais (sem `material-icons-extended`).
11. **Escopo:** confirmar que é só UI/UX + preferências locais de tema/aparência, sem alterar pipeline de voz/LLM; autorizar a implementação depois.

## 6. Índice de prévias (`mockups/`; painel e gestos só no HTML)

- Principais: `v2-idle`, `v2-download`, `v2-listen`, `v2-capture`, `v2-transcribe`, `v2-think`, `v2-speak`, `v2-error`, `v2-denied`
- Temas: `v2-theme-{creme,mare,lavanda,floresta}-{light,dark}` (+ extras `v2-xtra-*`)
- Configurações: `v2-settings-appearance-creme-light`, `v2-settings-appearance-mare-dark`, `v2-settings-system-creme-light`, `v2-settings-system-mare-dark`, `v2-settings-connection-creme-light`
- Painel: `v2-panel-escuta`, `v2-panel-escuta-mare-dark`, `v2-panel-transcrevendo`, `v2-panel-pensando`, `v2-panel-falando`, `v2-panel-erro`
- Gestos/fluxo: `v2-gesture-rest`, `v2-gesture-drag`, `v2-gesture-open`
