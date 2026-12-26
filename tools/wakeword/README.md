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
| Coleta guiada de voz real no A32 (app debug, `collect=1`) | `tools/wakeword/a32_collect.sh setup\|run\|pull\|teardown` | ~35 min |
| Scores por clipe (gravações avulsas, ex. gravador do celular → 16 kHz) | `python -I tools/wakeword/eval_clips.py --det ... --group perto=DIR --group 1m=DIR` | ~1 min |
| Avaliação nas gravações reais | `python -I tools/wakeword/eval_real.py --det mww:<tflite> --det oww:<onnx> --real $WW_DATA/real/<data>` | ~5 min |

`gen_tts.py` e `build_features.py` são retomáveis (marcadores `.done*`). Splits: treino/val com
Piper + Piper multi-locutor + Kokoro (seeds diferentes); **teste com o `say` do macOS**, motor que o
modelo nunca vê — é a aproximação mais honesta de "voz desconhecida" antes de ter voz real.

## Saída

`$WW_DATA/runs/<nome>/model/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite`
(int8, entrada `[1,3,40]` int8, saída `[1,1]` uint8; ~61 KB) e a versão float em
`tflite_stream_state_internal/`.
