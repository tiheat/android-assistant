# Validação manual no aparelho (Galaxy A32)

Passo a passo do que **não é teste automatizado**: o uso real do app no aparelho, com o LiteLLM de
verdade, áudio e ambiente reais, memória e bateria. Não faz parte do e2e: o e2e só tem cenários
automatizados (`@Smoke`, `@Full`, `@DeviceOnly` e scripts de host), catalogados em
[e2e-roteiro-device.md](e2e-roteiro-device.md) e cobrados pelo `E2eCatalogTest`. Aqui é um
checklist humano; o resultado vale como evidência registrada (seção 7), não como check do CI.

A skill de usuário `validar-aparelho` (`~/.config/opencode/skills/validar-aparelho/SKILL.md`)
conduz um agente por este roteiro junto com você.

**Quando fazer:** antes de distribuir um release; depois de mudanças em voz (wake word, captura,
STT, TTS), LLM/rede, serviço/ciclo de vida, painel do assistente ou desempenho; quando um ADR
tiver item `verificar` que depende do aparelho.

## 1. Preparação do aparelho

1. **Depuração USB:** Opções do desenvolvedor → Depuração USB ligada; conecte o cabo e aceite a
   chave do Mac.
2. **No Mac**, na raiz do repositório:

   ```bash
   adb devices -l                    # anote o serial do A32 (model:SM_A325…)
   export ANDROID_SERIAL=<serial>
   mise run deps && mise run device-models   # AAR nativo e modelos (~114 MB, uma vez)
   mise run install                  # APK debug por cima (mesma assinatura: dados ficam)
   ```

   Se o app instalado tiver outra assinatura, desinstale antes (perde dados e configurações).
3. **Bloqueio de tela:** para os itens que usam a tela bloqueada (MA-07, MA-09), mantenha um
   bloqueio de **Deslizar** ou PIN. Com PIN, fique com o aparelho na mão: o app não destrava PIN.
   Para rodar a suíte automatizada antes (seção 2), siga o que o
   [roteiro do e2e](e2e-roteiro-device.md#roteiro-no-galaxy-a32) diz sobre PIN.
4. **Volume e ambiente:** volume de mídia audível (≈ 60%), Não perturbe desligado, ambiente
   silencioso para os itens de voz; para MA-02 (falsos positivos), um ambiente com conversa ou TV.
5. **Rede:** Wi-Fi não medido (o download automático de modelos não roda em rede medida).
6. **Logs ao vivo** num segundo terminal:

   ```bash
   adb logcat -v time -s Assistant AssistantService ListeningRestore E2E
   ```

## 2. Antes: a suíte automatizada no aparelho

O manual não substitui o automatizado. Rode antes (detalhes no
[roteiro do e2e](e2e-roteiro-device.md#roteiro-no-galaxy-a32)):

| Comando | O que cobre |
| --- | --- |
| `mise run e2e-device` | tudo menos o que só o emulador cobre + D-01/D-02 (áudio real: fale quando o log pedir `>>> FALE AGORA`) + ciclo de vida C-01..C-04 |
| `REAL_REBOOT=true mise run e2e-lifecycle` | C-05, reboot real (desbloqueie quando o aparelho ligar) |
| `mise run release-smoke` | R-01..R-04 com o APK release assinado com a chave de debug; depois `mise run install` volta ao debug |

Anote o resultado (`BUILD SUCCESSFUL`, `Ciclo de vida: 0 falha(s)`, `R-0x PASS`) no registro.
No aparelho sem root, C-04 sai `SKIP` (o boot simulado precisa de root; o reboot real é o C-05) e
C-02 pode sair `SKIP` se o `run-as` não conseguir matar o processo nessa versão do Android
(`kill: unknown pid`, visto no emulador API 30); os dois rodam com root no emulador do CI.

## 3. Configurar o app

1. Abra o app → **Configurações** (engrenagem): URL base do LiteLLM (`https://host`, com ou sem
   `/v1`, em release; `http://host:4000` só em build debug, com aviso de cleartext), modelo, API
   key (opcional, fica cifrada) e system prompt. **Testar conexão** deve responder.
2. Em **Transcrição da fala**, escolha a opção a validar (no aparelho ou **LiteLLM**, modelo
   `openai/gpt-transcribe`) e toque **Testar transcrição** → "Transcrição OK"; **Salvar**.
3. Em **Voz**, escolha a voz a validar (Android ou LiteLLM).
4. **Iniciar escuta** → permita microfone e notificações. Na 1ª vez aparece "Preparando a voz ·
   N%" (Wi-Fi), depois "Carregando a voz" e "Ouvindo “oi, Lume” (com o selo **Experimental**)". A notificação mostra o estado
   e tem **Parar**.
5. Assistente padrão (Android 12+): Configurações do app → **Escolher assistente digital** →
   *Lume*.

Sem LiteLLM à mão, um servidor OpenAI-compatible local com SSE e
`adb reverse tcp:8765 tcp:8765` (URL base `http://127.0.0.1:8765`, **só build debug**) serve para
o caminho inteiro. Em release a URL precisa ser `https://` (ex.: LiteLLM atrás de proxy TLS ou
Tailscale Serve); `http://` é recusado com "HTTP sem criptografia não é permitido. Use uma URL
https://.".

## 4. Checklist com o LiteLLM real

Marque PASS, FAIL ou N/A em cada item e anote o que viu (texto do aviso, horário, print). A coluna
"e2e" aponta o cenário automatizado que cobre o mesmo comportamento com fakes. Quando o app tenta
de novo e quando não tenta: [ADR 0020](decisions/0020-politica-de-retry.md). Atualização do app
e processo morto (C-01, C-02) não entram aqui: o `mise run e2e-device` da seção 2 já roda os dois
no aparelho; confira só o resultado deles em `app/build/e2e-artifacts/lifecycle.txt`.

| Item | Como | Esperado | e2e |
| --- | --- | --- | --- |
| MA-01 | Tela principal → Iniciar escuta → "oi, Lume, qual a previsão do tempo amanhã?" | bipe; "Ouvindo você…" → "Escrevendo o que você disse…" → "Pensando na resposta…" → "Falando…"; transcrição na tela, resposta falada, volta a "Tô te esperando!" | V-01 |
| MA-02 | Fale frases parecidas ("oi, Luma", "o lume", "volume", "boi lume") e deixe a TV ligada 5 min | nada deveria disparar; o v3 experimental **dispara em parte das frases parecidas** (ADR 0027): anote cada falso positivo com horário | V-02, D-02 |
| MA-03 | "oi, Lume" e fique calado | ~6 s depois: tom de erro e "Não ouvi nenhum comando." | V-05 |
| MA-04 | "oi, Lume" + uma frase de ~15 s sem pausas longas | transcrição inteira num comando | V-07 |
| MA-05 | Durante uma resposta longa, aperte o botão de assistente (segurar Home/gesto) | a fala para e já escuta o novo comando | V-09 |
| MA-06 | Durante a resposta, **Cancelar** na notificação | fala para e volta a escutar | S-02 |
| MA-07 | Escutando, apague a tela; "oi, Lume, o que eu perguntei antes?" | painel acende sobre o bloqueio; a resposta **não** conhece a conversa de antes | S-05 |
| MA-08 | Durante a resposta, dê play numa música (Spotify/YouTube) | a fala para; depois da música a escuta segue | S-06 |
| MA-09 | Com o app fechado e depois com a tela bloqueada, segure o botão/gesto de assistente | o painel abre, bipa e ouve o pedido sem "oi, Lume"; ao terminar, a notificação some | S-12 |
| MA-10 | Durante uma ligação real, "oi, Lume, que horas são?" | resposta só na tela, sem voz; aviso de áudio ocupado | S-07 |
| MA-11 | Escutando, abra o gravador de voz e grave 10 s; feche | sem crash; a wake word volta a funcionar ao fechar o gravador (se não voltar, anote) | S-08, S-10 |
| MA-12 | No LiteLLM, ponha `max_budget` baixo na chave e esgote | "Orçamento de uso do LLM esgotado…" (não "tente em instantes") | L-05 |
| MA-13 | Várias perguntas rápidas com `rpm_limit` baixo na chave | o app tenta de novo uma vez (com `Retry-After` longo, "Tentando de novo…" na tela e falado); se o limite persistir, "Limite de uso do servidor atingido…" | L-06, L-16 |
| MA-14 | Desligue o Wi-Fi no meio de uma resposta / com o servidor fora | no meio da resposta: sem nova tentativa, parcial marcado e "Erro do LLM: Falha de rede…"; servidor fora: uma nova tentativa e depois o mesmo aviso; volta a escutar e, ao religar, o próximo turno funciona | L-03, L-12 |
| MA-15 | Escutando, troque o modelo nas Configurações e pergunte de novo | a próxima resposta já vem do novo modelo, sem reiniciar a escuta | V-10 |
| MA-16 | **Parar** na notificação | serviço encerra, notificação some, microfone solto (indicador verde apaga) | S-01 |
| MA-17 | Ouça 3 respostas com cada estilo de voz configurado | voz natural em pt-BR, sem ler markdown/emoji/links, pausas aceitáveis entre trechos | T-02, T-03 |
| MA-18 | Celular bloqueado (PIN + biometria), painel pela wake word: "oi, Lume, acende a luz da cozinha" | fala "Preciso que você desbloqueie o celular para …"; o bouncer aparece sobre o painel; desbloqueie pela digital → a luz acende sem nova pergunta e o Lume confirma em voz ([ADR 0026](decisions/0026-ferramentas-agente-fases-3-4.md)) | JVM (`AssistantControllerTest`) |
| MA-19 | Igual ao MA-18, mas cancele o bouncer (voltar) | "Tudo bem, não vou fazer."; nada muda na casa | JVM |
| MA-20 | Igual ao MA-18, mas feche o painel e desbloqueie pela tela de bloqueio em até 2 min | a retomada roda pelo `ACTION_USER_PRESENT`; depois de 2 min sem desbloquear (ou apagando a tela) o pedido some com a nota no painel | JVM |
| MA-21 | Desbloqueado: "oi, Lume, executa o script de teste sensível" (script `lume_sensivel` inofensivo no HA) | "Posso executar o comando …? Diga sim ou não."; o microfone reabre ~0,3 s depois da fala, sem wake word; "sim" executa, "não"/silêncio de 5 s/frase longa responde "Tudo bem, não vou fazer." e não executa; o eco da pergunta não confirma | JVM |
| MA-22 | Desbloqueado: "oi, Lume, desliga a luz da sala" | executa direto, sem pergunta (escrita reversível) | JVM |

## 5. Memória e bateria

```bash
# Memória escutando (PSS total em KB): com a escuta ligada há 1 min e depois de um turno
adb shell dumpsys meminfo com.tiago.lume | grep -E "TOTAL PSS|TOTAL:"

# Bateria: bateria > 50%, fora da tomada. Zere, deixe 1 h escutando com a tela apagada e leia
adb shell dumpsys batterystats --reset
#   ... 1 h depois ...
adb shell dumpsys batterystats --charged com.tiago.lume \
  | grep -iE "Estimated power use|Uid u0a|wake lock|cpu:" | head -40
```

Referência de memória: o teto `device` de
[metrics-baseline.json](../app/src/androidTest/assets/e2e/metrics-baseline.json). Anote PSS (KB) e
mAh estimados; a bateria não tem teto: compare com a última medição registrada.

## 6. Diagnóstico da wake word com áudio real

Quando MA-01/MA-02 falham (não detecta ou dispara à toa): `files/diag/wake.conf` com
`dump=1`/`collect=1` grava o áudio da janela do KWS; `mise run wake-diag-pull` puxa e
`mise run wake-score` mostra os scores (ver [ADR 0004](decisions/0004-wake-word.md)).

## 7. Registrar evidências e resultados

1. Junte os artefatos: `app/build/e2e-artifacts/` (logcat, `metrics.txt`, `lifecycle.txt`,
   `release-smoke.txt`) da seção 2, o logcat da sessão manual
   (`adb logcat -d -v time > validacao-<data>.txt`), prints/gravação de tela dos itens que
   falharam (`adb exec-out screencap -p > item.png`) e as medições da seção 5.
   **Não** anexe chaves, URLs privadas do LiteLLM nem conversa pessoal; corte do log o que tiver.
2. Comente no PR (ou na issue da frente) com este modelo:

   ```markdown
   ### Validação manual no aparelho — <data>
   - Aparelho: Galaxy A32, Android <versão>; app <versionName> (`<git sha>`), build debug|release
   - LLM: <modelo>; STT: aparelho|LiteLLM; voz: Android|LiteLLM <estilo>
   - Automatizados: e2e-device <resultado>; C-05 <resultado>; release-smoke <resultado>
   - Checklist: MA-01 PASS · MA-02 PASS (0 falsos positivos em 5 min) · MA-03 … · MA-17 …
   - Memória: PSS escutando <KB>, depois do turno <KB> (teto device <KB>)
   - Bateria: <mAh>/h com a tela apagada (anterior: <mAh>/h em <data>)
   - Falhas e observações: <item, o que aconteceu, horário, anexo>
   ```
3. Atualize o ADR da frente (ex.: [ADR 0017](decisions/0017-testes-e2e-ci.md),
   [ADR 0006](decisions/0006-tts.md)) e o índice em [decisions/README.md](decisions/README.md) no
   mesmo PR: o que tinha `verificar` e passou vira evidência com link para o comentário; falha
   vira pendência ou issue.
