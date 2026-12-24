# Documentos legais

- [privacy-policy.md](privacy-policy.md): **Política de Privacidade** (fonte). Mantenha-a fiel ao que o app faz; qualquer mudança em dados, permissões, rede ou Sentry atualiza este arquivo e a data de vigência.
- `privacy-policy.html`: versão autocontida (sem recursos externos) para publicação.
- `privacy-policy.pdf`: impressão do HTML.

Antes de publicar, preencha os campos em destaque: `[NOME LEGAL DO RESPONSÁVEL]`, `[E-MAIL DE CONTATO]` e confirme `[CONFIRMAR PRAZO NO PROJETO SENTRY]` (retenção configurada no Sentry).

## Regenerar HTML e PDF

O HTML é gerado do Markdown por um conversor simples (títulos, parágrafos, listas, tabelas, negrito, código e links). Depois de editar o `.md`, atualize o `.html` e o `.pdf`; o PDF sai do Chrome/Chromium em modo headless:

```bash
google-chrome --headless=new --no-pdf-header-footer \
  --print-to-pdf=docs/legal/privacy-policy.pdf file://$PWD/docs/legal/privacy-policy.html
```

No macOS o binário é `/Applications/Google Chrome.app/Contents/MacOS/Google Chrome`. Sem Chrome: abra o HTML e use **Imprimir → Salvar como PDF**.

## Publicar no GitHub Pages

1. **Settings → Pages → Build and deployment → Source: Deploy from a branch**, branch `main`, pasta `/docs`.
2. Aguarde o deploy. URLs resultantes:
   - página: `https://tiheat.github.io/lume-android-assistant/legal/privacy-policy.html`
   - PDF: `https://tiheat.github.io/lume-android-assistant/legal/privacy-policy.pdf`
3. Use a URL da página na Play Console (**Política do app → Política de Privacidade**) e na ficha da loja.

O `docs/.nojekyll` desliga o Jekyll para servir os arquivos como estão.
