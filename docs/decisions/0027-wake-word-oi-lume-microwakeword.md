# ADR 0027 — Wake word "oi, lume" com microWakeWord (modelo próprio, Apache-2.0)

- **Status:** em andamento — etapa 1 (viabilidade + modelo candidato) concluída no Mac; o modelo
  candidato **ainda não supera** o `hey_jarvis` do openWakeWord e o motor padrão do app **não muda**.
  Etapa 2 (v3 com a voz real do usuário no A32): em andamento — coleta guiada feita
  (110 "oi, lume" + 30 "hey jarvis" + 15 min de negativos): v3 com 45% de recall a 0,5, disparos
  em frases parecidas com "lume" e FA/h alto em fala. **Não está pronto**; motor do app inalterado. Integração no app: `pendente`.
- **Registrado em:** 26/12/2026
- **Relacionado:** [ADR 0004](0004-wake-word.md) (motor atual e plano B microWakeWord),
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

## Plano de integração no app (quando houver modelo melhor que o baseline)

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
   licença do `libritts_r`/`lessac` e das RIR do MIT confirmadas, publicável como Apache-2.0 + avisos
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
  Não publicado: não supera o baseline e há licenças a confirmar.
- Métricas: `~/.cache/lume-wakeword/eval_results/*.json`.

## Decisões pendentes

- Runtime no app (LiteRT empacotado × Play services × ONNX não streaming).
- Hospedagem do modelo (GitHub Release × git).
- Usar ou não vozes multi-locutor derivadas de `lessac` (licença da base `verificar`) e as RIR do MIT
  (`verificar`; alternativa: RIR sintética).
- Coleta de voz real do usuário (consentimento) para teste e, opcionalmente, fine-tune.
