# Documentos legais

- [privacy-policy.md](privacy-policy.md): **Política de Privacidade** (fonte). Mantenha-a fiel ao que o app faz; qualquer mudança em dados, permissões, rede ou Sentry atualiza este arquivo e a data de vigência.
- `privacy-policy.html`: página autocontida (sem recursos externos), gerada do `.md`. É o que se publica; a Play Console pede uma URL de página, então não é necessário PDF.
- `build-html.py`: gerador do HTML.

Antes de publicar, preencha os campos em destaque no `.md`: `[NOME LEGAL DO RESPONSÁVEL]`, `[E-MAIL DE CONTATO]` e `[CONFIRMAR PRAZO NO PROJETO SENTRY]` (retenção configurada no Sentry).

## Manter o HTML em sincronia

Edite só o `privacy-policy.md` e regenere (Python 3, sem dependências):

```bash
python3 docs/legal/build-html.py          # grava privacy-policy.html
python3 docs/legal/build-html.py --check  # falha se o HTML estiver desatualizado
```

O conversor cobre o subconjunto de Markdown usado no documento (títulos, parágrafos, listas, tabelas, negrito, código e links). Commite o `.md` e o `.html` juntos.

## Publicar no GitHub Pages

1. **Settings → Pages → Build and deployment → Source: Deploy from a branch**, branch `main`, pasta `/docs`.
2. Aguarde o deploy. URL da página:
   `https://tiheat.github.io/lume-android-assistant/legal/privacy-policy.html`
3. Use essa URL na Play Console (**Política do app → Política de Privacidade**) e na ficha da loja.

O `docs/.nojekyll` desliga o Jekyll para servir os arquivos como estão.
