# Fontes de dados e vozes — spike microWakeWord "oi lume"

Todas as fontes são públicas e baixadas por `download.py` (revisões do Hugging Face fixadas por
commit). **Nenhum dado do usuário** entra no treino; gravações reais só depois, com consentimento
explícito, e fora do git. Nada do dataset vai para o repositório: só scripts e este registro.

## Treino (afeta os pesos do modelo)

| Fonte | Uso | Licença | Observação |
| --- | --- | --- | --- |
| [microWakeWord](https://github.com/kahrendt/microWakeWord) `4665173` | código de treino/streaming/quantização | Apache-2.0 | instalado em modo editável |
| [Piper voices](https://huggingface.co/rhasspy/piper-voices) pt_BR `cadu`, `jeff`, `faber` e pt_PT `tugão` | positivos e adversariais TTS | dataset CC0 (MODEL_CARD); `faber`/`tugão` afinados do `hifi_tts_92` (Hi-Fi TTS, CC BY 4.0) | `piper-tts` (GPL-3.0) é só a ferramenta; o áudio gerado não herda a licença |
| Piper pt_BR `edresson` | positivos e adversariais TTS | TTS-Portuguese Corpus, CC BY 4.0 | atribuição: Edresson Casanova |
| Piper multi-locutor `en_US-libritts_r-medium` (904 locutores) e `en_GB-vctk-medium` (109), fonemizadas em pt-BR | positivos/adversariais com muitos pseudo-locutores (sotaque estrangeiro) | LibriTTS-R CC BY 4.0; VCTK CC BY 4.0 (afinada do `hifi_tts_92`, CC BY 4.0) | `libritts_r` foi afinada a partir da voz `lessac` (Blizzard 2013): licença da base `verificar` antes de distribuir um modelo treinado com ela |
| [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M) + vozes `pf_dora`, `pm_alex`, `pm_santa` (+ mistura com as demais vozes como pseudo-locutores) | positivos e adversariais TTS | Apache-2.0 | fonemização pt-BR via espeak-ng (GPL-3.0, ferramenta) |
| [MLS Portuguese](https://huggingface.co/datasets/facebook/multilingual_librispeech) (24 tarballs do train) | fala negativa pt-BR/pt-PT (audiolivros) | CC BY 4.0 | |
| [FLEURS pt_br](https://huggingface.co/datasets/google/fleurs) train | fala negativa pt-BR e fala de fundo no augment | CC BY 4.0 | |
| [MUSAN](https://www.openslr.org/17/) (noise, music, speech) | ruído/música/fala negativos e fundo no augment | CC BY 4.0 (README: só CC sem cláusula NC ou domínio público dos EUA; alguns arquivos podem ser CC BY-SA, ver `LICENSE` de cada subpasta) | partição 80/10/10 por hash do arquivo |
| [MIT Environmental Impulse Responses](https://huggingface.co/datasets/davidscripka/MIT_environmental_impulse_responses) (Traer & McDermott 2016) | reverberação (RIR) | `verificar` (card do HF sem licença; site do McDermott Lab pede citação) | trocar por RIR sintética (pyroomacoustics, MIT) se a licença não se confirmar |

## Só avaliação (não entra nos pesos, não é distribuído)

| Fonte | Uso | Licença |
| --- | --- | --- |
| Vozes pt_BR do `say` do macOS (Luciana, Eddy, Flo, Reed, Rocko, Sandy, Shelley, Grandma, Grandpa) | positivos/adversariais de teste de um motor que o modelo nunca viu | licença do macOS; uso local de avaliação |
| MLS-pt dev/test, FLEURS-pt dev/test | fala negativa de validação/teste (locutores disjuntos do treino) | CC BY 4.0 |
| `dinner_party_eval` de [kahrendt/microwakeword](https://huggingface.co/datasets/kahrendt/microwakeword) | FA/h comparável aos números oficiais do microWakeWord | CC BY-NC 4.0 (por isso só avaliação) |
| Modelos de referência: openWakeWord v0.5.1 `hey_jarvis_v0.1` e microWakeWord `hey_jarvis` v2 | baseline | CC BY-NC-SA 4.0 e Apache-2.0 |

## Descartado de propósito

- Features negativas pré-geradas do microWakeWord (`speech`, `dinner_party`, `no_speech`, HF
  `kahrendt/microwakeword`): **CC BY-NC 4.0**. Usá-las tornaria o modelo não comercial, que é
  exatamente o problema do openWakeWord que a opção B quer evitar.
- AudioSet/FMA/WHAM!/FSD50K do notebook oficial: licenças mistas (inclui NC); o próprio notebook
  avisa que modelos treinados com elas são só para uso pessoal não comercial.
- Common Voice: CC0, mas a distribuição saiu do Hugging Face; fica como candidato para uma rodada
  futura (mais locutores pt-BR reais).
