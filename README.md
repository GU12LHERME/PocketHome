# PocketHome

Launcher simples em grade para o **Retroid Pocket 6**, feito para ser usado só com o controle.

- Grade com todos os apps instalados, em ordem alfabética
- Navegação pelo direcional/analógico, sem precisar tocar na tela
- Papel de parede próprio (qualquer imagem do aparelho)
- Leve: Kotlin puro, sem bibliotecas extras

## Controles

| Botão | Ação |
|---|---|
| Direcional / analógico | Mover a seleção |
| A | Abrir o app |
| X ou Y (ou toque longo) | Opções do app (abrir, informações) |
| START | Menu do launcher (papel de parede, atualizar, configurações) |
| L1 / R1 | Pular uma tela de ícones |
| B / Voltar | Não faz nada (você já está na tela inicial) |

## Instalar e definir como padrão

1. Baixe o APK em **Actions → última execução → Artifacts → PocketHome-apk** (vem em .zip).
2. Instale no RP6.
3. Aperte o botão Home e escolha **PocketHome → Sempre**.
   Se não aparecer a pergunta: Configurações → Apps → Apps padrão → App de tela inicial.
   Dá para abrir essa tela pelo menu START → *Trocar launcher padrão*.

## Assinatura fixa (opcional, recomendado)

Sem secrets, cada build é assinada com uma chave de debug diferente, e o Android só aceita
atualizar se você desinstalar antes. Para atualizar por cima, crie estes secrets
(Settings → Secrets and variables → Actions):

- `LAUNCHER_KEYSTORE_BASE64` — o arquivo .jks em base64 (`base64 -w0 minha-chave.jks`)
- `LAUNCHER_KEYSTORE_PASSWORD`, `LAUNCHER_KEY_ALIAS`, `LAUNCHER_KEY_PASSWORD`

Pode usar a mesma keystore do CHDify.
