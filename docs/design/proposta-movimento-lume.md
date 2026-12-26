# Proposta de movimento do Lume — opção A APROVADA pelo usuário e implementada (PR #74)

> **Registro histórico da proposta (as opções B e C não foram adotadas).** Escolha do usuário: "Okay, vamos com equilibrada A". Texto original: Resposta ao feedback do usuário na [issue #82](https://github.com/tiheat/lume-android-assistant/issues/82): o anel externo do PR #74 (`a37d37a`) está sutil demais e o corpo irregular do Lume deve ter movimento orgânico. Não altera ADRs aprovados.

Protótipo interativo (canvas, geometria/cores reais do `LumeOrb`): [`lume-v2/previews/proposta-movimento/proposta-movimento.html`](lume-v2/previews/proposta-movimento/proposta-movimento.html). Quadros: `proposta-movimento/grid-*.webp` (t=0 e t=3,1 s) e `strip-*.webp` (6 instantes).

## Opções (valores no 100% de intensidade)

| | Antes (#74) | **A · Equilibrada ★** | B · Contida | C · Expressiva |
| --- | --- | --- | --- | --- |
| Anel externo | alpha 0,18→0,12; raio −2,5%; 8,6 s | alpha 0,18→**0,50**; raio −3%; 6,2 s; **arco de brilho de 100° girando (16 s)**, pico 0,62 | alpha 0,18→0,36; raio −2%; 7 s; sem arco | alpha 0,18→**0,62**; raio −4,5%; 5,6 s; **2 arcos** (80°/12 s e 70°/−18 s) + **eco**: anel que nasce no interno e some no externo a cada 5,6 s |
| Anel interno | alpha 0,42→0,27; raio +3,5%; 6,8 s | alpha 0,42→0,62; raio +3%; 7,4 s; defasado meio ciclo | alpha 0,42→0,54; +2%; 8 s | alpha 0,42→0,72; +4%; 6,6 s; contorno ondula (3 lobos, ±1,2%) |
| Respiração corpo/halo | +2,5% / halo +12% | +3% / +16% (5,2 s) | +2% / +12% (5,6 s) | +4% / +22% (5,2 s) |
| Forma do corpo | fixa | ondas viajando: k=2 ±2,2% (9 s), k=3 ±1,6% (−13 s) + **giro** da forma 40 s | k=2 ±1,2% (12 s), k=3 ±0,9% (−17 s), sem giro | k=2 ±3,2% (7 s), k=3 ±2,4% (−10 s), k=4 ±1% (14 s) + giro 22 s |
| Percepção estimada | anel ~imperceptível | anel claro (arco girando); corpo percebido só olhando 5–10 s | anel perceptível ao olhar; corpo quase só "vivo" | anel e corpo evidentes de relance |

Cor única, olhos/boca/orelhas por fase e silhueta reconhecível ficam iguais em todas (a carinha não gira nem ondula; só o corpo).

## Recomendação: **A**
O arco de brilho girando é o que faz o anel externo ser lido como movimento (variação de alpha/raio sozinha, como no #74, é o que "parece estático"); a deformação harmônica baixa (≤ 2,2%) com giro lento dá o orgânico sem mudar a silhueta. C é a mais "viva" mas aumenta distração/consumo; B é o mínimo seguro. Há também o slider de intensidade no protótipo (0,3×–1,8×) para calibrar.

## Como seria implementado (se aprovada)
- **Tokens (`LumeMotion`):** por elemento período, amplitude e defasagem — `ringOuterMs/Alpha/Radius`, `ringInnerMs/…`, `ringArcSpanDeg/ArcMs/ArcPeak`, `ringEchoMs` (só C), `bodyWaveK2/K3(Amp, Ms)`, `bodySpinMs`; os atuais `orbBreath*`/`ring*` são ajustados. Nada fora de `ui/designsystem`.
- **Desenho (sem recomposição):** continua um `rememberInfiniteTransition` (3–4 `animateFloat` 0..1 reverse, mais 1–2 lineares 0..1 `Restart` para o giro/arco, lidos dentro do `Canvas`). O contorno do corpo vira `Path` de ~160 pontos (os 4 arcos atuais amostrados) recalculado por frame com `r·(1+Σ aₖ cos(kθ−ωₖt+φₖ))` e rotação; reutilizar o `Path` (`rewind()`) para não alocar. Arcos do anel: `drawArc` com `Brush.sweepGradient` rotacionado (`rotate`), sem laço de segmentos.
- **Fallback/pausas:** `rememberAmbientMotionEnabled()` (RESUMED e sem "remover animações") → forma/anéis idênticos ao estático original; `DOWNLOAD` sem animação (anel de progresso real). Fora da tela não há transição ativa.
- **Custo:** um path de ~160 pontos + 4–6 chamadas de desenho por frame, só com a tela/painel visível. Bateria no A32 `verificar` após implementar.

## Perguntas para o usuário (respondidas: opção A)
1. Qual opção (A/B/C) ou ajuste de intensidade? O anel externo agora está claro o bastante (arco girando)?
2. O giro/ondulação do corpo está orgânico demais, de menos, ou prefere sem o giro (só ondulação)?
3. Quer a opção de preferência "Animações do Lume" (completa/reduzida/desligada) no futuro?
