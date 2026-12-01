#!/usr/bin/env bash
# Teste no emulador: instala o APK, abre o launcher, navega pelos menus em pé e deitado,
# tira capturas de cada tela e falha se o launcher travar ou fechar.
set -u
adb install -r "$(ls apk/PocketHome-*.apk | head -1)"
adb logcat -c
adb shell am start -n com.pockethome/.MainActivity
sleep 6

key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 0.6; done; }
shot() { sleep 2; adb shell screencap -p /sdcard/t.png && adb pull /sdcard/t.png "telas/$1.png" > /dev/null; }

# Navegação geral: grade, abas (R1/L1), menu (START), personalizar (SELECT), opções (X), voltar.
key 20 20 22 22 96 4 103 103 102 108 4 109 4 99 4 19 19 21 22 96 4

mkdir -p telas
adb shell settings put system accelerometer_rotation 0
for rot in 0 1; do
  adb shell settings put system user_rotation "$rot"
  sleep 3
  n=$([ "$rot" = 0 ] && echo em-pe || echo deitado)
  key 4 4 4                       # garante a tela inicial
  shot "$n-inicio"
  key 108; shot "$n-menu"         # START: menu principal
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
if grep -A6 "FATAL EXCEPTION" logcat.txt | grep -q "com.pockethome" || grep -q "ANR in com.pockethome" logcat.txt; then
  grep -A20 "FATAL EXCEPTION" logcat.txt
  echo "::error::O launcher travou no emulador"
  exit 1
fi
adb shell pidof com.pockethome || { echo "::error::O launcher não está rodando"; exit 1; }
ls telas
echo "Launcher rodou sem travar."
