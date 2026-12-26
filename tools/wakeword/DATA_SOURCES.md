# Fontes de dados e vozes — spike microWakeWord "oi lume"

Todas as fontes são públicas e baixadas por `download.py` (revisões do Hugging Face fixadas por
commit). Até o v4, **nenhum dado do usuário** entrou no treino. A partir do v5 entram dados
**privados** do usuário, com consentimento (seção abaixo). Nada do dataset vai para o repositório:
só scripts e este registro.

## Treino (afeta os pesos do modelo)

| Fonte | Uso | Licença | Observação |
| --- | --- | --- | --- |
| [microWakeWord](https://github.com/kahrendt/microWakeWord) `4665173` | código de treino/streaming/quantização | Apache-2.0 | instalado em modo editável |
| [Piper voices](https://huggingface.co/rhasspy/piper-voices) pt_BR `cadu`, `jeff`, `faber` e pt_PT `tugão` | positivos e adversariais TTS | dataset CC0 (MODEL_CARD); `faber`/`tugão` afinados do `hifi_tts_92` (Hi-Fi TTS, CC BY 4.0) | `piper-tts` (GPL-3.0) é só a ferramenta; o áudio gerado não herda a licença |
| Piper pt_BR `edresson` | positivos e adversariais TTS | TTS-Portuguese Corpus, CC BY 4.0 | atribuição: Edresson Casanova |
| Piper multi-locutor `en_US-libritts_r-medium` (904 locutores) e `en_GB-vctk-medium` (109), fonemizadas em pt-BR | positivos/adversariais com muitos pseudo-locutores (sotaque estrangeiro) | LibriTTS-R CC BY 4.0; VCTK CC BY 4.0 (afinada do `hifi_tts_92`, CC BY 4.0) | `libritts_r` foi afinada a partir da voz `lessac` (Blizzard 2013): a base é restrita a pesquisa ([Research Licence Agreement](https://www.cstr.ed.ac.uk/projects/blizzard/2013/lessac_blizzard2013/license.html), sem uso comercial); o Piper não impõe licença extra e não há garantia legal ([piper#271](https://github.com/rhasspy/piper/discussions/271)). **Risco para distribuição pública/comercial**: retreinar sem `libritts_r`/`lessac` |
| [Kokoro-82M](https://huggingface.co/hexgrad/Kokoro-82M) + vozes `pf_dora`, `pm_alex`, `pm_santa` (+ mistura com as demais vozes como pseudo-locutores) | positivos e adversariais TTS | Apache-2.0 | fonemização pt-BR via espeak-ng (GPL-3.0, ferramenta) |
| [MLS Portuguese](https://huggingface.co/datasets/facebook/multilingual_librispeech) (24 tarballs do train) | fala negativa pt-BR/pt-PT (audiolivros) | CC BY 4.0 | |
| [FLEURS pt_br](https://huggingface.co/datasets/google/fleurs) train | fala negativa pt-BR e fala de fundo no augment | CC BY 4.0 | |
| [MUSAN](https://www.openslr.org/17/) (noise, music, speech) | ruído/música/fala negativos e fundo no augment | CC BY 4.0 (README: só CC sem cláusula NC ou domínio público dos EUA; alguns arquivos podem ser CC BY-SA, ver `LICENSE` de cada subpasta) | partição 80/10/10 por hash do arquivo |
| [MIT Environmental Impulse Responses](https://huggingface.co/datasets/davidscripka/MIT_environmental_impulse_responses) (Traer & McDermott 2016) | reverberação (RIR) | CC BY 4.0 só por fontes secundárias (Silicon Labs MLTK `mit_ir_survey`, mirror `hashdoa`); página oficial do McDermott Lab omissa (só citação) e card do HF "unknown" | atribuir/citar o paper; para distribuição pública, trocar por RIR sintética (pyroomacoustics, MIT) ou fonte com licença explícita |

Negativos difíceis TTS do v5 (`hard`, `gen_v5.sh`): 12.000 clipes de treino e 600 de validação
(Piper, Piper multi-locutor e Kokoro) mais 800 de teste com o `say` do macOS, gerados de
`HARD_NEGATIVE` do `gen_tts.py` (pares mínimos em torno de "lume"/"volume", "oi, Luma", "oi, Lula"…;
"oi, lumi" fica como positivo). As vozes/licenças são as mesmas das linhas acima.

## Privados do usuário (v5, issue #91) — uso pessoal, não redistribuível

Mídia e voz do próprio usuário, usadas **só para treinar/avaliar o modelo de voz dele**, em
`$WW_DATA` (fora do git). Não redistribuir o áudio. Um modelo treinado com isto é para o app
pessoal; se um dia for publicado/distribuído (sobretudo comercialmente), rever as implicações de
direitos da mídia (filmes/séries/TV) e trocar por fontes permissivas.

| Fonte | Como foi obtida | Volume | Uso |
| --- | --- | --- | --- |
| Biblioteca do **Jellyfin** do usuário (Home Assistant): filmes e séries com áudio pt-BR/pt, inglês e japonês | `ha_media_probe.sh` (lista faixas; `HA_HOST`/`JELLYFIN_CONTAINER`/`JELLYFIN_MEDIA_DIRS` em `$WW_DATA/ha.env`, fora do git) + `ha_media_extract.py` (trechos de 6 min sorteados com seed 91; plano de títulos/faixas em `$WW_DATA/ha_media/plan.tsv`, fora do git; `jellyfin-ffmpeg` no container via SSH, WAV 16 kHz mono pela saída padrão, nada gravado no HA) | treino: 29 trechos (~2,9 h; 18 pt, 6 en, 5 ja); teste held-out: 8 trechos (~48 min; títulos **disjuntos**) | fala/TV negativa longa, fundo do augment e mineração de hard negatives (só treino); teste só avaliação |
| **Dispatcharr** do usuário (Home Assistant): canais de TV ao vivo pt-BR | `ha_tv_record.sh` (ffmpeg no container do Dispatcharr pelo proxy interno, 5 min por canal; `HA_HOST`/`DISPATCHARR_CONTAINER`/`DISPATCHARR_M3U_URL` em `$WW_DATA/ha.env` e canais em `$WW_DATA/ha_tv/channels.tsv`, fora do git) | treino: 3 canais (~15 min); teste held-out: 1 canal (5 min; 2 outros falharam na gravação) | idem |
| Voz real do usuário no **A32** (`real/20261226-0931`, coleta guiada do ADR 0027) | `a32_collect.sh` (modo `collect=1` do app; exige `ANDROID_SERIAL` no ambiente) + `real_prepare.py` | treino: 68 "oi, lume" (p1, p3, p4 sem os bipes 1 e 10, p5), 20 "hey jarvis" (j1, j6), 8 min de fala/TV (inícios de n1/n3); **teste held-out**: p2 (1 m), p6 (TV), j2, n2 inteira, finais de n1/n3 | positivos/negativos reais de treino; teste sem vazamento |
| 20 falas do gravador do celular (`real/20261226-voz-manual`) | gravador do A32, convertido com ffmpeg | 10 perto + 10 a ~1 m | **só teste externo** |

Os identificadores pessoais usados para produzir estes dados (serial do aparelho, host/containers/
URLs internos, nomes de canais e títulos, plano de extração) **não estão no repositório**: ficam em
`$WW_DATA/private_sources.md`, `$WW_DATA/ha.env`, `$WW_DATA/ha_media/plan.tsv` e
`$WW_DATA/ha_tv/channels.tsv` (fora do git). Os scripts leem essa configuração do ambiente/arquivos
privados e não têm valores pessoais embutidos.

## Só avaliação (não entra nos pesos, não é distribuído)

| Fonte | Uso | Licença |
| --- | --- | --- |
| Vozes pt_BR do `say` do macOS (Luciana, Eddy, Flo, Reed, Rocko, Sandy, Shelley, Grandma, Grandpa) | positivos, adversariais e negativos difíceis (`hard`) de teste de um motor que o modelo nunca viu | licença do macOS; uso local de avaliação |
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

## Modelo distribuído no app (v3, issue #90)

O run v3 (treinado só com as fontes de **Treino** acima, sem dados do usuário) vai no APK como
`oi_lume_v3.tflite`, Apache-2.0, com as atribuições CC BY 4.0 em
`app/src/main/assets/licenses/MicroWakeWord-oi-lume-NOTICE.txt`. Pendências antes de distribuição
pública/comercial (o app é privado, teste interno): a base `lessac` da voz `libritts_r` é de uso só
em pesquisa (retreinar sem ela) e as RIR do MIT têm CC BY 4.0 apenas por fontes secundárias (usar RIR
sintética ou fonte com licença explícita). Os fixtures de teste do app (`app/src/androidTest/assets/wake/`) são clipes
Kokoro do split de validação, nunca usados no treino.
