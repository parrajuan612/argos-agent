#!/usr/bin/env bash
# Paso de CI dentro del emulador: criterios de F1 + pruebas instrumentadas.
# Guarda toda la salida en $DEVICE_LOG para que el paso siguiente la publique si algo falla.
set -euo pipefail
cd "$(dirname "$0")/.."
log=${DEVICE_LOG:-device-owner.log}
: > "$log"
{
  echo "### verify-f1"
  scripts/verify-f1.sh --no-build
  echo "### verify-f2"
  scripts/verify-f2.sh
  echo "### verify-f3"
  scripts/verify-f3.sh
  echo "### verify-f4"
  scripts/verify-f4.sh
  echo "### verify-f5"
  scripts/verify-f5.sh
  echo "### connectedDebugAndroidTest"
  ./gradlew --console=plain :agent:connectedDebugAndroidTest
} 2>&1 | tee -a "$log"
