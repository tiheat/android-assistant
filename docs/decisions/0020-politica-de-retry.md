# ADR 0020 — Política de retry de rede/LLM

- **Status:** em andamento (implementada neste PR; validação no aparelho `verificar`)
- **Registrado em:** 23/12/2026
- **Evidências:** [net/RetryPolicy.kt](../../app/src/main/java/com/tiago/androidassistant/net/RetryPolicy.kt),
  [llm/OpenAiChatClient.kt](../../app/src/main/java/com/tiago/androidassistant/llm/OpenAiChatClient.kt),
  [core/AssistantController.kt](../../app/src/main/java/com/tiago/androidassistant/core/AssistantController.kt),
  testes `RetryPolicyTest`, `OpenAiChatClientRetryTest`; relação com o [ADR 0017](0017-testes-e2e-ci.md)
  (decisão 6, `retryOnConnectionFailure=true`) e o [ADR 0003](0003-llm-litellm.md)

## Contexto

O ADR 0017 registrou "sem retry automático" no chat, mantendo só o reenvio do OkHttp. Para rede
móvel e 5xx/429 transitórios do LiteLLM vale uma política única e explícita. Chat completion não é
idempotente (custo, duplicidade): o app só pode repetir quando **nenhuma resposta aproveitável**
chegou. Esta decisão **substitui** a frase "sem retry automático" do ADR 0017 (que não foi editado).

## Decisão

1. **Transporte:** `retryOnConnectionFailure=true` mantido (recupera conexão velha do pool; 1
   reenvio). `connectTimeout` 10 s, keep-alive do pool 60 s; write 15 s, read 60 s.
2. **Chat (app): 1 retry**, só antes de resposta aproveitável:
   falha de conexão sem envio (DNS, recusada, sem rota, connect timeout), HTTP 5xx (exceto 501) e
   429. `Retry-After` (segundos ou data) é respeitado até 10 s; maior que isso, falha na hora; 429
   sem header espera 2 s. Backoff exponencial com jitter, base 1 s, teto 4 s, cancelável, dentro do
   teto da resposta (120 s).
3. **Nunca repete:** read timeout (o servidor pode estar gerando), stream cortado ou erro no meio do
   SSE (texto parcial é mantido), SSE malformado, resposta vazia, 401/403, 400/404, 422
   `budget_exceeded`, outros 4xx e cancelamento do usuário.
4. **Aviso:** "Tentando de novo…" na tela quando a espera passa de 2 s; some no primeiro texto ou ao
   fim do turno. Falado (voz) só se a espera passar de 4 s — **pendente**: exige um ponto de fala de
   aviso no controlador/`AudioCues` (fora desta mudança; hoje só a tela).
5. **Ferramentas e busca web (ainda não existem no app):** ferramenta só executa depois da resposta
   completa e nunca é reexecutada por retry de rede; retry só para ferramenta marcada idempotente
   (escrita: 0 retry); busca web (GET) até 3 tentativas em ~10 s.
6. **STT, TTS e downloads** ficam como estão (reserva no aparelho; backoff do ADR 0012).

## Consequências

- Em 5xx/429 transitório o mesmo turno pode mandar 2 POSTs ao LiteLLM (custo pequeno, aceito).
- `RetryPolicy.None` é o padrão do `OpenAiChatClient` (testes existentes seguem com 1 pedido);
  o `AppContainer` usa `RetryPolicy.Chat`. Cenários e2e com 5xx/429 em `androidTest` passam a ver 2
  pedidos no app real e precisam do ajuste (dono do e2e): `verificar`.
