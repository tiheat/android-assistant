# ADR 0002 — Segredos, identidade e privacidade do projeto

- **Status:** aprovada
- **Registrado em:** 22/12/2026
- **Evidências:** [SecretStore.kt](../../app/src/main/java/com/tiago/androidassistant/data/SecretStore.kt),
  [SettingsRepository.kt](../../app/src/main/java/com/tiago/androidassistant/data/SettingsRepository.kt),
  [AndroidManifest.xml](../../app/src/main/AndroidManifest.xml), histórico Git, `.github/workflows/`

## Contexto

O projeto é pessoal e público em `https://github.com/tiheat/lume-android-assistant` (antes `tiheat/android-assistant`; [ADR 0021](0021-rebrand-lume.md)). O app usa uma API
key opcional para o LiteLLM e é mantido com apoio de sessões de agentes, que lidam com segredos
de infraestrutura (ex.: chaves de API) fora do repositório.

## Decisão

- **Segredos nunca no chat nem no repositório.** Segredos de sessão/agente ficam no
  `openchamber_secret` (mecanismo da máquina/sessão, fora do versionamento); nenhum token, chave
  ou `.env` é colado em conversa, commit, workflow ou doc. O CI de PR/`main` não usa secrets
  ([ADR 0011](0011-ci-e-fluxo-pr.md)); só o build de release manual (`workflow_dispatch`) lê
  secrets opcionais do environment `release` do GitHub Actions (aprovação obrigatória, só a partir
  da `main`) — keystore e Sentry — sem imprimi-los e nunca em PR de fork
  ([ADR 0019](0019-build-de-release.md)). O nome/uso exato do `openchamber_secret` não está
  documentado no repositório — `verificar` na configuração local.
- **API key do app cifrada no aparelho:** `SecretStore`/`AndroidKeystoreSecretStore` usa chave
  AES-256/GCM gerada e guardada no **Android Keystore** (alias
  `android_assistant_settings_key`); o blob persistido é `base64(iv || ciphertext)`, com IV
  aleatório de 12 bytes e tag de 128 bits. A preferência guarda só `api_key_encrypted`; a chave
  em texto puro não é persistida. A tela mostra "Chave salva e criptografada. Deixe em branco
  para manter." Não é usada a biblioteca `EncryptedSharedPreferences`; a exigência é a chave
  cifrada pelo Keystore.
- **E-mail pessoal em todos os commits:** `Tiago Almeida <tiagoalmeidasaj@gmail.com>`, nunca
  e-mail corporativo. No `main` consultado (`0ea5b16`, após o merge do PR #11) o histórico tem
  **10 commits de merge**, todos criados pela interface do GitHub com
  `48189090+tiheat@users.noreply.github.com`, e **25 commits não-merge** com o e-mail pessoal; o
  histórico não contém e-mail corporativo. Commits novos/autorais usam o e-mail pessoal; merges
  feitos pela UI do GitHub ficam com o `noreply` do GitHub.
- **Projeto pessoal, sem GitLab Duo:** o repositório é o GitHub pessoal `tiheat/android-assistant`
  (público) e não usa GitLab Duo.
- **Privacidade no aparelho:** `android:allowBackup="false"`; no assistente padrão o contexto da
  tela fica desligado (`setDisabledShowContext`), sem `AssistStructure`/screenshot
  ([ADR 0008](0008-assistente-painel-continuidade.md)).
- **Privacidade em rede:** release só aceita HTTPS (`usesCleartextTraffic="false"`); cleartext
  fica restrito ao build debug, com aviso na tela ([ADR 0014](0014-https-rede.md)).

## Alternativas e consequências

- Guardar a API key em `SharedPreferences`/DataStore em texto puro não foi adotado; o custo é a
  chave ficar atrelada ao Keystore do aparelho (não sobrevive a desinstalação/limpeza de dados,
  como esperado).
- A chave de API é opcional: endpoints locais sem autenticação funcionam sem ela.
- **Validação:** `SecretStoreDeviceTest` (instrumentado, Android Keystore) foi adicionado no PR #4,
  mas segundo a descrição do PR não foi executado em device naquela validação — `verificar` em
  device.

## Links

- [Validação manual no aparelho](../validacao-manual-aparelho.md) (configurações e checklist com o LiteLLM real)
- [PR #4 — testes de borda (SecretStoreDeviceTest)](https://github.com/tiheat/lume-android-assistant/pull/4)
