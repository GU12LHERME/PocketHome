#!/usr/bin/env bash
# Teste no emulador: instala o APK, abre o launcher, navega pelos menus em pé e deitado,
# tira capturas de cada tela e falha se o launcher travar ou fechar.
set -Eeuo pipefail
package="${POCKETHOME_PACKAGE:-com.pockethome}"
apk="${1:-apk/PocketHome.apk}"
adb install -r "$apk"
adb logcat -c
adb shell am start -W -n "$package/com.pockethome.MainActivity"
sleep "${POCKETHOME_BOOT_DELAY:-6}"

key() { for k in "$@"; do adb shell input keyevent "$k"; sleep "${POCKETHOME_KEY_DELAY:-0.6}"; done; }
shot() { sleep 2; adb shell screencap -p /sdcard/t.png && adb pull /sdcard/t.png "telas/$1.png" > /dev/null; }

# Testa o botão de toque pela hierarquia da tela, sem coordenadas fixas.
dump_ui() {
  adb shell uiautomator dump /sdcard/pockethome-ui.xml >/dev/null &&
    adb exec-out cat /sdcard/pockethome-ui.xml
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

toca_item_menu() {
  local xml ponto x y
  xml="$(dump_ui)" || return 1
  ponto="$(python3 -c '
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.stdin)
parents = {child: parent for parent in root.iter() for child in parent}
matches = [n for n in root.iter("node") if n.get("text") == sys.argv[1] and n.get("package") == sys.argv[2]]
assert len(matches) == 1, f"Opção não encontrada ou duplicada: {sys.argv[1]}"
node = matches[0]
while node.get("clickable") != "true":
    node = parents[node]
x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
assert x2 > x1 and y2 > y1, "Opção fora da área visível"
print((x1 + x2) // 2, (y1 + y2) // 2)
' "$1" "$package" <<< "$xml")" || return 1
  read -r x y <<< "$ponto"
  adb shell input tap "$x" "$y" || return 1
  sleep 1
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

# Navegação geral: grade, abas (R1/L1), menu (START), personalizar (SELECT), opções (X), voltar.
key 20 20 22 22 96 4 103 103 102 108 4 109 4 99 4 19 19 21 22 96 4

mkdir -p telas
trap 'adb logcat -d > logcat.txt || true; adb exec-out screencap -p > telas/falha.png || true' ERR
adb shell settings put system accelerometer_rotation 0
for rot in 0 1; do
  adb shell settings put system user_rotation "$rot"
  sleep 3
  n=$([ "$rot" = 0 ] && echo em-pe || echo deitado)
  key 4 4 4                       # garante a tela inicial
  shot "$n-inicio"
  key 108; shot "$n-menu"         # START: menu principal
  testa_voltar_e_fechar || { echo "::error::Voltar ou Fechar falhou ($n)"; exit 1; }
  key 108
  testa_guia || { echo "::error::Guia de controles falhou ($n)"; exit 1; }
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
