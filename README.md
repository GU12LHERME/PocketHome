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
| A (ou B no modo Nintendo) | Abrir o app |
| X ou Y (ou toque longo no app) | Opções do app: fixar, renomear, ocultar, informações, desinstalar |
| START (ou tocar na engrenagem) | Menu: personalizar, papel de parede, apps ocultos, configurações |
| SELECT (ou segurar a engrenagem) | Personalizar |
| L1 / R1 (ou deslizar o dedo para o lado) | Trocar de aba (categorias) |
| L2 / R2 | Pular uma tela de ícones |

## Personalização

Tudo pelo controle, em START → Personalizar (ou SELECT):

- Formato dos ícones: original, quadrado arredondado, squircle ou círculo; sombra nos ícones
- Fundo dinâmico: brilho na cor do app selecionado ou do papel de parede
- Fileira "Continuar" com os últimos apps abertos (aba Todos)
- Tamanho dos ícones (pequeno a enorme)
- Cor de destaque e fundo (inclui preto AMOLED)
- Papel de parede próprio e quanto escurecer
- Ordem dos apps: alfabética, mais usados ou recentes
- Grade: colunas em pé e deitado (ou automático), espaço entre linhas, tamanho dos nomes
- Mostrar/ocultar nomes e dicas dos botões
- Animações liga/desliga
- Botão de confirmar A (Xbox) ou B (Nintendo)
- Por app: fixar no início, renomear, ocultar e escolher a categoria

## Abas e categorias

Os apps são separados por gênero, cada um numa aba (L1/R1 ou toque):
**Todos, Favoritos, Jogos, Emuladores, Social, Vídeo, Música, Fotos, Produtividade, Finanças,
Compras, Mapas e transporte, Governo, Ferramentas e Outros**. Abas sem apps não aparecem, e dá para
esconder as que não quiser em Personalizar → Abas.

A categoria vem da que o app declara ao Android e de nomes conhecidos (emuladores, bancos, apps do
governo, lojas...). Se algum ficar no lugar errado: X → Categoria.

## Diagnóstico

Menu → Diagnóstico tem ferramentas para achar bugs e lentidão:

- **Painel de desempenho**: FPS, quadros travados, pior quadro, memória, cache de ícones e grade, ao vivo
- **Detector de problemas (StrictMode)**: registra trabalho pesado feito na thread principal
- **Teste de carregamento**: mede a lista de apps com cache em memória, lendo do disco e desenhando do zero
- **Registro de eventos**: últimos eventos com tempos (carregamentos, giros de tela, erros)
- **Último travamento**: se o launcher fechar sozinho, o erro fica salvo aqui
- **Gerar relatório completo**: aparelho, tela, configurações, medições e eventos, para compartilhar

O CI também roda o lint (análise estática) a cada build; o relatório fica nos artefatos "logs".

## Download

Link direto, sempre da versão mais nova:
https://github.com/GU12LHERME/PocketHome/releases/latest/download/PocketHome.apk
