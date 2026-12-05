#!/usr/bin/env bash
# Teste no emulador: instala o APK, abre o launcher, navega pelos menus em pé e deitado,
# tira capturas de cada tela e falha se o launcher travar ou fechar.
set -Eeuo pipefail
package="${POCKETHOME_PACKAGE:-com.pockethome}"
apk="${1:-apk/PocketHome.apk}"
if [[ "${POCKETHOME_TEST_DISPLAY:-estreita}" == retroid ]]; then
  # Resolução nominal e 369 dpi do RP6; testa quatro colunas, não o hardware.
  adb shell wm size 1080x1920
  adb shell wm density 369
fi
adb install -r "$apk"
adb logcat -c
if [[ "$package" == 'com.pockethome.preview' ]]; then
  adb shell am start -W -n "$package/com.pockethome.MainActivity" --ez pockethome_test_controls true
else
  adb shell am start -W -n "$package/com.pockethome.MainActivity"
fi
sleep "${POCKETHOME_BOOT_DELAY:-6}"

key() { for k in "$@"; do adb shell input keyevent "$k"; sleep "${POCKETHOME_KEY_DELAY:-0.6}"; done; }
shot() { sleep 2; adb shell screencap -p /sdcard/t.png && adb pull /sdcard/t.png "telas/$1.png" > /dev/null; }

# Testa o botão de toque pela hierarquia da tela, sem coordenadas fixas.
dump_ui() {
  local tentativa xml arquivo
  # Durante a rotação o Android pode devolver raiz nula sem um XML novo.
  for tentativa in 1 2 3 4; do
    arquivo="/sdcard/pockethome-ui-$tentativa.xml"
    adb shell rm -f "$arquivo" || return 1
    if adb shell uiautomator dump "$arquivo" >/dev/null &&
       xml="$(adb exec-out cat "$arquivo" 2>/dev/null)" &&
       [[ "$xml" == *'<hierarchy'* && "$xml" == *'</hierarchy>'* ]]; then
      printf '%s\n' "$xml"
      return 0
    fi
    sleep 1
  done
  echo "Interface sem árvore acessível após quatro tentativas" >&2
  return 1
}

botao_menu() {
  local xml
  xml="$(dump_ui)" || return 1
  python3 -c '
import re, sys, xml.etree.ElementTree as ET
label = sys.argv[1]
nodes = list(ET.parse(sys.stdin).iter("node"))
assert any(n.get("package") == sys.argv[3] for n in nodes), "Launcher não está na tela"
buttons = [n for n in nodes if n.get("text") == label and n.get("class") == "android.widget.Button"
           and n.get("clickable") == "true"]
if sys.argv[2] == "ausente":
    assert not buttons, f"Botão {label} apareceu sem ser esperado"
else:
    assert len(buttons) == 1, f"Esperado um botão {label} clicável"
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", buttons[0].get("bounds", "")))
    assert x2 > x1 and y2 > y1, "Botão fora da área da tela"
    if sys.argv[2] == "foco":
        assert buttons[0].get("focused") == "true", f"Botão {label} não recebeu foco"
    else:
        print((x1 + x2) // 2, (y1 + y2) // 2)
' "$1" "$2" "$package" <<< "$xml"
}

toca_botao_menu() {
  local ponto x y
  ponto="$(botao_menu "$1" presente)" || return 1
  read -r x y <<< "$ponto"
  adb shell input tap "$x" "$y" || return 1
  sleep 1
}

posicao_item_menu() {
  local xml
  xml="$(dump_ui)" || return 1
  python3 -c '
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.stdin)
parents = {child: parent for parent in root.iter() for child in parent}
nodes = [n for n in root.iter("node") if n.get("package") == sys.argv[2]]
def bounds(n):
    return list(map(int, re.findall(r"\d+", n.get("bounds", ""))))
matches = [n for n in nodes if n.get("text") == sys.argv[1]]
if not matches:
    scroll = [n for n in nodes if n.get("class") == "android.widget.ScrollView" and n.get("scrollable") == "true"]
    if len(scroll) != 1:
        sys.exit(f"Opção não visível e sem área de rolagem: {sys.argv[1]}")
    x1, y1, x2, y2 = bounds(scroll[0])
    assert y2 - y1 >= 24, "Área de rolagem insuficiente"
    print("scroll", (x1 + x2) // 2, y1 + 3 * (y2 - y1) // 4, y1 + (y2 - y1) // 4)
else:
    assert len(matches) == 1, f"Opção duplicada: {sys.argv[1]}"
    node = matches[0]
    while node.get("clickable") != "true":
        node = parents[node]
    x1, y1, x2, y2 = bounds(node)
    assert x2 > x1 and y2 > y1, "Opção fora da área visível"
    print("tap", (x1 + x2) // 2, (y1 + y2) // 2)
' "$1" "$package" <<< "$xml"
}

toca_item_menu() {
  local ponto modo x y fim tentativa
  for tentativa in 1 2 3 4; do
    ponto="$(posicao_item_menu "$1")" || return 1
    read -r modo x y fim <<< "$ponto"
    if [[ "$modo" == tap ]]; then
      adb shell input tap "$x" "$y" || return 1
      sleep 1
      return 0
    fi
    # No emulador estreito em paisagem a linha do Guia fica abaixo da dobra.
    adb shell input swipe "$x" "$y" "$x" "$fim" 500 || return 1
    sleep 0.5
  done
  echo "Opção não apareceu após rolar: $1" >&2
  return 1
}

testa_voltar_e_fechar() {
  botao_menu Voltar ausente || return 1
  toca_item_menu Personalizar || return 1
  toca_botao_menu Voltar && botao_menu Voltar ausente || return 1
  botao_menu Fechar presente >/dev/null || return 1
  toca_item_menu Personalizar || return 1
  toca_botao_menu Fechar && botao_menu Fechar ausente
}

testa_guia() {
  toca_item_menu "Guia de controles" || return 1
  shot "$1-guia" || return 1
  local xml
  xml="$(dump_ui)" || return 1
  python3 -c '
import sys, xml.etree.ElementTree as ET
nodes = list(ET.parse(sys.stdin).iter("node"))
close = [n for n in nodes if n.get("text") == "Fechar"]
assert len(close) == 1, "O Guia deve ter apenas o Fechar do cabeçalho"
assert close[0].get("class") == "android.widget.Button", "Fechar deve estar no cabeçalho"
' <<< "$xml" || return 1
  toca_botao_menu Voltar && botao_menu Voltar ausente && toca_botao_menu Fechar
}

testa_controle_menu() {
  key 19                        # ↑ da primeira opção ao cabeçalho do menu principal.
  botao_menu Fechar foco || return 1
  key 20 96 19                  # ↓ devolve a opção inicial; A entra; ↑ chega em Voltar.
  botao_menu Voltar foco || return 1
  key 22
  botao_menu Fechar foco || return 1
  key 21
  botao_menu Voltar foco || return 1
  key 96                        # Voltar do submenu mantém o menu principal aberto.
  botao_menu Voltar ausente || return 1
  key 19 96                     # Fechar do menu principal retorna à grade.
  botao_menu Fechar ausente
}

mkdir -p telas
registra_falha() {
  local codigo=$?
  if (( codigo != 0 )); then
    adb logcat -d > logcat.txt || true
    adb exec-out screencap -p > telas/falha.png || true
  fi
}
trap registra_falha EXIT
# A prévia expõe o estado real do GridView sob o opt-in do teste (não na versão oficial).
estado_controle() {
  local estado
  key 142 # F12: consulta a sonda, não navega
  estado=$(adb logcat -d -s PocketHomeTest:D '*:S' | sed -n 's/.*CONTROLES=//p' | tail -n 1)
  [[ "$estado" =~ ^[^\|]+\|[0-9]+\|true$ ]] || {
    printf 'Grade sem foco ou sem seleção: %s\n' "$estado" >&2
    return 1
  }
  printf '%s\n' "$estado"
}

if [[ "$package" == 'com.pockethome.preview' ]]; then
  antes=
  for _ in {1..15}; do
    key 141 # F11: dá foco à primeira célula, somente depois da carga de apps
    if antes=$(estado_controle 2>/dev/null); then break; fi
    sleep 1
  done
  [[ -n "$antes" ]] || { echo "::error::A grade real não ficou pronta para testar os gatilhos"; exit 1; }
  # Conferir cada gatilho por vez: pressionar os dois poderia mascarar um salto.
  for gatilho in 104 105; do
    key "$gatilho"
    [[ "$(estado_controle)" == "$antes" ]] || {
      echo "::error::L2 ou R2 mudou o app ou a aba selecionada"
      exit 1
    }
  done
  key 103
  depois=$(estado_controle)
  [[ "${depois%%|*}" != "${antes%%|*}" ]] || { echo "::error::R1 não trocou de aba"; exit 1; }
  key 102
  voltou=$(estado_controle)
  [[ "${voltou%%|*}" == "${antes%%|*}" ]] || { echo "::error::L1 não voltou à aba anterior"; exit 1; }
fi

# Exercita a novidade em paisagem, sem alterar a grade ou o estilo padrão.
if [[ "${POCKETHOME_TEST_DISPLAY:-estreita}" == retroid ]]; then
  adb shell settings put system accelerometer_rotation 0
  adb shell settings put system user_rotation 1
  sleep 4
  key 108
  toca_item_menu Personalizar && toca_item_menu Ícones &&
    toca_item_menu "Destaque do selecionado" && toca_item_menu "Brilho do ícone" &&
    toca_botao_menu Fechar || { echo "::error::Brilho do ícone falhou"; exit 1; }
  key 20 22
  xml="$(dump_ui)"
  python3 -c '
import sys, xml.etree.ElementTree as ET
nodes = ET.parse(sys.stdin).iter("node")
assert any(n.get("resource-id","").endswith(":id/grid") and n.get("focused") == "true" for n in nodes), "O foco precisa estar na grade, não nas abas"
' <<< "$xml"
  shot brilho-selecionado
  key 22
  shot brilho-proximo
fi

# Navegação geral: grade, abas (R1/L1), menu (START), personalizar (SELECT), opções (X), voltar.
key 20 20 22 22 96 4 103 103 102 108 4 109 4 99 4 19 19 21 22 96 4

adb shell settings put system accelerometer_rotation 0
for rot in 0 1; do
  adb shell settings put system user_rotation "$rot"
  sleep 3
  n=$([ "$rot" = 0 ] && echo em-pe || echo deitado)
  key 4 4 4                       # garante a tela inicial
  shot "$n-inicio"
  key 108; shot "$n-menu"         # START: menu principal
  if [[ "${POCKETHOME_TEST_DISPLAY:-estreita}" == retroid && "$rot" == 1 ]]; then
    read -r menu_mode menu_x menu_y <<< "$(posicao_item_menu Personalizar)"
    read -r guide_mode guide_x guide_y <<< "$(posicao_item_menu 'Guia de controles')"
    if [[ "$menu_mode" != tap || "$guide_mode" != tap ]] ||
       (( guide_x <= menu_x || guide_y - menu_y > 16 || menu_y - guide_y > 16 )); then
      echo "::error::Guia deve aparecer na primeira linha em paisagem com quatro colunas"
      exit 1
    fi
  fi
  testa_voltar_e_fechar || { echo "::error::Voltar ou Fechar falhou ($n)"; exit 1; }
  key 108
  testa_guia "$n" || { echo "::error::Guia de controles falhou ($n)"; exit 1; }
  key 108                         # O controle reabre o menu depois dos toques
  testa_controle_menu || { echo "::error::Foco ou ação pelo controle falhou ($n)"; exit 1; }
  key 108
  key 96;  shot "$n-personalizar" # A: Personalizar
  key 22 96; shot "$n-fundo"      # → Fundo, A: abre
  key 4;   shot "$n-voltou"       # B: volta aos grupos (mesma janela)
  key 4 4
done
adb shell settings put system user_rotation 0
sleep 3
if [ -f telas/em-pe-inicio.png ]; then cp telas/em-pe-inicio.png tela.png
else adb shell screencap -p /sdcard/t.png && adb pull /sdcard/t.png tela.png > /dev/null; fi

adb logcat -d > logcat.txt
if grep -A6 "FATAL EXCEPTION" logcat.txt | grep -F "$package" >/dev/null || grep -Fq "ANR in $package" logcat.txt; then
  grep -A20 "FATAL EXCEPTION" logcat.txt
  echo "::error::O launcher travou no emulador"
  exit 1
fi
adb shell pidof "$package" || { echo "::error::O launcher não está rodando"; exit 1; }
ls telas
echo "Launcher rodou sem travar."
