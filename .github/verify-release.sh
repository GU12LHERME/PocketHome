#!/usr/bin/env bash
set -euo pipefail

apk="${1:?Uso: verify-release.sh <apk-novo> <apk-oficial-anterior>}"
prior="${2:?Informe o APK oficial anterior}"
tools="${ANDROID_HOME:?ANDROID_HOME não definido}/build-tools/36.0.0"
expected_cert=289ede7d6eaa39c7341c84157ff907e4a30686fc1eaeab940cbdaede986abf0d

official_code() {
  local file=$1 cert badging package code
  cert=$("$tools/apksigner" verify --print-certs "$file" | sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
  [[ "$cert" == "$expected_cert" ]] || {
    echo "::error::Certificado não corresponde ao PocketHome oficial" >&2
    return 1
  }
  badging=$("$tools/aapt" dump badging "$file")
  package=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$badging")
  code=$(sed -n "s/^package: .*versionCode='\([0-9]*\)'.*/\1/p" <<<"$badging")
  [[ "$package" == "com.pockethome" && "$code" =~ ^[1-9][0-9]*$ ]] || {
    echo "::error::Pacote ou versionCode oficial inválido" >&2
    return 1
  }
  printf '%s\n' "$code"
}

previous=$(official_code "$prior")
code=$(official_code "$apk")
[[ "$code" -gt "$previous" ]] || {
  echo "::error::versionCode $code precisa ser maior que o oficial $previous"
  exit 1
}
printf 'APK de distribuição verificado: com.pockethome, versionCode=%s (anterior: %s)\n' "$code" "$previous"
