# Design System e fluxo de design

Este documento define como o design do app é aplicado, verificado e documentado.

## Regra principal

**Todo o app usa somente tokens e componentes do Design System.** Fora da camada do Design System não pode haver cores, tipografia, espaçamentos/tamanhos, raios/formas ou movimento hardcoded.

### Camada do Design System

- Pacote: `com.tiago.androidassistant.ui.designsystem`
- Diretório: `app/src/main/java/com/tiago/androidassistant/ui/designsystem/`
- É o único lugar onde tokens crus podem existir: definições de cor (`Color(0x...)`, `Color.*`), dimensões (`.dp`, `.sp`), tipografia (`TextStyle`, `FontFamily`, `FontWeight`, `Typography`), formas (`RoundedCornerShape`, `CircleShape`), movimento (`tween`, `spring`, `Easing`, `durationMillis`) e construção de tema (`MaterialTheme(...)`, `darkColorScheme`/`lightColorScheme`).
- O Design System expõe tokens e componentes para o resto do app. Telas devem consumir esses tokens/componentes; não acessar `MaterialTheme.colorScheme`, `MaterialTheme.typography` ou `MaterialTheme.shapes` diretamente fora da camada.

Convenção de nomes sugerida para os tokens (a implementação do Design System define a API final):

- cores: `AppTheme.colors.*` (superfícies, texto, ações, estados, erro etc.)
- tipografia: `AppTheme.typography.*`
- espaçamento/tamanhos: `AppTheme.spacing.*` / `AppTheme.sizes.*`
- raios/formas: `AppTheme.shapes.*`
- movimento: `AppTheme.motion.*` (durações, easings e specs)

### Legado em migração

As telas atuais foram escritas antes do Design System e ainda usam `MaterialTheme.*`, `.dp` e algumas cores cruas. Elas estão listadas em `config/design-system-baseline.txt`, com a contagem máxima de violações por regra e por arquivo:

- a baseline é temporária: existe só para o check passar enquanto a migração não acontece;
- qualquer uso novo em arquivo legado acima da contagem, ou em arquivo novo, falha;
- ao migrar uma tela para o Design System, reduza ou remova a entrada correspondente (entradas desatualizadas também falham, para a allowlist não apodrecer);
- o objetivo é esvaziar a baseline conforme as telas forem migradas.

## Guardrail automatizado

O linter é o teste `DesignSystemGuardrailTest` (`app/src/test/java/com/tiago/androidassistant/designguard/`), executado pelo Gradle.

- `mise run design-check` roda apenas o guardrail.
- `mise run check` roda testes JVM (inclui o guardrail), `assembleDebug` e `lintDebug`; é o comando usado no CI.
- No CI, o workflow `.github/workflows/design-guardrails.yml` roda `mise run design-check` em PRs e pushes.

O que ele verifica fora de `ui/designsystem` (ignorando comentários, strings e imports):

| Regra | Detecta |
| --- | --- |
| `color-literal` | `Color(0x...)`, `Color(...)` |
| `color-static` | `Color.Black`, `Color.White`, `Color.Transparent` etc. |
| `dimension-literal` | `16.dp`, `12.sp`, `Dp(...)`, `TextUnit(...)` |
| `typography` | `TextStyle(...)`, `Typography(...)`, `fontFamily =`, `FontFamily.*`, `FontWeight.*`, `fontSize =`, `letterSpacing =`, `lineHeight =` |
| `shape` | `RoundedCornerShape(...)`, `CutCornerShape(...)`, `CircleShape`, `GenericShape(...)` |
| `motion` | `tween(...)`, `spring(...)`, `keyframes(...)`, `repeatable(...)`, `snap(...)`, `AnimationSpec`, `Easing...`, easings nomeados, `durationMillis =`, `animationSpec =`, `300.milliseconds`/`300.seconds` |
| `material-theme-direct` | `MaterialTheme.colorScheme`, `MaterialTheme.typography`, `MaterialTheme.shapes` |
| `theme-construction` | `MaterialTheme(...)`, `darkColorScheme(...)`, `lightColorScheme(...)`, `dynamicDarkColorScheme(...)`, `dynamicLightColorScheme(...)` |

Para atualizar a baseline depois de uma migração, rode o guardrail: a falha mostra a baseline sugerida com as contagens atuais; copie as linhas atualizadas para `config/design-system-baseline.txt` (nunca adicione contagens para código novo).

## Previews do Compose e prints no PR

Toda PR que mexe em tela (layout, componente, tema, estado visual) precisa mostrar como ficou. O combinado é anexar prints das previews do Compose no corpo do PR.

Como gerar:

1. Adicione ou atualize `@Preview` composables da tela/componente usando os tokens do Design System e dados de exemplo representativos. Prefira manter as previews junto da tela (ou em arquivo `*Preview.kt` no mesmo pacote) e cubra estados relevantes (vazio, carregando, erro, conversa etc.) e tema claro/escuro quando a mudança afetar cores.
2. No Android Studio, abra a preview, use o modo interativo se precisar e renderize no tamanho de dispositivo desejado.
3. Capture a imagem da preview (botão de screenshot da preview ou captura da janela) em PNG/WebP.
4. No PR, preencha a seção **Prints das previews** do template colando/arrastando as imagens com uma legenda curta (tela, estado, tema). Se a mudança não altera telas, marque que não se aplica.

As previews fazem parte do código e passam pelo mesmo guardrail: nada de cores/dimensões hardcoded nelas.

## Fluxo de documentação de design

- **Antes de implementar**: propostas e explorações visuais podem ficar em `docs/design-proposals/` (HTML/imagens) ou em `docs/design/`. Registre a decisão e o racional.
- **Ao implementar**: atualize `docs/design/README.md` ou crie um documento em `docs/design/` quando a mudança introduzir tokens/componentes novos, alterar padrões de layout/navegação ou definir estados de tela. Linke o documento no PR.
- **No PR**: anexe os prints das previews (obrigatório para telas) e descreva decisões de design tomadas; a revisão de design acontece nos prints antes do merge.
- **Ao migrar telas para o Design System**: atualize a documentação da tela/tokens e reduza a baseline em `config/design-system-baseline.txt`.
