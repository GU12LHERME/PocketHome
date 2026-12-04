#!/usr/bin/env bash
set -euo pipefail

apk="${1:?Uso: verify-release.sh <apk>}"
tools="${ANDROID_HOME:?ANDROID_HOME não definido}/build-tools/36.0.0"
expected_cert=289ede7d6eaa39c7341c84157ff907e4a30686fc1eaeab940cbdaede986abf0d
cert=$("$tools/apksigner" verify --print-certs "$apk" | sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
[[ "$cert" == "$expected_cert" ]] || {
  echo "::error::Certificado não corresponde ao PocketHome oficial v3.0.1-49"
  exit 1
}
badging=$("$tools/aapt" dump badging "$apk")
package=$(sed -n "s/^package: name='\\([^']*\\)'.*/\\1/p" <<<"$badging")
code=$(sed -n "s/^package: .*versionCode='\\([0-9]*\\)'.*/\\1/p" <<<"$badging")
[[ "$package" == "com.pockethome" && "$code" =~ ^[0-9]+$ && "$code" -gt 49 ]] || {
  echo "::error::Pacote ou versionCode inválido para atualizar a versão oficial"
  exit 1
}
printf 'APK de distribuição verificado: %s, versionCode=%s\n' "$package" "$code"
