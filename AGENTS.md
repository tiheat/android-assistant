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

## Documentação de design

- O fluxo e as convenções de design ficam em `docs/design/README.md`. Toda decisão de design (novos tokens/componentes, mudanças de layout, estados de tela) deve ser documentada lá ou em um documento referenciado por ele e linkada no PR.

## Registro de decisões

- Decisões, planos e mudanças de estado relevantes (produto, design, arquitetura, validação no device, pendências) devem ser registrados ou atualizados em `docs/decisions/` **no mesmo PR que os implementa**, com links para código, docs, testes e PRs.
- Atualize o índice/estado atual em `docs/decisions/README.md` junto com o ADR correspondente, mantendo o registro vivo (status `aprovada`, `validada`, `em andamento` ou `pendente`; use `verificar` para o que ainda não tem evidência no repo/PR).

## Comandos

- `mise run design-check`: guardrail do Design System (rápido, roda só o teste do guardrail).
- `mise run check`: testes JVM (inclui o guardrail), APK de debug e Android lint — validação antes de commitar.
- `mise run test`, `mise run lint`, `mise run build`: tarefas individuais.
