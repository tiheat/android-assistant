# ADR 0027 — Wake word "oi, lume" com microWakeWord (modelo próprio, Apache-2.0)

- **Status:** em andamento — etapa 1 (viabilidade + modelo candidato) concluída no Mac; o modelo
  candidato **ainda não supera** o `hey_jarvis` do openWakeWord e o motor padrão do app **não muda**.
  Integração no app e validação no A32 com a voz do usuário: `pendente`.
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
