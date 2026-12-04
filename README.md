# PocketHome

Launcher simples em grade para o **Retroid Pocket 6**, feito para ser usado só com o controle.

- Grade com todos os apps instalados, em ordem alfabética
- Navegação pelo direcional/analógico, sem precisar tocar na tela
- Bastante personalização (veja abaixo)
- Leve: Kotlin puro, sem bibliotecas extras

## Controles

| Botão | Ação |
|---|---|
| Direcional / analógico | Mover a seleção |
| A | Abrir o app (padrão Xbox / XInput; B volta) |
| X ou Y (ou toque longo no app) | Opções do app: fixar, renomear, ocultar, informações, desinstalar |
| START (ou tocar na engrenagem) | Menu: personalizar, apps ocultos, diagnóstico, configurações |
| SELECT (ou segurar a engrenagem) | Personalizar |
| L1 / R1 (ou deslizar o dedo para o lado) | Trocar de aba (categorias) |
| Direcional ↑ na primeira linha | Vai para a barra de abas (←/→ trocam, A ou ↓ voltam) |
| ↑ na primeira linha de um menu | Foca Voltar/Fechar; ←/→ alternam, A confirma e ↓ retorna à opção |
| Voltar / Fechar (no topo) | Volta um menu (quando houver) / fecha todos os menus; também funciona por toque |

## Personalização

Tudo pelo controle, em START → Personalizar (ou SELECT). Os menus são cartões em grade, nas cores
do tema, separados em grupos:

- **Tema e cores**: 12 temas prontos (Padrão, AMOLED, Meia-noite, Oceano, Floresta, Vinho, Pôr do sol,
  Café, Retrô, Neon, Ardósia, Carmim), 12 cores de destaque, 11 cores de fundo e brilho no fundo
  (na cor do app selecionado ou do papel de parede)
- **Ondas e papel de parede**: ondas estilo XMB (PS3/PSP) com cor, velocidade, intensidade e
  30 ou 60 fps, sempre no ritmo da tela e pausadas fora da tela ou na economia de bateria;
  papel de parede próprio e quanto escurecer
- **Ícones**: 9 tamanhos (Mínimo a Gigante), formato (original, quadrado arredondado, squircle,
  círculo), sombra, destaque do selecionado (cartão, contorno ou só aumentar), aumentar o
  selecionado, nomes (sempre, só no selecionado ou nunca) e tamanho dos nomes
- **Grade**: colunas em pé (2–8) e deitado (4–14) ou automático, espaço entre linhas
- **Abas e ordem**: abas visíveis, ordem dos apps (alfabética, mais usados, recentes), fileira Continuar
- **Controles e tela**: dicas dos botões, tela cheia, animações
- **Por app** (X): fixar no início, renomear, ocultar e escolher a categoria

Cada ícone ocupa um espaço de tamanho fixo: só **Tamanho dos ícones** e **Colunas** mudam o tamanho;
as outras opções não mexem na grade.

## Abas e categorias

Os apps são separados por gênero, cada um numa aba (L1/R1 ou toque):
**Todos, Favoritos, Jogos, Emuladores, Social, Vídeo, Música, Fotos, Produtividade, Finanças,
Compras, Mapas e transporte, Governo, Ferramentas e Outros**. Abas sem apps não aparecem, e dá para
esconder as que não quiser em Personalizar → Abas e ordem.

A categoria vem da que o app declara ao Android e de nomes conhecidos (emuladores, bancos, apps do
governo, lojas...). Se algum ficar no lugar errado: X → Categoria.

## Diagnóstico (Menu → Avançado)

Menu → Avançado, em seções:

**Medições**
- **Painel de desempenho**: FPS, quadros travados, memória, cache e grade, ao vivo
- **Zerar medições**: começa um teste limpo
- **Teste de carregamento**: lista de apps com cache em memória, do disco e desenhando do zero
- **Duração dos quadros**: histograma (quantos quadros em cada faixa de tempo) e linha do tempo da abertura

**Detectores**
- **StrictMode**: registra trabalho pesado na thread principal
- **Vigia da thread principal**: registra quando a tela trava por mais de 0,3 s e onde no código
- **Teste de botões**: mostra o código de cada botão e o movimento dos analógicos e gatilhos

**Relatórios** (todos com Compartilhar, Copiar e Salvar em arquivo)
- **Relatório completo**
- **Ambiente do aparelho**: tela, barras, recorte, navegação, escala de animações, economia de bateria,
  temperatura, memória, controles conectados, launcher padrão
- **Categorias**: cada app, a categoria e o motivo (qual regra decidiu)
- **Cache de ícones**: tamanho em disco e memória, ícones mais lentos para desenhar
- **Registro de eventos**, **Só problemas** e **Sessão anterior** (o registro da última vez que o launcher rodou)
- **Último travamento**: erro salvo se o launcher fechar sozinho

## Testes automáticos

A cada versão, o GitHub:
- roda os **testes de unidade**: detecção de categorias, contas da grade (colunas, tamanhos dos
  ícones deitado), ajuste das abas, Restaurar padrão, limpeza de apps desinstalados — se algo
  mudar sem querer, o build falha;
- roda o **lint** (análise estática); a lista completa aparece no registro do build;
- abre o launcher num **emulador Android 13** (roteiro em `.github/emulador.sh`), navega pelos
  menus em pé e deitado e confere se ele não travou; as capturas de cada tela e o logcat ficam
  no artefato "teste-emulador".

## Organização do código

| Arquivo | O quê |
|---|---|
| `MainActivity.kt` | ciclo de vida, controle (botões), receptor de apps instalados |
| `AppsGrid.kt` | carregar apps, grade, fileira Continuar, abrir app |
| `Tabs.kt` | barra de abas |
| `Appearance.kt` | cores, grade, dicas, ondas, fundo dinâmico, tela cheia |
| `Wallpaper.kt` | papel de parede |
| `Menus.kt` / `MenuSheet.kt` | menus (conteúdo / componente) |
| `DiagnosticsMenu.kt`, `Diag.kt`, `DiagReports.kt` | Avançado (diagnóstico) |
| `LayoutMath.kt` | contas de layout sem Android (testadas) |

## Download

Link direto, sempre da versão mais nova:
https://github.com/GU12LHERME/PocketHome/releases/latest/download/PocketHome.apk

## Lançamento oficial

Push e pull request executam build, testes, lint e emulador, sem publicar. Para lançar, acione
manualmente o workflow na `main` e marque **Publicar a versão oficial após os testes**.
A publicação só ocorre com todos os testes verdes. O APK distribuído precisa corresponder
à assinatura da versão oficial 3.0.1 e ter `versionCode` superior ao dela; respeite também
o código da versão já instalada ou publicada. Não use o APK de preview para atualizar o
launcher oficial.
