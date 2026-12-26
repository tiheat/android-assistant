# Instruções do projeto

## Design System (obrigatório)

- **Todo o app usa somente tokens e componentes do Design System.** É proibido usar cores, tipografia, espaçamentos/tamanhos, raios/formas ou movimento hardcoded fora da camada do Design System.
- A camada do Design System é o pacote `com.tiago.androidassistant.ui.designsystem` (diretório `app/src/main/java/com/tiago/androidassistant/ui/designsystem/`). Tokens crus (`Color(0x...)`, `Color.*`, `.dp`/`.sp`, `TextStyle`/`FontFamily`/`FontWeight`, `RoundedCornerShape`/`CircleShape`, `tween`/`spring`/`Easing`, `darkColorScheme`/`lightColorScheme`/`MaterialTheme(...)`) só podem existir dentro dessa camada.
- Telas e demais arquivos Compose usam os tokens/componentes expostos pelo Design System (ex.: `AppTheme.colors`, `AppTheme.typography`, `AppTheme.spacing`, `AppTheme.shapes`, `AppTheme.motion`), nunca `MaterialTheme.colorScheme`, `MaterialTheme.typography` ou `MaterialTheme.shapes` diretamente.
- Ao criar ou alterar telas, componentes e previews, siga `docs/design/README.md`.
- O guardrail automatizado roda em `mise run design-check` e faz parte de `mise run check` (teste `DesignSystemGuardrailTest`). Ele falha para qualquer uso hardcoded fora de `ui/designsystem`, inclusive em arquivos novos ou em arquivos legados que ganhem usos além da baseline.
- `config/design-system-baseline.txt` é uma allowlist temporária **apenas** das telas/tema legados que serão migrados na implementação do Design System. Nunca aumente uma contagem da baseline para acomodar código novo; ao migrar uma tela, reduza ou remova a entrada. Entradas desatualizadas também falham no check.

## Prints de previews em PRs

- PRs/MRs que alteram telas (layout, componentes, tema, estados visuais) **precisam incluir prints das previews do Compose** no corpo do PR, para combinarmos o design antes do merge.
- Use o template `.github/pull_request_template.md`. Adicione/atualize `@Preview` composables da tela usando os tokens do Design System (e dados de exemplo), renderize no Android Studio e anexe as imagens na seção de prints do PR. Inclua tema claro/escuro ou estados relevantes quando a mudança afetar esses casos.
- Se a mudança não altera telas, marque na checklist que prints não se aplicam.

## Documentação e registro de decisões

- **Design:** o fluxo, as convenções e as especificações visuais ficam em `docs/design/README.md`; toda mudança de design (novos tokens/componentes, layout, estados de tela) é documentada lá ou em documento referenciado por ele e linkada no PR.
- **Decisões:** decisões, planos e mudanças de estado relevantes (produto, design, arquitetura, validação no device, pendências) são registrados ou atualizados em `docs/decisions/` **no mesmo PR que os implementam**, com links para código, docs, testes e PRs. A decisão/status de design fica no ADR apontando para o documento de design, sem duplicar a especificação.
- Atualize o ADR correspondente (próximo número ou existente) e o índice/estado atual em `docs/decisions/README.md`, mantendo o registro vivo. Use os status `aprovada`, `validada`, `em andamento` ou `pendente`; marque com `verificar` o que ainda não tem evidência no repo/PR (não use `verificar` como status).
- **Frentes de voz/LLM:** PRs que implementam STT via LiteLLM atualizam o [ADR 0005](docs/decisions/0005-stt.md); PRs de TTS via LiteLLM atualizam o [ADR 0006](docs/decisions/0006-tts.md); ambos atualizam o índice no mesmo PR.
- O `.github/pull_request_template.md` tem o item de checklist deste registro.

## Página de detalhes na Play Store

- Todo PR que muda **design** (UI, telas, ícone/launcher, splash, temas, fluxos visuais) e/ou **funcionalidades/comportamento** do app deve avaliar se a página de detalhes do app na Play Console precisa de atualização: título/nome, descrição curta e completa, ícone 512, gráfico de destaque, screenshots, novidades da versão, categoria, e-mail/site/política de privacidade e declarações relacionadas (ex.: Data safety/segurança de dados quando o comportamento de dados mudar).
- Registre a análise no corpo do PR: o que foi atualizado na Play Console (ou o link/descrição da pendência) ou por que não se aplica.
- O texto da página deve refletir só o que o app faz hoje, sem anunciar recursos não implementados. O app é privado/teste interno.
- A configuração é feita na Play Console (pode ser via MCP do Play Console). PRs de feature de voz/LLM que mudem capacidades ou textos visíveis devem revisar isso também.
- O `.github/pull_request_template.md` tem o item de checklist deste registro.

## Comandos

- `mise run design-check`: guardrail do Design System (rápido, roda só o teste do guardrail).
- `mise run check`: testes JVM (inclui o guardrail), APK de debug e Android lint — validação antes de commitar.
- `mise run test`, `mise run lint`, `mise run build`: tarefas individuais.
- `mise run e2e-smoke` / `e2e-full` / `e2e-device` / `e2e-lifecycle` / `release-smoke`: e2e no emulador/aparelho conectado (catálogo e roteiro em `docs/e2e-roteiro-device.md`, estratégia no ADR 0017).

## Testes e2e

- Toda classe em `app/src/androidTest` tem exatamente uma categoria de classe (`@Smoke`, `@Full` ou `@DeviceOnly`, em `e2e/Categories.kt`); cenário novo ganha ID (`v11_…` → `V-11`) e linha no catálogo de `docs/e2e-roteiro-device.md`. `E2eCatalogTest` (JVM) cobra os dois.
- Fakes entram pelo `TestHooks` (só em `src/debug`; o de `src/release` é constante). Não crie outro ponto de injeção em `src/main` nem use reflexão no `AppContainer`.
- Testes não usam LLM real nem segredos (LLM é o `FakeLlmServer`) e não gravam as configurações do usuário; o que precisar mudar (ex.: sempre ouvindo) é salvo e restaurado.

## Issue antes de código e skill de desenvolvimento

- **Todo bug ou feature abre uma issue no GitHub (`tiheat/lume-android-assistant`) antes da implementação**, depois de checar duplicadas. O PR a referencia (`Fixes #N`/`Refs #N`) e a issue é atualizada com a validação e fechada ao concluir.
- **Carregue a skill `desenvolver-lume`** (`.opencode/skills/desenvolver-lume/SKILL.md`) no início de qualquer trabalho neste repositório; ela traz o fluxo completo (issue, ADR, Design System, validação, PR, release).
- Exceção: docs/chore pequenos podem não abrir issue (ou referenciar uma existente), conforme a skill.
