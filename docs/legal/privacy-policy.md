# Política de Privacidade do Lume - Android Assistant

**Versão 1.2 · Vigência e última atualização: 26 de dezembro de 2026** (1.2: wake word "oi, Lume" com modelo dentro do app; deixa de baixar modelos do ModelScope e do openWakeWord)

Esta política explica quais dados o aplicativo **Lume - Android Assistant** ("Lume", "app"; identificador `com.tiago.lume`) trata, para quê, para onde eles vão e quais são os seus direitos, conforme a Lei Geral de Proteção de Dados (LGPD, Lei nº 13.709/2018). Ela descreve o que o app faz **hoje**; se isso mudar, esta política é atualizada (seção 13).

## 1. Resumo

- O Lume é um assistente de voz: você diz "oi, Lume", fala um pedido em português e ouve a resposta de um modelo de linguagem (LLM).
- **O Lume não tem servidor próprio nem IA hospedada pelo desenvolvedor.** Quem escolhe o servidor de IA é você, informando a URL do seu servidor LiteLLM (ou outro servidor compatível com a API da OpenAI) nas Configurações.
- **O desenvolvedor não recebe o conteúdo das suas conversas, o seu áudio nem as suas configurações.**
- Não há conta, cadastro, anúncios, analytics próprio nem venda ou compartilhamento de dados para marketing.
- A detecção da palavra de ativação e a detecção de fala acontecem no aparelho. A transcrição também acontece no aparelho por padrão; enviar o áudio do comando ao seu servidor é uma opção que você liga.
- Nos builds de release, o app envia **relatórios técnicos de erros** ao Sentry (seção 6), sem dados pessoais intencionais e nunca com áudio, transcrição, prompt, histórico ou configurações.

## 2. Quem é o responsável (controlador)

O Lume é um projeto pessoal, de código aberto, mantido por **Tiago Almeida Santos** ([github.com/tiheat](https://github.com/tiheat/lume-android-assistant)).

- Responsável pelo tratamento: **Tiago Almeida Santos**
- Contato para privacidade e exercício de direitos: **[home.assistant@tieuil.com.br](mailto:home.assistant@tieuil.com.br)**

Os dados que ficam só no seu aparelho ou vão ao servidor que você configurou não são recebidos pelo desenvolvedor; nesses casos, quem opera o servidor é o responsável pelo tratamento naquele ponto (seção 5).

## 3. Quais dados são tratados

| Dado | Onde é tratado | Observação |
| --- | --- | --- |
| **Áudio do microfone** | No aparelho | O microfone é usado para detectar "oi, Lume" (wake word, modelo dentro do app), recortar o seu comando (detecção de fala, VAD) e, por padrão, transcrevê-lo (Whisper no aparelho). O áudio ambiente **não é gravado em arquivo nem enviado** durante a escuta. |
| **Áudio do comando (opcional)** | Enviado ao **seu** servidor | Só se você escolher **Transcrição da fala → LiteLLM** nas Configurações: o áudio de cada comando, depois da palavra de ativação, vai ao endpoint `/v1/audio/transcriptions` da URL que você configurou. |
| **Texto do comando e da conversa** | Enviado ao **seu** servidor | O texto transcrito ou digitado, o prompt de sistema e até as últimas 10 trocas da conversa vão ao endpoint de chat do servidor que você configurou, para gerar a resposta. |
| **Texto das respostas (opcional)** | Enviado ao **seu** servidor | Só se você escolher a voz do LiteLLM: o texto de cada resposta vai ao endpoint `/v1/audio/speech` para gerar a fala. Por padrão a resposta é falada pelo motor de voz do Android, no aparelho. |
| **Configurações** | No aparelho | URL base, modelo, prompt de sistema, voz, transcrição, tema, modo "Sempre ouvindo" e demais preferências ficam no armazenamento do app. A **API key é cifrada** com uma chave guardada no Android Keystore e não é guardada em texto puro. |
| **Histórico da conversa** | Só na memória do app | Não é gravado no armazenamento. A tela guarda até 100 mensagens e o app envia ao LLM as últimas 10 trocas. O botão **Limpar** zera tudo, e fechar o app também. |
| **Modelos de reconhecimento** | No aparelho | Na primeira escuta o app baixa, por HTTPS, modelos de voz (Whisper tiny e Silero VAD) de GitHub e Hugging Face; o modelo da wake word já vem dentro do app. Esses sites podem ver o endereço IP do aparelho na requisição de download, conforme as próprias políticas. Os modelos ficam no armazenamento do app. |
| **Relatórios técnicos de erro** | Enviados ao **Sentry** (builds de release) | Ver a seção 6. |

O app **não** acessa localização, contatos, calendário, fotos, arquivos pessoais nem identificadores de publicidade. O app desativa o backup do Android (`allowBackup=false`); as configurações não são copiadas para a nuvem do Google.

## 4. Permissões do Android e finalidades

| Permissão | Para que serve |
| --- | --- |
| Microfone (`RECORD_AUDIO`) | Ouvir a palavra de ativação e o seu comando de voz. |
| Serviço em primeiro plano de microfone (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`) | Manter o modo **Sempre ouvindo** funcionando com a tela apagada. O Android mostra uma notificação enquanto o microfone está em uso. É opcional e você liga e desliga na tela principal. |
| Notificações (`POST_NOTIFICATIONS`) | Mostrar a notificação do modo Sempre ouvindo (com o botão Cancelar) e o painel da palavra de ativação. |
| Internet (`INTERNET`) e estado da rede (`ACCESS_NETWORK_STATE`) | Falar com o servidor que você configurou, baixar os modelos e enviar relatórios de erro; saber se a rede é paga/limitada antes de baixar modelos. |
| Rede local (`ACCESS_LOCAL_NETWORK`, Android 17) | Conectar ao seu servidor na rede da sua casa (por exemplo `192.168.x.x` ou `.local`). É pedida apenas quando a URL configurada é da rede local. |
| `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Manter a escuta ativa com a tela apagada, restaurá-la depois de reiniciar o aparelho e pedir isenção da otimização de bateria. |
| `USE_FULL_SCREEN_INTENT`, `SYSTEM_ALERT_WINDOW` (opcional), `TURN_SCREEN_ON` | Abrir o painel do assistente quando a palavra de ativação é dita, inclusive com o aparelho bloqueado. |

O app consulta se existe um motor de síntese de voz instalado (declaração `queries` para `TTS_SERVICE`) apenas para falar as respostas. Se você definir o Lume como **assistente digital** do Android, ele **não** lê o conteúdo da tela nem tira capturas de tela.

## 5. Para onde os dados vão

1. **O servidor LLM que você configurou.** O Lume envia texto (e, se você optar, áudio) para a URL base informada por você, normalmente um servidor LiteLLM na sua casa ou acessado por VPN (como Tailscale), ou um servidor remoto. **Esse servidor não é operado pelo Lume nem pelo desenvolvedor.** Ele pode encaminhar o conteúdo ao provedor do modelo (por exemplo, OpenAI) conforme a sua configuração. A política de privacidade e a retenção desse servidor e do provedor do modelo se aplicam, e a escolha e a responsabilidade por eles são suas.
2. **Sentry** (relatórios técnicos de erro, builds de release), operado por Functional Software, Inc. (Sentry). Política: <https://sentry.io/privacy/>.
3. **Sites de download de modelos** (GitHub, Hugging Face), apenas ao baixar os modelos.
4. **Google Play**, na distribuição do app, conforme a política do Google. O Lume não recebe dados pessoais seus pela Play Store além do que o Google disponibiliza ao desenvolvedor (por exemplo, relatórios agregados e de falhas, se você os permitir).

**Segurança em trânsito:** nos builds de release, o app **só aceita conexões HTTPS** (tráfego em texto puro é bloqueado pelo sistema e recusado pelo app). Redirecionamentos que trocariam `https` por `http` não são seguidos. Conexões `http://` existem apenas em builds de desenvolvimento (debug), que não são distribuídos aos usuários.

O desenvolvedor **não vende** dados pessoais, não os usa para publicidade e não os compartilha com terceiros além do descrito nesta seção.

## 6. Monitoramento de erros (Sentry)

Nos builds de release o app usa o Sentry para que o desenvolvedor saiba quando ele trava ou fica lento. Isso cobre:

- erros e travamentos (crashes) do app e de bibliotecas nativas;
- ANR (app não responde);
- sessões de uso (início, fim e se houve travamento), para medir a proporção de sessões sem falhas;
- tracing de desempenho de eventos automáticos, como a abertura do app e das telas, com amostragem de 10% (0,1) em release;
- tracing das etapas de cada interação com o assistente (detecção, captura da fala, transcrição, pedido ao LLM, ferramentas, confirmação por voz e fala), sem amostragem, **apenas com tempos, contagens e códigos fixos** (por exemplo: duração, motor de transcrição do aparelho ou do servidor, "resposta concluída", "erro HTTP 5xx", categoria de risco da ferramenta), nunca com o conteúdo;
- logs técnicos e avisos de erros tratados, apenas os escritos explicitamente pelo desenvolvedor para diagnóstico, com mensagens e atributos fixos (sem a mensagem original do erro).

Além disso:

- **Não** há Session Replay (gravação de sessão), capturas de tela nem hierarquia de views.
- **Nunca** são enviados áudio, transcrição, comando, prompt, histórico, respostas do LLM, nomes ou argumentos de ferramentas, API key, URL do seu servidor, nome de modelo nem qualquer conteúdo das Configurações.
- O app limpa antes do envio URLs, tokens, chaves, endereços IP, nomes de host e e-mails que apareçam em mensagens de erro, e não inclui nome do aparelho, cookies nem cabeçalhos de requisição.
- O Sentry recebe um **identificador aleatório de instalação** (que não é o seu nome, e-mail nem identificador de publicidade) e dados técnicos do aparelho e do app: modelo, versão do Android, versão do app, estado de memória e bateria, idioma e a pilha de execução do erro. O projeto no Sentry está configurado para **não armazenar endereços IP**; ainda assim, como em qualquer conexão de internet, o Sentry pode processar metadados de conexão (como IP e User-Agent) na recepção, conforme a política dele.
- Builds de desenvolvimento e de teste automatizado não enviam relatórios.

## 7. Finalidades e bases legais (LGPD, art. 7º)

| Finalidade | Dados | Base legal |
| --- | --- | --- |
| Executar o pedido que você fez ao assistente (ouvir, transcrever, gerar e falar a resposta) | Áudio, texto, configurações | Execução do serviço que você solicitou, no uso do app (art. 7º, V) e, nas funções opcionais que enviam áudio ou texto ao seu servidor, o seu **consentimento**, dado ao ativá-las (art. 7º, I). Você pode revogá-lo a qualquer momento desligando a opção. |
| Manter as suas preferências e o modo Sempre ouvindo | Configurações | Execução do serviço (art. 7º, V). |
| Detectar e corrigir falhas, garantir a estabilidade e a segurança do app | Relatórios técnicos de erro | **Legítimo interesse** do desenvolvedor (art. 7º, IX), com coleta mínima, sem dados do conteúdo e sem uso para outra finalidade. |
| Cumprir obrigações legais, se houver | Conforme exigido | Obrigação legal (art. 7º, II). |

Os dados não são usados para perfilamento, publicidade nem decisões automatizadas sobre você.

## 8. Retenção

- **No aparelho:** as configurações e os modelos ficam até você limpar os dados do app ou desinstalá-lo (a chave de cifra do Keystore também deixa de existir). O histórico da conversa não é gravado e some ao fechar o app ou ao tocar em **Limpar**.
- **No seu servidor LLM e no provedor do modelo:** pelo prazo definido por quem os opera. Consulte as políticas deles. O desenvolvedor não tem acesso nem controle sobre isso.
- **No Sentry:** os relatórios de erro são mantidos por 30 dias no Sentry e depois excluídos.

## 9. Segurança

- A API key é cifrada (AES-256/GCM) com chave protegida pelo Android Keystore.
- Em release, toda comunicação com servidores usa HTTPS.
- Backup do Android desativado.
- O reconhecimento da palavra de ativação e da fala acontece no aparelho por padrão.
- Os relatórios de erro passam por limpeza de dados sensíveis antes do envio.

Nenhum sistema é totalmente seguro. Se houver um incidente de segurança que possa causar risco ou dano relevante a você, o responsável comunicará você e a Autoridade Nacional de Proteção de Dados (ANPD) nos termos da LGPD.

## 10. Seus direitos (LGPD, art. 18)

Você pode solicitar, a qualquer momento: confirmação de que existe tratamento; acesso aos dados; correção de dados incompletos, inexatos ou desatualizados; anonimização, bloqueio ou eliminação de dados desnecessários, excessivos ou tratados em desacordo com a lei; portabilidade; eliminação dos dados tratados com consentimento; informação sobre com quem os dados são compartilhados; informação sobre a possibilidade de não consentir e suas consequências; e revogação do consentimento.

Como o app não tem conta e o desenvolvedor não recebe o seu conteúdo, a maior parte do controle está nas suas mãos: desligue a transcrição pelo servidor ou a voz do LiteLLM nas Configurações, toque em **Limpar**, apague os dados do app ou desinstale-o. Para o que está no **Sentry** (por exemplo, pedir exclusão dos relatórios ligados ao identificador da sua instalação), escreva para **[home.assistant@tieuil.com.br](mailto:home.assistant@tieuil.com.br)** informando a versão do app e, se possível, o identificador da instalação. Para o que está no **seu servidor LLM** ou no provedor do modelo, fale com quem o opera.

Responderemos no prazo previsto em lei. Você também pode reclamar à ANPD (<https://www.gov.br/anpd>).

## 11. Crianças e adolescentes

O Lume não é direcionado a crianças e não coleta intencionalmente dados de menores de 18 anos. O tratamento de dados de crianças e adolescentes depende do melhor interesse deles e, para crianças (menores de 12 anos), do consentimento específico de um dos pais ou responsável legal (LGPD, art. 14). Se você acredita que um menor usou o app sem essa autorização, entre em contato para que o relatório correspondente seja excluído.

## 12. Escopo e distribuição

Esta política vale para o app Lume - Android Assistant (`com.tiago.lume`) distribuído pela Google Play e para o uso no Brasil, sob a LGPD. Hoje o app é distribuído em canal de teste/privado da Google Play; a política já vale para quem o instalar.

## 13. Alterações desta política

Esta política pode ser atualizada, por exemplo, quando o app ganhar novas funções que tratem dados. A versão e a data de vigência ficam no topo. Mudanças relevantes serão destacadas aqui e, quando exigido, comunicadas no app ou na página da Play Store antes de entrarem em vigor. O histórico de versões fica no repositório do projeto (`docs/legal/privacy-policy.md`).

## 14. Contato

**[home.assistant@tieuil.com.br](mailto:home.assistant@tieuil.com.br)**

Código-fonte e páginas do projeto: <https://github.com/tiheat/lume-android-assistant>.
