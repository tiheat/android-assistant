# Mídias da página do app na Play Store (Lume)

Material para a página de detalhes de **Lume – Android Assistant** (`com.tiago.lume`, app privado/teste
interno). O MCP do Play Console só lista imagens e não faz upload: suba os arquivos abaixo à mão.

## Arquivos

| Arquivo | Dimensão / formato | Tamanho | Onde vai na Play Console |
| --- | --- | --- | --- |
| `icon-512.png` | 512×512, PNG 32 bits (RGBA, alfa 100% opaco), quadrado sem cantos arredondados | ~158 KB (máx. 1 MB) | Presença na loja → Listagem principal → **Ícone do app** |
| `feature-graphic-1024x500.jpg` | 1024×500, JPEG sem alfa | ~82 KB (máx. 15 MB) | Listagem principal → **Gráfico de destaque** |
| `screenshots/01-listening.jpg` | 1080×1920, JPEG (9:16) | ~220 KB | Listagem principal → **Capturas de tela do smartphone** |
| `screenshots/02-conversation.jpg` | idem | ~200 KB | idem |
| `screenshots/03-appearance.jpg` | idem | ~250 KB | idem |
| `screenshots/04-assistant.jpg` | idem | ~290 KB | idem |
| `screenshots/05-voice.jpg` | idem | ~270 KB | idem |

Ordem de upload dos screenshots: 01 → 05.

## O que cada screenshot mostra

1. **Escuta** – “Diga ‘Hey Jarvis’”: tela principal ouvindo a wake word (o modo de escuta fica em Configurações, ADR 0033).
2. **Conversa** – pergunta e resposta por voz (“Que horas são em Tóquio?”, dado fictício).
3. **Aparência** – modo claro/escuro/sistema e os 4 temas (Creme, Maré, Lavanda, Floresta).
4. **Escuta** – Configurações → Sistema e permissões: modo de escuta (Desligada, Com o app aberto, Sempre), Parar escuta agora e bateria; assistente padrão logo abaixo (ADR 0033).
5. **Voz** – Configurações → Voz: voz no aparelho ou via LiteLLM e estilos (Lume, Suave, Animado).

Origem: as telas são os previews do Design System em `docs/design/lume-v2/previews/` (540×1200, dados
fictícios, sem URL, chave, rede, e-mail ou notificação reais), compostos num canvas 1080×1920 com
moldura de aparelho, fundo e fonte Nunito do Lume. Os previews são ampliados ~1,2× (ficam um pouco
menos nítidos que uma captura nativa). A tela de **Conexão** (URL/modelo/chave) ficou de fora de
propósito, para não arriscar mostrar endereço ou chave; se quiser, capture-a no emulador com dados
fictícios. O ícone vem de `ic_launcher_background.xml` + `ic_launcher_foreground.xml` (Creme), sem máscara.

## Requisitos conferidos (Play Console Help, dez/2026)

- Ícone: PNG 32 bits, 512×512, ≤ 1 MB, sem cantos arredondados/sombra (a Play aplica a máscara).
- Gráfico de destaque: 1024×500, JPEG ou PNG de 24 bits (sem alfa), ≤ 15 MB.
- Screenshots de telefone: 2 a 8, JPEG ou PNG 24 bits, 320–3840 px por lado, lado maior no máximo
  2× o menor (9:16 atende; para ser elegível a destaque em mais telas, a Play recomenda ≥ 1080 px).
- Sem promessa de recurso inexistente: textos limitam-se a wake word “Hey Jarvis”, voz em português,
  assistente padrão, temas e voz no aparelho/LiteLLM, que existem no app hoje.

## Como subir

1. Play Console → app Lume → **Crescer usuários → Presença na loja → Listagem principal da loja**.
2. Em *Ícone do app* envie `icon-512.png`; em *Gráfico de destaque* `feature-graphic-1024x500.jpg`.
3. Em *Capturas de tela do smartphone* arraste `screenshots/01…05` (nesta ordem) e **Salvar**.
4. Opcional: confira com o MCP do Play Console (listagem de imagens) depois do envio.

## Regenerar

`docs/play-store/src/generate.sh` (macOS + Google Chrome; usa `sips` e Python 3 da stdlib). Fontes em
`src/` (`icon.html`, `feature-graphic.html`, `shot.html`); textos dos screenshots dentro do `generate.sh`.
Troque a tela editando a linha correspondente (nome do preview em `docs/design/lume-v2/previews/`).

## Evidências para declarações da Play Console

- `evidence/foreground-service-microphone/`: vídeo (`lume-fgs-microphone-demo.mp4`), roteiro, scripts de
  gravação/montagem e onde anexar na declaração de serviço em primeiro plano de microfone
  (`FOREGROUND_SERVICE_MICROPHONE`). Veja o [README](evidence/foreground-service-microphone/README.md).
