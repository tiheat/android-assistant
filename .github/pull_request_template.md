## Resumo

<!-- O que muda e por quê. -->

## Issue vinculada

<!-- Todo bug/feature tem issue aberta antes do código. Use `Fixes #N` (fecha ao mergear) ou `Refs #N`. -->

Fixes #

- [ ] Issue vinculada acima (`Fixes #N`/`Refs #N`)
- [ ] Não se aplica (docs/chore pequeno sem issue; motivo: )

## Prints das previews do Compose

<!-- Obrigatório quando o PR altera telas (layout, componentes, tema, estados visuais).
     Adicione/atualize @Preview composables usando os tokens do Design System, renderize no
     Android Studio e cole as imagens aqui com legenda (tela, estado, tema claro/escuro).
     Veja docs/design/README.md. -->

- [ ] Anexei prints das previews do Compose das telas/estados alterados
- [ ] Não se aplica (o PR não altera telas)

| Tela / estado | Tema | Print |
| --- | --- | --- |
|  |  |  |

## Checklist de Design System

- [ ] Usei somente tokens/componentes de `com.tiago.androidassistant.ui.designsystem` (sem `Color(...)`/`Color.*`, `.dp`/`.sp`, `TextStyle`/`FontFamily`/`FontWeight`, raios, movimento ou `MaterialTheme.*` direto fora da camada do DS)
- [ ] `mise run design-check` passa
- [ ] Não aumentei a baseline em `config/design-system-baseline.txt` (se migrei uma tela, reduzi/removi a entrada)
- [ ] Documentei decisões de design em `docs/design/` quando aplicável

## Registro de decisões (docs/decisions)

<!-- Obrigatório quando o PR muda decisão, plano ou estado (produto, design, arquitetura, validação, pendência).
     Atualize o ADR correspondente e o índice/estado atual em docs/decisions/README.md no mesmo PR.
     STT via LiteLLM atualiza o ADR 0005; TTS via LiteLLM, o ADR 0006. Use os status
     aprovada/validada/em andamento/pendente e marque verificar no que ainda não tem evidência. -->

- [ ] Atualizei o ADR correspondente e o índice/estado atual em `docs/decisions/` (status e links)
- [ ] Não se aplica (o PR não muda decisão, plano ou estado)

## Página de detalhes na Play Store

<!-- Revise se o PR (design e/ou funcionalidade) exige mudar a página do app na Play Console:
     textos (título, descrição curta/completa, novidades da versão), ícone 512, gráfico de destaque,
     screenshots, categoria, contatos/política de privacidade e Data safety (se o tratamento de dados mudou).
     O texto deve refletir só o que o app faz hoje. Registre aqui o que atualizou, a pendência (link) ou o motivo de não se aplicar. -->

- [ ] Analisei se o PR exige mudança na página de detalhes do app na Play Console
- [ ] Atualizei a página/registrei a análise (ou não se aplica: motivo)

## Checks

- [ ] `mise run check` (testes JVM + guardrail do Design System + `assembleDebug` + `lintDebug`)
