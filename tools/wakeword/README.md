# Spike microWakeWord "oi, lume"

Pipeline reproduzível para treinar e avaliar um modelo [microWakeWord](https://github.com/kahrendt/microWakeWord)
(Apache-2.0) da wake word **"oi, lume"** com dados sintéticos pt-BR e dados públicos de licença
permissiva. Contexto, métricas e plano de integração: [ADR 0027](../../docs/decisions/0027-wake-word-oi-lume-microwakeword.md).
Fontes e licenças: [DATA_SOURCES.md](DATA_SOURCES.md).

Nada aqui roda no app nem no CI; é ferramenta de desenvolvimento. Os dados (~90 GB no total: ~15 GB de tarballs baixados, ~25 GB de áudio extraído/gerado e o resto em features e runs; os tarballs em `dl/` podem ser apagados depois da extração)
ficam em `$WW_DATA` (padrão `~/.cache/lume-wakeword`), **fora do git**.

## Requisitos

- macOS Apple Silicon (testado no M3 Pro 18 GB) ou Linux; sem GPU dedicada. TensorFlow roda na CPU
  (~1.000 passos/min no M3 Pro); Kokoro usa MPS se houver.
- `uv`, Python 3.11, `espeak-ng` do sistema (`brew install espeak-ng`; o do pacote `espeakng-loader`
  ignora o caminho de dados no macOS), `say` (só macOS, só para o conjunto de teste).

```bash
uv venv -p 3.11 .venv-ww && source .venv-ww/bin/activate
uv pip install -r tools/wakeword/requirements.txt
git clone https://github.com/kahrendt/microWakeWord /tmp/mww && git -C /tmp/mww checkout 4665173
uv pip install --no-deps -e /tmp/mww
uv pip install --no-deps openwakeword==0.6.0   # só para o baseline
```

## Etapas

| Etapa | Comando | Tempo (M3 Pro) |
| --- | --- | --- |
| Download (MLS-pt, FLEURS-pt, MUSAN, RIR, vozes, baselines) | `python -I tools/wakeword/download.py` | ~1 h (~20 GB) |
| Clipes TTS (positivos/adversariais; treino/val/teste) | `tools/wakeword/gen_all.sh` | ~1 h |
| Espectrogramas (augment + mmap) | `python -I tools/wakeword/build_features.py` | ~10 min |
| Treino + conversão streaming/int8 | `python -I tools/wakeword/train.py --name v3 --steps 30000 --specaug 1` | ~25 min |
| Avaliação em áudio bruto (mesmo protocolo p/ todos) | `python -I tools/wakeword/evaluate.py --det mww:<tflite> ...` | ~10 min |
| Coleta guiada de voz real no A32 (app debug, `collect=1`; exige `ANDROID_SERIAL`) | `tools/wakeword/a32_collect.sh setup\|run\|pull\|teardown` | ~35 min |
| Scores por clipe (gravações avulsas, ex. gravador do celular → 16 kHz) | `python -I tools/wakeword/eval_clips.py --det ... --group perto=DIR --group 1m=DIR` | ~1 min |
| Avaliação nas gravações reais | `python -I tools/wakeword/eval_real.py --det mww:<tflite> --det oww:<onnx> --real $WW_DATA/real/<data> [--manifest manifest_test.tsv]` | ~5 min |

`gen_tts.py` e `build_features.py` são retomáveis (marcadores `.done*`). Splits: treino/val com
Piper + Piper multi-locutor + Kokoro (seeds diferentes); **teste com o `say` do macOS**, motor que o
modelo nunca vê — é a aproximação mais honesta de "voz desconhecida" antes de ter voz real.

### Fluxo v5 (issue #91, ADR 0027)

Dados extras do v5 (geração/mineração/split; nada de áudio privado no git). Para a mídia privada do
HA, crie `$WW_DATA/ha.env` com `HA_HOST`, `JELLYFIN_CONTAINER`, `JELLYFIN_MEDIA_DIRS`,
`DISPATCHARR_CONTAINER` e `DISPATCHARR_M3U_URL`, o plano `$WW_DATA/ha_media/plan.tsv`
(`split<TAB>título<TAB>idioma<TAB>n`) e a lista `$WW_DATA/ha_tv/channels.tsv` (`split<TAB>canal`),
conforme o cabeçalho de cada script; os detalhes pessoais ficam em `$WW_DATA/private_sources.md`
(fora do git). `a32_collect.sh` exige `ANDROID_SERIAL` no ambiente (ex.: `adb devices`).

```bash
export WW_DATA="${WW_DATA:-$HOME/.cache/lume-wakeword}"

# 1) dados extras: hard negatives TTS, mídia privada do HA e split real do A32
tools/wakeword/gen_v5.sh                                      # hard negatives TTS (~12k/600/800)
tools/wakeword/ha_media_probe.sh > "$WW_DATA/ha_media/probe.tsv"
python -I tools/wakeword/ha_media_extract.py --seg-s 360       # WAVs/plano em $WW_DATA/ha_media
tools/wakeword/ha_tv_record.sh 300                             # WAVs em $WW_DATA/ha_tv
python -I tools/wakeword/real_prepare.py --real "$WW_DATA/real/20261226-0931"
python -I tools/wakeword/mine_hard.py \
  --det "mww:$WW_DATA/runs/v3/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite" \
  --round r1 --thr 0.25                                        # só fontes de treino
# listas de negativos longos privados de teste para o evaluate.py
ls "$WW_DATA"/ha_media/test/*.wav > "$WW_DATA/eval_results/ha_media_test.txt"
ls "$WW_DATA"/ha_tv/test/*.wav > "$WW_DATA/eval_results/ha_tv_test.txt"

# 2) features, treino e avaliação no mesmo protocolo
python -I tools/wakeword/build_features_v5.py                  # ~6 min; retomável
python -I tools/wakeword/train.py --name v5 --recipe tools/wakeword/configs/v5.yaml \
  --init-from v3 --steps 30000 --specaug 1                     # ~33 min na CPU
python -I tools/wakeword/evaluate.py \
  --det "mww:$WW_DATA/runs/v5/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite" \
  --pos "$WW_DATA/tts/test/pos" --adv "$WW_DATA/tts/test/adv" \
  --neg-long "$WW_DATA/eval_results/speech_test.txt" "$WW_DATA/eval_results/noise_music_test.txt" \
  "$WW_DATA/eval_results/ha_media_test.txt" "$WW_DATA/eval_results/ha_tv_test.txt" \
  --noise-list "$WW_DATA/eval_results/noise_cond.txt" --out "$WW_DATA/eval_results/v5.json"
python -I tools/wakeword/evaluate.py \
  --det "mww:$WW_DATA/runs/v5/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite" \
  --adv "$WW_DATA/tts/test/hard" --out "$WW_DATA/eval_results/v5_hard.json"
python -I tools/wakeword/eval_real.py \
  --det "mww:$WW_DATA/runs/v5/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite" \
  --det "mww:$WW_DATA/runs/v3/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite" \
  --det "oww:$WW_DATA/baselines/oww/hey_jarvis_v0.1.onnx" \
  --real "$WW_DATA/real/20261226-0931" --manifest manifest_test.tsv \
  --noise-list "$WW_DATA/eval_results/noise_cond.txt" \
  --out "$WW_DATA/real/20261226-0931/eval_v5_heldout.json"
```

O v5 usa dados privados do usuário (fora do git; ver `DATA_SOURCES.md`): o modelo resultante é de
uso pessoal e não deve ser publicado como está. Resultados e próximos passos (v6) no ADR 0027.

## Saída

`$WW_DATA/runs/<nome>/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite`
(int8, entrada `[1,3,40]` int8, saída `[1,1]` uint8; ~61 KB) e a versão float em
`tflite_stream_state_internal/`. O v5 (issue #91) segue o mesmo formato e fica em
`$WW_DATA/runs/v5/` (privado; ver ADR 0027).

## Modelo no app e paridade Kotlin × Python (issue #90)

O app empacota o v3 em `app/src/main/assets/wake/oi_lume_v3.tflite` (SHA-256 em
`MicroWakeWordModel`). Para trocar de modelo: copie o novo `stream_state_internal_quant.tflite` para
esse caminho, atualize `MicroWakeWordModel.SHA256`/`BYTES` (e os limiares do `MwwConfig`, se mudarem),
regenere o golden e rode `mise run check`:

```bash
# ambiente mínimo (Python 3.11): pymicro-features 2.0.2, ai-edge-litert 2.5.0, numpy, soundfile
python -I tools/wakeword/golden.py --model app/src/main/assets/wake/oi_lume_v3.tflite \
  --out app/src/androidTest/assets/wake/mww_v3_golden.json app/src/androidTest/assets/wake/*.wav
```

`golden.py` roda o mesmo caminho do `evaluate.py` (features do `pymicro-features`, quantização do
`microwakeword.inference`, LiteRT, média de 5) e grava features, entradas int8, saídas uint8 e scores;
`MicroFrontendTest`/`MicroWakeWordTest` (JVM) e `MicroWakeWordDeviceTest` (aparelho) comparam o
Kotlin com ele. Os WAVs de `androidTest/assets/wake/` foram gerados com
`golden.py --pad 7 --write-padded DIR` a partir de clipes Kokoro do split de validação (ver
`THIRD_PARTY_NOTICES.md`). Também serve para pontuar WAVs puxados do aparelho
(`mise run wake-diag-pull`; um pico por arquivo).
