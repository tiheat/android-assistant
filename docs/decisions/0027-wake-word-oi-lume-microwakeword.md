# ADR 0027 — Wake word "oi, lume" com microWakeWord (modelo próprio, Apache-2.0)

- **Status:** em andamento — **v3 integrado no app como a única wake word, experimental**
  (issue [#90](https://github.com/tiheat/lume-android-assistant/issues/90), seção
  [Integração no app](#integração-no-app-issue-90)); o "Hey Jarvis"/openWakeWord e o KWS sherpa
  foram removidos ([ADR 0004](0004-wake-word.md) substituído). Etapa 1 (viabilidade + candidato) e
  coleta guiada no A32 concluídas (tabelas no [PR #96](https://github.com/tiheat/lume-android-assistant/pull/96); v3 ~45% de recall a 0,5 na voz real, falsos aceites em frases
  parecidas com "lume"); retreino **v5** na issue [#91](https://github.com/tiheat/lume-android-assistant/issues/91):
  fine-tune do v3 com hard negatives TTS/minerados, mídia privada (Jellyfin/Dispatcharr) e voz real; recall
  real held-out **100%** (40/40; 20/20 nos clipes do gravador), mas frases parecidas ainda 20 disparos/2 min
  (v3: 22), FA/h pior em ruído/música (12,4 vs 2,5) e filmes/séries (22,5 vs 5,0) e recall sintético 65%
  (v3: 83%): **v5 não pronto, próximo v6**, v3 segue embarcado. Validação do app com o motor novo no A32: `verificar`.
- **Registrado em:** 26/12/2026
- **Relacionado:** [ADR 0004](0004-wake-word.md) (motor anterior, substituído),
  [ADR 0012](0012-modelos-e-binarios.md) (modelos fora do git), [ADR 0015](0015-licencas-e-atribuicoes.md)
  (licenças)
- **Evidências:** [tools/wakeword/](../../tools/wakeword/README.md) (pipeline),
  [tools/wakeword/DATA_SOURCES.md](../../tools/wakeword/DATA_SOURCES.md) (fontes e licenças);
  métricas em `$WW_DATA/eval_results/*.json` (fora do git, máquina do spike).

## Contexto

O usuário escolheu trocar "Hey Jarvis" por **"oi, lume"** usando a opção B: microWakeWord
(código Apache-2.0) com **modelo próprio**, em vez de openWakeWord (modelos pré-treinados CC BY-NC-SA)
ou Porcupine (AccessKey). Esta etapa verifica se dá para treinar no Mac, monta um dataset pt-BR
reproduzível e mede um modelo candidato contra o baseline.

## Viabilidade (pesquisado em 26/12/2026)

- **microWakeWord** `kahrendt/microWakeWord` `4665173` (jul/2026), Apache-2.0, "early release"
  (o próprio README avisa que treinar um modelo bom exige muita experimentação). Treino em
  TensorFlow ≥ 2.18 (não streaming), conversão para **TFLite streaming com estado interno** e
  quantização int8 (`ai-edge-litert` 2.5.0). Arquitetura MixedNet (MixConv), ~26 mil parâmetros.
- **Entrada:** 16 kHz mono → *micro_frontend* do TFLite Micro (janela 30 ms, passo 10 ms, 40 canais,
  PCAN + redução de ruído; `pymicro-features` 2.0.2 em Python). O modelo recebe 3 fatias
  (`[1,3,40]` int8) a cada **30 ms** e devolve uma probabilidade uint8; o ESPHome usa a média das
  últimas 5 inferências e um limiar (0,97 no `hey_jarvis` oficial).
- **Tamanho:** 61 KB (int8) / 67 KB (float). O `hey_jarvis` oficial tem 52 KB.
- **Hardware:** treina **na CPU do Mac** (M3 Pro, 18 GB): ~1.000 passos/min; 30 mil passos em ~25 min.
  TTS Kokoro no MPS. **Sem Colab/GPU paga.**
- **Dados oficiais:** as features negativas pré-geradas do autor (HF `kahrendt/microwakeword`) são
  **CC BY-NC 4.0**, e o notebook usa AudioSet/FMA (licenças mistas) — um modelo treinado com elas
  seria não comercial, que é justamente o que a opção B quer evitar. **Descartadas**; o pipeline usa
  só fontes CC0/CC BY/Apache (ver `DATA_SOURCES.md`).

## Dataset (reproduzível, `tools/wakeword/`)

- **Positivos (treino/val):** 40 mil clipes TTS de "oi, lume" e variações ("oi lume", "ôi, lume",
  "oi, lumi", "oii, lume"…): Piper pt_BR (4 vozes) + pt_PT (1), Piper multi-locutor fonemizado em
  pt-BR (LibriTTS-R 904 e VCTK 109 locutores), Kokoro-82M com mistura de estilos (pseudo-locutores) e
  variações fonéticas; 14 mil deles montados por partes ("oi" + pausa de 30–600 ms + "lume").
  Augment: RIR, ruído/música/fala de fundo (SNR −5…10 dB), EQ, pitch, ganho.
- **Negativos:** 12,5 mil frases adversariais TTS ("oi, tudo bem", "oi, Luma", "volume", "oi, Lula"…);
  ~73 h de fala (MLS-pt, FLEURS-pt, MUSAN speech) e ~38 h de ruído/música (MUSAN).
- **Teste (separado):** vozes pt_BR do `say` do macOS (9 vozes, motor nunca visto no treino; só
  avaliação): 1.000 positivos, 961 adversariais, 300 "Hey Jarvis"; 7,0 h de fala pt (MLS-pt test +
  FLEURS-pt test, locutores disjuntos) e 5,3 h de ruído/música (MUSAN, partição de teste).
- **Nenhum dado do usuário.** Áudio real dele só na etapa de validação, com consentimento, fora do git.

## Resultados (mesmo protocolo para todos, `evaluate.py`)

Recall = clipe positivo do `say` detectado (limpo; "ruído" = MUSAN a 0–10 dB SNR). FA/h = falsos
aceites por hora com refratário de 1,5 s. Baselines dizendo "Hey Jarvis" com as mesmas vozes `say`
pt_BR (o mais próximo de comparar com a voz real do ADR 0004 sem gravar o usuário).

| Detector | Limiar | Recall limpo | Recall ruído | FA/h fala pt | FA/h ruído/música |
| --- | --- | --- | --- | --- | --- |
| openWakeWord `hey_jarvis` (app hoje) | 0,5 | **89%** | **68%** | **0,14** | 0,19 |
| microWakeWord `hey_jarvis` oficial | 0,9 | 60% | 48% | 0 | 0 |
| "oi lume" v1 (Piper + Kokoro) | 0,5 | 43% | 42% | 1,86 | 1,52 |
| "oi lume" v2 (+ multi-locutor) | 0,5 | 48% | 61% | 2,58 | 2,86 |
| **"oi lume" v3** (+ positivos com pausa) | 0,5 | **83%** | 57% | 2,87 | 2,47 |
| "oi lume" v3 | 0,7 | 57% | 39% | 0,86 | 0,76 |
| "oi lume" v3, média de 10 | 0,7 | 41% | 32% | 0,14 | 0 |
| "oi lume" v4 (peso negativo 40) | 0,5 | 20% | 29% | 1,43 | 0,95 |

- **Custo:** microWakeWord ≈ **0,07–0,12% de um núcleo** do M3 Pro (inclui features) contra ~2,7% do
  openWakeWord no mesmo áudio (≈ 30× menor). No A32 `verificar`.
- Nas vozes de **validação** (motores vistos no treino), já o v1 tinha 93–100% de recall @0,5 — o gargalo é
  **generalizar para voz desconhecida**, não aprender a palavra.
- Diagnóstico do v2 → v3: sem vírgula o recall no `say` já era 80–100%; com vírgula/reticências
  caía para 11–48% (o `say` faz pausa longa e o treino quase não tinha esse padrão). Positivos por
  partes + remover "lume"/"o lume" dos adversariais subiram o recall limpo de 48% para 83%.
- **Conclusão da etapa:** o v3 é o melhor candidato, mas **não é melhor que o baseline**: para ter
  FA/h baixo (≤ 0,2) o recall cai para ~40%. Não se troca o motor padrão.

### Hipóteses para a próxima rodada

1. **Diversidade de locutores ainda baixa** e TTS com sotaque inglês (multi-locutor): mais vozes pt-BR
   reais/sintéticas (Common Voice pt CC0 com voice conversion; mais vozes Kokoro/Piper pt; gravações
   reais com consentimento) é o fator de maior impacto esperado.
2. **Poucos negativos** (~110 h contra milhares de horas nos modelos oficiais): mais fala pt-BR
   conversacional permissiva (ex.: Common Voice pt) e TV/podcast com licença aberta.
3. **Calibração/seleção de pesos:** a seleção por FA/h na validação pegou checkpoints conservadores
   (v4); testar `target_minimization` maior, mais passos com LR decrescente e `average_viable_recall`
   com teto de FA/h.
4. **O `say` é um proxy imperfeito** (vozes "novidade" como Grandma/Rocko/Flo puxam a média para
   baixo; Luciana passa de 77–85%): a decisão final precisa da voz real do usuário no A32.

## Validação no A32 com voz real (etapa 2, em andamento)

Decisão do usuário (26/12/2026): testar o **v3 já treinado** com a voz real dele no A32 antes de
decidir o próximo passo (ajuste fino, calibração, pausar ou integrar). Nada muda no app.

### Protocolo (`tools/wakeword/a32_collect.sh` + `tools/wakeword/eval_real.py`)

- **Gravação:** o próprio app debug no modo `collect=1` (ADR 0004) grava janelas de 30 s do mesmo
  `AudioRecord` que alimenta a wake word, em `files/diag/collect/`. Durante a coleta o `wake.conf` fica
  com `threshold=1.0`, para o `hey_jarvis` não disparar: sem STT/LLM e **nenhum áudio sai do aparelho**.
  As cópias vão para `$WW_DATA/real/<data>/` (Mac, fora do git); `teardown` apaga tudo do aparelho.
- **Deixas:** o Mac fala a instrução de cada sessão (voz Luciana) e toca um bipe a cada 4 s; a pessoa
  diz a frase uma vez por bipe. Os instantes são anotados no relógio do aparelho (`manifest.tsv`), e a
  deixa acerta se houver disparo entre +0,1 s e +3,9 s. Disparos fora das janelas não contam.
- **Sessões (~35 min com a preparação):** "oi, lume" — perto 30 cm (20), mesa 1 m (20), ~3 m (15),
  ritmo/volume variados (20), bolso/bolsa (15), com TV/música (20) = **110 falas**; "hey jarvis" para
  o baseline — perto (10), 1 m (10), com TV (10); negativos — fala livre 3 min, frases parecidas 2 min,
  TV/música sem falar 10 min (na n2 o Mac lê a lista: "oi, tudo bem", "oi, Lucas", "oi, Luma",
  "o lume", "volume", "liga a luz", "oi, Lula", "lume", "oi, lumi", "vou lá"). Opcional: ambiente
  longo (1–8 h) para FA/h robusto (não feito nesta rodada, sem consentimento para gravar a casa).
- **Avaliação:** cada detector roda em fluxo contínuo (refratário 1,5 s), com a mesma implementação
  do `evaluate.py`; p1/p2/j1/j2 também com ruído MUSAN de teste misturado (0–10 dB). v3/v1 em vários
  limiares; `hey_jarvis` a 0,5 (limiar do app).

### Resultado preliminar: áudio real do A32 já existente (22/12/2026)

Únicas gravações reais existentes: 47 janelas `collect/` da calibração do ADR 0004 (25,7 min de
ambiente da casa e vídeo, com 4 falas reais de "hey jarvis"; nenhuma de "oi, lume"), em
`app/build/wake-diag/` do checkout principal. Servem só como **negativo real**:

| Detector | Disparos @0,5 | @0,6 | @0,7 | @0,9 |
| --- | --- | --- | --- | --- |
| "oi lume" v3 | 3 (≈ 7/h) | 3 | 0 | 0 |
| "oi lume" v1 | 2 (≈ 5/h) | 1 | 0 | 0 |
| `hey_jarvis` | 4 (as 4 falas reais, picos 0,95–0,996) | 4 | 4 | 4 |

Preliminar: 26 min é pouco para FA/h (um disparo a mais muda ~2,3/h). Confirma a ordem de grandeza
do teste com `say` (v3 ~3 FA/h @0,5, ~0 @0,7) em microfone real. Os picos do v3 (0,60–0,68) não
coincidem com as falas de "hey jarvis".

### Resultado preliminar com a voz do usuário: 20 falas avulsas (26/12/2026)

**Escopo:** só 20 positivas, todas "oi, lume", gravadas pelo usuário no gravador de voz do A32
(Samsung, AAC 44,1 kHz mono, 1,5–2,7 s cada), **10 perto (~30 cm, Voz 001–010) e 10 a ~1 m (Voz 011–020)**,
com ruído leve de aspirador robô em outro cômodo. **Sem negativos** nessa rodada. Cópias convertidas
para 16 kHz mono PCM (`ffmpeg` 8.1.2 via mise) em `$WW_DATA/real/20261226-voz-manual/` (fora do git);
os originais continuam intactos no aparelho.

- **Conferência (energia/duração, `eval_clips.py`):** todos com uma fala, sem clipping, pico −10…−2 dBFS,
  SNR 33–48 dB. Voz 016 começa a 0,04 s do início e Voz 011 termina a 0,02 s do fim (podem estar
  cortadas na borda); Voz 013, 018 e 019 são as mais baixas (SNR 33–37 dB).
- **Métodos:** (A) clipe isolado com 1,0 s antes e 0,6 s depois de piso de ruído (igual ao
  `evaluate.py`, estado zerado por clipe); (B) os 10 clipes de cada grupo num fluxo contínuo com 2 s
  entre eles (estado carregado, refratário 1,5 s). Os dois dão o mesmo recall a menos de uma fala.
- **Ressalva de cadeia de áudio:** o gravador do celular pode aplicar ganho/redução de ruído
  diferentes do `AudioRecord` do app; o número vale para a voz, não para o caminho exato do app.

Recall do v3 (acertos/10; método A, com o método B entre parênteses quando diferente):

| Limiar | 0,3 | 0,4 | 0,5 | 0,6 | 0,7 | 0,8 | 0,9 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| v3 perto | 10 | 10 | 10 | 10 | 10 | 8 | 6 |
| v3 ~1 m | 9 | 8 (7) | 7 (6) | 6 (5) | 5 | 4 | 4 |
| v1 perto | 4 | 3 (4) | 2 (3) | 2 (3) | 2 (3) | 2 | 2 |
| v1 ~1 m | 5 (6) | 4 (5) | 4 (5) | 4 | 3 | 3 | 3 |

Picos do v3 por clipe (método A): perto 0,72 · 0,90 · 1,00 · 0,84 · 1,00 · 0,91 · 0,99 · 0,99 · 0,99 · 0,77;
~1 m 0,98 · 0,32 · 0,29 · 1,00 · 0,95 · 0,40 · 0,64 · 1,00 · 0,59 · 0,77. Nenhum disparo do v3 fora
das falas no fluxo (método B).

- **`hey_jarvis` no mesmo áudio:** máximo 0,15 (0/20 em qualquer limiar). Era o esperado, porque as falas
  são de "oi, lume": isso só confirma que ele não dispara com a frase nova. **Não é comparação de recall.** A
  única referência real do baseline com essa voz continua sendo a do ADR 0004 (3/3 com picos 0,86–0,98 e
  4 detecções no A32 com picos 0,95–0,996, todas perto).
- **Leitura:** perto, o v3 já separa bem (10/10 até 0,7; todos os picos ≥ 0,72), bem acima do que o
  teste com o `say` sugeria (57% a 0,7). A ~1 m cai para 5–7/10 em 0,5–0,7: distância/nível é o ponto
  fraco (os clipes fracos são justamente os mais baixos ou com corte na borda). O v1 fica muito abaixo
  do v3 com a voz real (2–5/10), o que confirma o ganho dos positivos com pausa.
- **Preliminar:** 10 falas por condição (cada fala vale 10 pontos percentuais), um locutor, gravador
  diferente do app e nenhum negativo dessa voz; os falsos aceites conhecidos são só os 26 min de 22/12
  (v3: 0 a 0,7).

### Resultado da coleta guiada no microfone do app (26/12/2026, sessão `20261226-0931`)

Roteiro completo do `a32_collect.sh` com o usuário (75 janelas, ~50 min com pausas), recortado pelo
`manifest.tsv` e avaliado com o `eval_real.py` (fluxo contínuo, refratário 1,5 s). Execução: pausa
pedida pelo usuário depois da p6; a primeira n2 foi interrompida porque o script não falava a lista
de frases (corrigido: o Mac agora lê as 10 frases antes dos 2 min) e foi refeita do início; as
janelas da n2 abortada ficam fora do manifesto e não entram na conta. Depois da avaliação, `teardown`
removeu `wake.conf` e as gravações do aparelho (cópias em `$WW_DATA/real/20261226-0931/`); os 20
originais do gravador do celular não foram tocados.

Recall (acertos/deixas) por limiar:

| Sessão | Detector | 0,3 | 0,5 | 0,6 | 0,7 | 0,9 |
| --- | --- | --- | --- | --- | --- | --- |
| p1 perto 30 cm (20) | v3 | 16 | 16 | 14 | 13 | 5 |
| p2 mesa 1 m (20) | v3 | 8 | 5 | 5 | 2 | 0 |
| p3 ~3 m (15) | v3 | 9 | 7 | 6 | 4 | 1 |
| p4 variado 1 m (20; 1 inválida) | v3 | 6 | 4 | 2 | 1 | 1 |
| p5 bolso (15) | v3 | 11 | 11 | 8 | 8 | 2 |
| p6 com TV (20) | v3 | 14 | 7 | 4 | 3 | 1 |
| **total "oi, lume" (110)** | **v3** | **64 (58%)** | **50 (45%)** | 39 (35%) | 31 (28%) | 10 (9%) |
| total "oi, lume" (110) | v1 | 32 (29%) | 28 (25%) | 20 | 18 | 7 |
| j1 "hey jarvis" perto (10) | `hey_jarvis` | 9 | 7 | 7 | 6 | 5 |
| j2 "hey jarvis" 1 m (10) | `hey_jarvis` | 7 | 4 | 4 | 4 | 2 |
| j6 "hey jarvis" com TV (10) | `hey_jarvis` | 5 | 2 | 1 | 1 | 0 |
| **total "hey jarvis" (30)** | **`hey_jarvis`** | 21 (70%) | **13 (43%)** | 12 | 11 | 7 |

Com ruído MUSAN sintético por cima (0–10 dB), v3 a 0,5: p1 15/20 e p2 6/20; `hey_jarvis`: j1 5/10 e
j2 4/10. Os detectores não se cruzam: v3/v1 dão 0/30 em "hey jarvis", e o `hey_jarvis` dá 1/110 em
"oi, lume" (a 0,3–0,4).

Falsos aceites (disparos) nos negativos:

| Sessão | Duração | v3 @0,5 | v3 @0,7 | v3 @0,9 | v1 @0,5 | `hey_jarvis` @0,5 (máx.) |
| --- | --- | --- | --- | --- | --- | --- |
| n1 fala livre | 3 min | 2 (≈ 40/h) | 1 | 0 | 2 | 0 (0,01) |
| n3 TV/música | 10 min | 1 (≈ 6/h) | 0 | 0 | 1 | 0 (0,22) |
| n2 frases parecidas (~2–3 leituras da lista de 10) | 2 min | **18** | 13 | 6 | 14 | 0 (0,01) |

- **Ressalva da p4:** em um dos 20 bipes o usuário disse só "lume", sem lembrar qual. Pela energia, a
  fala mais curta é a do **bipe 10** (0,62 s), que é também a de maior score do v3 na sessão (0,90).
  A próxima mais curta é a do bipe 1 (0,70 s, score 0,07). Se foi o bipe 10, o recall da p4 a 0,5 é
  **3/19** (e esse bipe vira um disparo em "lume" isolado); se foi o bipe 1, **4/19**. Com as 20 contadas:
  4/20. A dedução não é certa.
- **Gravador × app:** as mesmas condições no gravador do celular (seção anterior) deram 10/10 perto
  e 7/10 a 1 m; pelo app, 16/20 e 5/20. Aplicar +6/+12 dB ao áudio do app não muda o recall do v3
  (o PCAN normaliza o nível), então a diferença vem da cadeia acústica (o gravador provavelmente usa
  redução de ruído/eco) e da variação entre as falas, não do volume.
- **Leitura:** pelo microfone real do app, o v3 só vai bem perto e no bolso (80% e 73% a 0,5) e cai
  para 25–35% a 1 m e com TV, com FA/h alto em fala (≈ 14/h somando n1+n3 a 0,5; ≈ 5/h a 0,7). O
  pior problema são as **frases parecidas**: o v3 dispara em boa parte delas (18 disparos em 2 min).
  Isso é coerente com o treino do v3, que tirou "lume"/"o lume" dos adversariais: o modelo
  aprendeu "lume", não "oi, lume". O `hey_jarvis` também é fraco com essa voz longe ou com TV (43% a
  0,5), mas não teve nenhum falso aceite em 15 min.
- **Robustez:** 110 + 30 falas de um locutor num cômodo; 15 min de negativos (FA/h com intervalo
  largo: 1 disparo ≈ 4,6/h). Robusto o bastante para dizer que o v3 **não está pronto** (frases
  parecidas e 1 m); não serve para fixar limiar nem FA/h finais.

## v5 — hard negatives, mídia do HA e voz real no treino (issue #91, 26/12/2026)

### Dados e receita

- **Hard negatives TTS** (`gen_v5.sh`, `gen_tts.py --set hard`): 12.000 treino + 600 validação
  (Piper, Piper multi-locutor, Kokoro) e 800 **teste** (`say`, motor nunca visto no treino) de pares
  mínimos em torno de "lume"/"volume"/"oi, Luma"/"oi, Lula"…; "oi, lumi" continua positivo.
- **Mídia privada do usuário** (fora do git, só uso pessoal; `DATA_SOURCES.md`): Jellyfin 29 trechos
  (~2,9 h) treino e 8 trechos (~48 min, títulos disjuntos) teste held-out; Dispatcharr 3 canais de TV
  (~15 min) treino e 1 canal (5 min) teste held-out. Hosts/containers/URLs, canais, títulos e plano
  ficam fora do git em `$WW_DATA/private_sources.md` e configs privadas (`ha.env` etc.).
- **Hard-negative mining r1** (`mine_hard.py`, limiar 0,25): 699 trechos de 2,5 s das fontes de
  **treino** (fala MLS/FLEURS/MUSAN, noise/music de treino, TV/filmes de treino e negativos reais de
  treino do A32) onde o v3 passou de 0,25.
- **A32** (`real_prepare.py`, split por sessão/tempo): treino 68 "oi, lume" (p1, p3, p4 sem os bipes
  1 e 10, p5), 20 "hey jarvis" (j1, j6) e ~8 min de fala/TV (inícios de n1/n3); **held-out**: p2 (1 m),
  p6 (TV), j2, n2 inteira (frases parecidas), finais de n1/n3. Os 20 clipes do gravador continuam só
  teste externo.
- **Features v5** (`build_features_v5.py`, ~6 min): reusa pos/adv/speech/background do v3 + hard,
  pos_aug2 (positivos TTS com augment v5 com mais RIR/EQ e fundo de treino do Jellyfin/TV/A32),
  real_pos/real_adv (repeat 25), mined_r1 (repeat 2), real_neg e ha_long (trechos de 5 s).
- **Treino** (`configs/v5.yaml`, `train.py --name v5 --recipe ... --init-from v3 --steps 30000
  --specaug 1`, 32,6 min na CPU): fine-tune do checkpoint do v3, peso global de negativos mantido em
  **20** (o v4 com 40 derrubou o recall); pesos relativos de amostragem por conjunto no config.
  Melhor checkpoint escolhido pela métrica de validação (ambient FAPH) no passo **19000**
  (FAPH de validação 5,08/h, average viable recall 56,3%). Sem mudança na conversão.
- **Sem vazamento (auditado):** held-out do A32 (p2/p6/j2/n2/finais) não está em `real_train` nem no
  fundo/augment; títulos/canais de teste ficam fora do treino; mining r1 só usa partições de treino;
  `say` hard é motor novo. Teste `say` hard e sessões held-out só foram usados na avaliação.

### Resultados (limiar fixo 0,5, mesmo protocolo de `evaluate.py` e `eval_real.py`)

**Áudio sintético/privado (`evaluate.py`, refratário 1,5 s; recall em clipes `say`, 1.000 positivos;
FA/clipe em adversariais 961 e hard 800; FA/h em listas longas de teste):**

| Detector | Recall limpo | Recall ruído | FA/clipe adv | FA/clipe hard | FA/h fala pt (7,0 h) | FA/h ruído/música (5,3 h) | FA/h filmes/séries (0,80 h) | FA/h TV (0,08 h) |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| openWakeWord `hey_jarvis` (app hoje)¹ | 89% | 68% | 1,3% | 0,0% | 0,14 | 0,19 | 0,0 | 0,0 |
| "oi, lume" v3 | 82,7% | 57,3% | 6,45% | 7,75% | 2,87 | 2,47 | 5,0 | 0,0 |
| **"oi, lume" v5** | **64,5%** | **59,1%** | **3,85%** | **5,63%** | **2,87** | **12,37** | **22,5** | **0,0** |

¹ A linha do `hey_jarvis` usa os positivos "hey jarvis" com as mesmas vozes `say` e as mesmas listas
negativas (não é comparação de recall da mesma frase). Filmes/séries: 1 disparo ≈ 1,25/h (48 min);
TV: 1 disparo ≈ 12/h (5 min), amostra pequena. Em `hard` o `hey_jarvis` deu 0/800; o v5 reduziu o
FA/clipe em relação ao v3 a 0,5 (5,63% contra 7,75%; a 0,3: 11,1% contra 13,6%; a 0,7: 2,25% contra
4,25%), mas não zerou. Ruído/música e filmes/séries pioraram fortemente no v5 (máx. de score 0,94 e
0,91; 65 e 18 disparos a 0,5).

**A32 real held-out (sessões de teste `manifest_test.tsv`, fluxo contínuo, limiar 0,5; o
`eval_real.py` usa só o áudio da sessão [st, en] — sem `LEAD_S` do stream real; sessões positivas
aquecem com piso sintético):**

| Sessão | Duração | v5 | v3 | `hey_jarvis` |
| --- | --- | --- | --- | --- |
| p2 mesa 1 m "oi, lume" (20) | 82 s | **20/20** | 5/20 | 0/20 (frase errada) |
| p2 + ruído MUSAN 0–10 dB (20) | 82 s | **19/20** | 6/20 | 0/20 |
| p6 com TV "oi, lume" (20) | 82 s | **20/20** | 7/20 | 0/20 |
| j2 mesa 1 m "hey jarvis" (10) | 41 s | 0/10 | 0/10 | **4/10** |
| j2 + ruído MUSAN (10) | 41 s | 0/10 | 0/10 | **4/10** |
| n1 fala livre (trecho de teste) | 1,01 min | 3 (179/h) | 1 (60/h) | 0 (0/h) |
| n2 frases parecidas (held-out) | 2,00 min | **20 (600/h)** | **22 (660/h)** | 0 (0/h) |
| n3 TV (trecho de teste) | 4,00 min | 2 (30/h) | 0 (0/h) | 0 (0/h) |
| **total negativos held-out** | **7,0 min** | **25** | **23** | **0** |

- O v5 aprendeu bem a voz/casa do usuário: **40/40** em "oi, lume" held-out (contra 12/40 do v3) e
  **20/20** (10/10 perto + 10/10 a ~1 m) nos 20 clipes externos do gravador (v3: 17/20; 10/10 + 7/10),
  sem disparos fora dos clipes nesses 20. Em "hey jarvis" (j2) o v5 não dispara (0/10), enquanto o
  `hey_jarvis` acerta 4/10.
- Porém nas frases parecidas (n2) o v5 continua disparando em quase tudo: 20 disparos em 2 min a 0,5
  (22 no v3), 14 a 0,7 (14 no v3) e 7 a 0,9 (6 no v3); os picos chegam a 1,0. Fala livre e TV nos
  trechos held-out também pioraram (3 contra 1 e 2 contra 0; o n3 held-out tem só 4 min, 1 disparo
  ≈ 15/h). A avaliação real foi re-executada depois de corrigir o `LEAD_S` para não incluir áudio
  fora da sessão/treino no held-out; os positivos não mudaram e os negativos held-out ficaram 25
  (v5) contra 23 (v3) (antes da correção: 20 contra 19; n2 16 contra 18 — o harness antigo reduzia
  os disparos ao iniciar com 2 s de áudio anterior). No diagnóstico com o manifesto inteiro (inclui
  sessões de treino do v5, **não é validação**), o v5 dá 110/110 em "oi, lume", 4 disparos/3 min em
  n1, 20/2 min em n2 e 5/10 min em n3 (v3: 2, 22 e 1).
- **Leitura:** o v5 **não atende ao critério** da issue (redução clara de FA/h em frases
  parecidas/fala/TV sem derrubar recall no conjunto): o ganho de recall real é grande, mas os
  falsos aceites em "lume"/frases parecidas e em ruído/música/TV não melhoraram (alguns pioraram).
  **Causa provável:** os 68 positivos reais de um só locutor puxaram o modelo para a voz do usuário
  (bom para recall, mas pode estreitar a generalização — o recall `say` caiu de 83% para 65%); os
  hard negatives TTS/minerados não cobrem as frases ditas pela voz real do usuário (a n2 ficou
  por construção só no teste e não há exemplos reais equivalentes no treino); o peso relativo de
  background/noise/music caiu ao somar os novos conjuntos (14,5% do peso negativo total contra 26%
  do v3) e o checkpoint vencedor priorizou FAPH da validação ambient (só fala/ruído públicas), que
  não representa TV/filmes.
- **Próximo passo (v6):** com consentimento, gravar/incluir frases parecidas com a voz real do
  usuário (ex.: "lume", "o lume", "volume", "oi, Luma"…) no treino/validação, mantendo um held-out
  novo; reequilibrar/reforçar ruído/música/TV e o background do augment; testar LR menor/menos
  passos (ou congelar camadas iniciais) para não perder o recall `say`/voz desconhecida; selecionar
  checkpoint com FA/h em validação que inclua TV/fala real (não só ambient pública); comparar sempre
  v3/v5/v6 e Hey Jarvis no mesmo protocolo. O v5 **não** deve substituir o motor padrão, e o modelo
  treinado com mídia privada não é publicável como está (ver `DATA_SOURCES.md`).

## Plano de integração no app (registro original; o executado está em [Integração no app](#integração-no-app-issue-90))

1. **`MicroWakeWordDetector`** implementando `WakeWordDetector`, nova entrada `WakeEngine.MICRO_WAKE_WORD`
   em `LumePorts.kt`; o padrão continua `OPEN_WAKE_WORD` até a validação no A32 (fallback na transição:
   troca de uma linha, como hoje com o KWS sherpa; opcionalmente uma opção de diagnóstico em debug).
2. **Front-end:** o *micro_frontend* (C, Apache-2.0, do TFLite Micro) por **JNI** (CMake, ~1 k linhas,
   bit a bit igual ao `pymicro-features`), ou port em Kotlin conferido contra *golden files* gerados
   pelo `pymicro-features`. Recomendação: JNI (fidelidade; o modelo é sensível às features PCAN).
3. **Runtime:** o modelo usa `VAR_HANDLE`/`READ_VARIABLE`/`ASSIGN_VARIABLE` (estado interno), que o
   ONNX Runtime já embarcado não executa. Opções: **LiteRT 2.5.0** (`com.google.ai.edge.litert:litert`,
   `libLiteRt.so` +6,2 MB arm64, +8,6 MB x86_64), LiteRT do Google Play services (sem aumento de APK,
   depende do GMS) ou exportar o modelo **não streaming** para ONNX e rodar janela deslizante no ORT
   atual (zero MB a mais, ~50× mais computação por inferência; ainda pequeno). Decisão `pendente`
   (recomendação: LiteRT empacotado, por simplicidade e fidelidade).
4. **Distribuição:** modelo pequeno (61 KB) e, se treinado só com as fontes permissivas e com a
   sem `libritts_r`/`lessac` (só pesquisa) e com RIR de licença explícita, publicável como Apache-2.0 + avisos
   CC BY. Proposta: publicar em GitHub Release deste repositório e baixar como os modelos atuais
   (`OwwModelCatalog`-like: URL, tamanho e SHA-256 fixos, `filesDir/models/mww-<versão>/`); versionar
   no git só se o tamanho e a licença permitirem (decisão `pendente`). NOTICE em
   `THIRD_PARTY_NOTICES.md` (microWakeWord, micro_frontend/TFLite Micro, LiteRT, atribuições CC BY dos
   dados).
5. **Testes:** JVM — features Kotlin/JNI vs golden do `pymicro-features`; scores do detector vs
   `ai-edge-litert` em WAVs TTS (como `OpenWakeWordOnnxTest`); device — `@DeviceOnly` com WAV injetado
   pelo `TestHooks`. `wake-score` passa a aceitar o motor microWakeWord.
6. **Validação no A32 (com o usuário):** gravar com consentimento ≥ 50 falas de "oi, lume" em
   distâncias/ritmos variados (opt-in `collect=1` já existe, ADR 0004) e ≥ 2 h de conversa/TV sem a
   wake word; medir recall, FA/h e CPU/bateria lado a lado com o `hey_jarvis`; só então decidir o
   motor padrão. As falas reais podem entrar no treino (fine-tune) apenas com consentimento explícito
   e fora do git.

## Artefatos (fora do git)

- Dados, features e runs: `~/.cache/lume-wakeword` (~90 GB; `dl/` ~15 GB pode ser apagado).
- Modelo candidato v3: `~/.cache/lume-wakeword/runs/v3/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite`
  (60.808 bytes, SHA-256 `d54134d4b0667eb02ce2842b981059c737439cde251ae07d56b6a9bc71336706`).
  Empacotado no APK como `app/src/main/assets/wake/oi_lume_v3.tflite` (issue #90); licenças a
  confirmar listadas abaixo.
- Modelo v5 (privado, treinado com voz/mídia do usuário; **não publicar como está**):
  `~/.cache/lume-wakeword/runs/v5/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite`
  (60.808 bytes, SHA-256 `d5288c594dbe784f15a76d88510eb27aae36f72255e75e30c60eaebd86525a77`; entrada
  `[1,3,40]` int8, saída `[1,1]` uint8; float em `tflite_stream_state_internal/`, 67.424 bytes,
  SHA-256 `5b45b72e2bd2bdc2a454d8c35eb02d5b5c3f6ecb5333afa84114dc06bb3c4e32`).
- Métricas: `~/.cache/lume-wakeword/eval_results/*.json` (`v5.json`, `v5_hard.json`,
  `v3_hard.json`, `oww_hard.json`, `v3_tv.json`, `oww_tv.json`, `v5_clips.json`) e
  `~/.cache/lume-wakeword/real/20261226-0931/eval_v5_heldout.json` / `eval_v5_full.json`.

## Decisões pendentes

- ~~Runtime no app~~ e ~~hospedagem do modelo~~: decididos na issue #90 (LiteRT 1.4.2 empacotado;
  modelo no APK/git, abaixo).
- Licenças confirmadas (pesquisa de fontes): a base `lessac` da `libritts_r` (Blizzard 2013) é só
  pesquisa/não comercial; o Piper não adiciona licença nem garantia. As RIR do MIT são CC BY 4.0 só por
  fontes secundárias (a oficial é omissa). Aceitável no app privado/teste interno; para distribuição
  pública/comercial, retreinar sem `libritts_r`/`lessac` e usar RIR sintética (pyroomacoustics) ou
  com licença explícita (junto ao retreino da issue #91).
- Coleta de voz real do usuário (consentimento) para teste e, opcionalmente, fine-tune.
- v6: incluir hard negatives reais da voz do usuário no treino/validação (com held-out novo),
  reequilibrar background/ruído/TV e critério de seleção de checkpoint; decidir até onde o modelo
  com dados privados fica só no uso pessoal.

## Integração no app (issue #90)

**Decisão do usuário (26/12/2026):** substituir já o "Hey Jarvis" pelo "oi, lume" v3, mesmo abaixo
do baseline, porque "Hey Jarvis" é ambíguo com a identidade do Lume; o v3 fica marcado como
**experimental** até um modelo melhor (v5+, issue #91). Na mesma data, o usuário decidiu **remover o
openWakeWord/Hey Jarvis por completo** (sem rollback por configuração) e, com ele, o KWS sherpa
(que só existia como alternativa "Hey Jarvis"). O único motor é o microWakeWord.

| Tema | Decisão | Evidência |
| --- | --- | --- |
| Motor | `MicroWakeWordDetector` implementa `WakeWordDetector`: PCM16 em blocos de 10 ms → `MicroFrontend` → 3 fatias int8 por inferência (30 ms) → probabilidade uint8 / 255 → média das últimas 5 → limiar 0,5 e refratário 1,5 s (`MwwConfig`). Sem `WakeEngine`: `SherpaVoiceEngineLoader` recebe a fábrica do detector. | [MicroWakeWord.kt](../../app/src/main/java/com/tiago/androidassistant/audio/wake/MicroWakeWord.kt), [LumePorts.kt](../../app/src/main/java/com/tiago/androidassistant/core/LumePorts.kt) |
| Front-end | **Port em Kotlin** do *micro_frontend* (TFLite Micro) + kiss_fftr de 16 bits, inteiro e bit a bit, em vez de JNI: sem código nativo próprio nem CMake/NDK no build; a fidelidade é provada por teste (features idênticas ao `pymicro-features` 2.0.2 em todos os frames). | [MicroFrontend.kt](../../app/src/main/java/com/tiago/androidassistant/audio/wake/MicroFrontend.kt), `MicroFrontendTest` |
| Runtime | **LiteRT 1.4.2** (`com.google.ai.edge.litert:litert`, Apache-2.0): executa `VAR_HANDLE`/`READ_VARIABLE`/`ASSIGN_VARIABLE` do modelo streaming; `libtensorflowlite_jni.so` ~4,5 MB arm64 / ~6,3 MB x86_64; Java puro, sem dependências. O 2.x (o `ai-edge-litert` 2.5.0 da avaliação) foi descartado no app: exige metadata Kotlin 2.4 (o projeto usa 2.2.21), puxa Guava/coroutines-guava/lifecycle e o acelerador GPU (+3 MB/ABI). Play services LiteRT descartado (depende do GMS, inicialização assíncrona). Não conflita com o ORT 1.28.2 estático do sherpa-onnx (únicos `.so` de inferência: `libsherpa-onnx-jni.so` e `libtensorflowlite_jni.so`). | [libs.versions.toml](../../gradle/libs.versions.toml), [proguard-rules.pro](../../app/proguard-rules.pro) (`-keep org.tensorflow.lite.**`) |
| Distribuição | Modelo de 60.808 bytes **no APK e no git** (`assets/wake/oi_lume_v3.tflite`), SHA-256 conferido ao carregar (`MicroWakeWordModel`); sem download, sem rede. Removidos o download do openWakeWord (~3,7 MB do GitHub) e do KWS (~6 MB do ModelScope): a 1ª escuta baixa só Whisper + Silero (~104 MB). | [ADR 0012](0012-modelos-e-binarios.md) |
| Licença | Modelo próprio Apache-2.0; dados de treino só permissivos (CC0/CC BY/Apache) com atribuições CC BY 4.0; **risco confirmado** para distribuição pública/comercial: base `lessac` da voz `libritts_r` é só pesquisa e as RIR do MIT têm CC BY 4.0 só por fontes secundárias (mitigação: retreinar sem elas, RIR sintética). O app é privado (teste interno). | [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md), `licenses/MicroWakeWord-oi-lume-NOTICE.txt`, [ADR 0015](0015-licencas-e-atribuicoes.md) |
| Alimentação | Mesmo `AudioRecord` 16 kHz mono do fan-out (`AudioCapture`), blocos de 100 ms; `WakeDiagRecorder`/`collect=1` intactos. `wake.conf` ganha `refractory_ms` e `window`; `threshold` aceita 0..2 (acima de 1 desliga o disparo, para coleta); um `wake.conf` antigo continua válido. | [AudioDiagnostics.kt](../../app/src/main/java/com/tiago/androidassistant/core/AudioDiagnostics.kt) |
| UI | Selo **Experimental** (`LumeBadge`, tom `WARNING`) ao lado de "Ouvindo “oi, Lume”" no estado de espera da tela principal (com conversa o selo de espera some, #83, e o experimental junto); dica "fale perto do celular". Strings "Hey Jarvis" → "oi, Lume". | [docs/design/README.md](../design/README.md), `AssistantPresentation.HeroCopy.experimentalWake` |

**Paridade Kotlin × Python** (`tools/wakeword/golden.py`: `pymicro-features` 2.0.2 +
`ai-edge-litert` 2.5.0, o caminho do `evaluate.py`), em 6 WAVs TTS Kokoro do conjunto de validação
(3 positivos, 3 negativos; `app/src/androidTest/assets/wake/`, golden `mww_v3_golden.json`):

- features uint16: **idênticas** em todos os frames (tolerância 0, `MicroFrontendTest`);
- entradas int8 do modelo: **idênticas** (`MicroWakeWordTest`); scores (média de 5) com |Δ| ≤ 1e-5
  (ordem de soma de float32); positivos disparam a 0,5 (máx 1,00), negativos "oi, boa noite"/"oi,
  mãe" não (0,01/0,17) e **"boi lume" dispara a 0,5 (0,58)** — risco conhecido, mantido como teste;
- LiteRT 1.4.2 no Android × `ai-edge-litert` 2.5.0: `MicroWakeWordDeviceTest` (saída uint8 ±2 LSB e
  mesmo resultado de disparo). Resultado no emulador: ver o PR.

Diferenças deliberadas da referência: entrada int8 satura em vez do *wrap* do `numpy.astype` (só
com features > ~26) e o refratário conta amostras (1,5 s = 50 inferências; o `evaluate.py` pula 50
scores, uma a mais).

**Riscos aceitos (experimental):** recall ~45% a 0,5 na voz real pelo microfone do app (80% perto,
25–35% a 1 m e com TV); falsos aceites em frases parecidas com "lume" (18 em ~2 min), fala livre (2
em 3 min) e TV (1 em 10 min). Sem rollback para Hey Jarvis; o caminho de melhoria é retreinar (#91)
e trocar o asset + SHA-256.

**Verificar no A32 (passos):**

1. Instalar o debug desta branch (`mise run install`, `ANDROID_SERIAL` do A32) e conferir, em
   `adb logcat -s Assistant`, `microWakeWord "oi, lume" (experimental): limiar 0.5`.
2. Tela ligada, app aberto: "oi, Lume" a ~30 cm (10×) e a 1 m (10×); anotar disparos; conferir o selo
   **Experimental** e a dica na tela principal (claro/escuro).
3. **Sempre ouvindo** ligado, tela apagada (≥ 5 min) e app em segundo plano: 10× "oi, Lume" perto;
   o painel deve abrir sobre o bloqueio (ADR 0008).
4. 10 min de TV/conversa sem a wake word: contar falsos disparos (`KWS diag: detecção`).
5. CPU/bateria: `adb shell top -H -p $(adb shell pidof com.tiago.lume)` em escuta e `dumpsys
   batterystats` após 30 min de tela apagada; comparar com o histórico do KWS (42% de um núcleo).
6. Registrar aqui e na issue #90.

