# Brilho do ícone

Em Personalizar → Ícones → Destaque do selecionado, a opção **Brilho do ícone**
mantém o fundo da grade intacto. O halo usa a transparência do ícone antes da
sombra, recebe a cor de destaque do tema e aparece atrás do ícone selecionado.
O Cartão, o Contorno e Só aumentar o ícone foram mantidos.

## Validação visual no Retroid

- Use um ícone circular, um adaptativo e um irregular em formato Original.
  Alterne para Círculo, Quadrado arredondado e Squircle. O brilho deve acompanhar
  o recorte, sem desenhar um quadrado em volta da célula.
- Mova rapidamente o foco, role e troque de aba. Não deve sobrar brilho em
  itens já visitados. Confira também na fileira Continuar.
- Teste com sombra e zoom ligados e desligados, em retrato e paisagem,
  com destaque branco e colorido. Apenas o selecionado deve brilhar.
- Volte para Cartão. Nenhum halo deve ficar na tela.
- Compare os tempos de quadros com o brilho ligado e desligado. O halo é
  preparado no carregamento e não deve ser recalculado ao mover o foco.
