# ADR 0023 — Ícone do launcher acompanha o tema (Creme, Maré, Lavanda, Floresta)

- **Status:** em andamento (implementado na branch `feat/icone-por-tema`; JVM e instrumentado no
  emulador API 30 verdes; atualização visual do launcher e A32 `verificar`)
- **Registrado em:** 24/12/2026
- **Evidências:** [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml),
  [LauncherIcon.kt](../../app/src/main/java/com/tiago/androidassistant/launcher/LauncherIcon.kt),
  [AssistantApplication.kt](../../app/src/main/java/com/tiago/androidassistant/AssistantApplication.kt),
  [LauncherIconTest](../../app/src/test/java/com/tiago/androidassistant/launcher/LauncherIconTest.kt),
  [LauncherIconDeviceTest](../../app/src/androidTest/java/com/tiago/androidassistant/launcher/LauncherIconDeviceTest.kt)
  (V-14 em [e2e-roteiro-device.md](../e2e-roteiro-device.md)),
  [design](../design/README.md#ícone-do-launcher-por-tema)

## Contexto

O [ADR 0021](0021-rebrand-lume.md) fixou o ícone no tema Creme porque o launcher não conhece o tema
do app. O Android permite trocar o ícone em runtime com `activity-alias` + `PackageManager`.

## Decisão

1. **Um ícone por tema, só claro.** Mesmo desenho (carinha), cores da paleta clara do tema. Sem
   variante escura: o launcher não segue o modo claro/escuro do app e o ícone claro funciona em
   qualquer papel de parede; no Android 13+ o ícone temático usa o `monochrome`, único e comum aos
   temas. Logo, **não há tratamento de mudança do modo claro/escuro do sistema**.
2. **Quatro `activity-alias` LAUNCHER** (`LauncherCreme` habilitado de fábrica; Maré, Lavanda e
   Floresta desabilitados), todos para a `MainActivity`, que deixa de ser LAUNCHER (intents
   explícitos de notificação/painel/testes não mudam). `roundIcon` aponta para o mesmo adaptativo.
3. **Sincronização** (`LauncherIconSync`): liga o alias do tema, depois desliga os outros
   (idempotente, converge de estado inconsistente), com `DONT_KILL_APP`. `AssistantApplication`
   coleta o tema salvo (`appearance.themeId`) em segundo plano: cobre primeiro launch/upgrade
   (manifest = Creme; tema salvo diferente é aplicado no primeiro start do processo), boot (processo
   novo) e troca em runtime, sem acoplar à tela de Configurações. Falha ao aplicar é ignorada (mantém
   o ícone atual).
4. **Fora do tema:** splash (tema estático, antes do DataStore), ícone de notificação
   (monocromático) e arte da Play Store 512 px, que seguem Creme.

## Consequências

- O launcher pode demorar a atualizar o ícone e alguns (OEMs) podem fechar a tarefa ou mostrar o
  ícone antigo por instantes ao trocar; não mata o processo do app (`DONT_KILL_APP`).
- Atalhos fixados na tela inicial para o alias antigo podem sumir quando ele é desabilitado
  (comportamento do Android); `verificar` no A32.
- `mise run e2e-*`/scripts que usam `am start` com a `MainActivity` por nome continuam valendo;
  os que dependiam de `MAIN/LAUNCHER` resolvem para o alias habilitado.

## Validação

- JVM: `LauncherIconTest` (tema→alias, ordem ligar/desligar, convergência, `follow`, manifest).
- Instrumentado (emulador API 30, `LauncherIconDeviceTest#v14_…`): troca pelos quatro temas,
  resolve de MAIN/LAUNCHER devolve só o alias do tema, tema original restaurado.
- Pendente (`verificar`): atualização visual do launcher e atalhos fixados no A32 (One UI);
  prints do launcher real.
