#!/usr/bin/env bash
# Criterios de aceptación de F5 (SDD §13) sobre un equipo donde el agente debug ya es Device Owner
# (correr antes scripts/verify-f1.sh). Levanta su propio mock-server.
# Instala versiones nuevas de la app de pruebas (testclient) y del propio agente, todo con el certificado debug.
# Uso: scripts/verify-f5.sh [--no-build] [--self-update|--no-self-update]   (ANDROID_SERIAL elige el dispositivo si hay varios)
set -euo pipefail
cd "$(dirname "$0")/.."

pass() { echo "  ✔ $*"; }
annotate() { [[ -n "${GITHUB_ACTIONS:-}" ]] && echo "::error title=verify-f5::$*" || true; }
fail() {
  echo "  ✘ $*" >&2
  annotate "$*"
  exit 1
}
trap 'rc=$?; annotate "línea $LINENO: \"$BASH_COMMAND\" terminó con código $rc"' ERR
source scripts/lib-mock.sh

[[ -n "${JAVA_HOME:-}" ]] && PATH="$JAVA_HOME/bin:$PATH" # apksigner y keytool necesitan java
BUILD=1
# La autoactualización del agente deja un agente que ya no es testOnly (sin vía de rescate con dpm): solo en emulador,
# salvo que se pida con --self-update.
SELF=0
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 || "$(adb shell getprop ro.hardware | tr -d '\r')" == ranchu ]] && SELF=1
for arg in "$@"; do
  case "$arg" in
    --no-build) BUILD=0 ;;
    --no-self-update) SELF=0 ;;
    --self-update) SELF=1 ;;
  esac
done

ENROLL_TENANT="t_f5_$(date +%s)"
APP=com.vault.argos.demo
TC=co.intact.argos.testclient
TMP=$(mktemp -d)
TC_APK=testclient/build/outputs/apk/trusted/debug/testclient-trusted-debug.apk
AGENT_APK=agent/build/outputs/apk/debug/agent-debug.apk
APKSIGNER=$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/*/apksigner | sort -V | tail -1)

version_of() { adb shell dumpsys package "$1" | grep -m1 -o 'versionCode=[0-9]*' | cut -d= -f2; }
cert_of() { "$APKSIGNER" verify --print-certs "$1" | grep -m1 "SHA-256 digest" | awk '{print toupper($NF)}'; }
build_tc() { # $1=versionCode → deja el APK en $2
  ./gradlew --console=plain -q -PtestclientVersionCode="$1" :testclient:assembleTrustedDebug
  cp "$TC_APK" "$2"
}
policy_of() { field "$(agent status)" policy; }
wait_for() { # $1=segundos $2…=comando que debe ser verdadero
  local limit=$1
  shift
  for _ in $(seq 1 "$limit"); do
    "$@" && return 0
    sleep 1
  done
  return 1
}
tc_is() { [[ "$(version_of "$TC")" == "$1" ]]; }
policy_is() { [[ "$(policy_of)" == "$1" ]]; }
agent_is() { [[ "$(version_of "$AGENT_PKG")" == "$1" ]]; }
publish_policy() { # política que permite la app de pruebas, canal canary y ventana de todo el día
  cat >"$TMP/policy.json" <<JSON
{"version":0,
 "kiosk":{"homePackage":"$APP","allowedPackages":["$APP","$AGENT_PKG","$TC"]},
 "updates":{"channel":"canary","window":"00:00-23:59","timezone":"America/Bogota","minBatteryPct":0}}
JSON
  "$CLI" policy publish --server "$SERVER" --tenant "$ENROLL_TENANT" --file "$TMP/policy.json" | tail -1
}
release() { # $1=apk $2=paquete $3=versionCode $4=cert [--rollout]
  "$CLI" release publish --server "$SERVER" --channel canary --apk "$1" --package "$2" --version-code "$3" \
    --cert-sha256 "$4" ${5:+--rollout "$5"} | tail -1
}
send_command() { "$CLI" command send --server "$SERVER" --device "$(field "$(agent status)" device)" "$@" | tail -1; }
audit_has() { adb logcat -d -s ArgosAudit:I | grep -q "$1"; }

adb shell dpm list-owners | grep -q "$AGENT_PKG" || fail "el agente no es Device Owner (corre verify-f1.sh)"
if ((BUILD)); then
  ./gradlew --console=plain -q :agent:assembleDebug :testclient:assembleTrustedDebug :tools:cli:installDist :mock-server:installDist
fi
[[ -n "$(version_of $TC)" ]] || adb install -r -t "$TC_APK" >/dev/null
BASE_TC=$(version_of "$TC")
# Versiones por tiempo: el agente recuerda los intentos fallidos de cada versión y una corrida no debe heredarlos.
V2=$(($(date +%s) / 10))
V3=$((V2 + 1))
V4=$((V2 + 2))

start_mock
trap 'agent policyreset >/dev/null 2>&1 || true; rm -rf "$TMP"; stop_mock' EXIT
adb shell input keyevent KEYCODE_WAKEUP
enroll_agent

echo "Construyendo versiones $V2, $V3 y $V4 de la app de pruebas…"
build_tc "$V2" "$TMP/tc-v2.apk"
build_tc "$V3" "$TMP/tc-v3.apk"
build_tc "$V4" "$TMP/tc-v4.apk"
CERT=$(cert_of "$TMP/tc-v2.apk")
# La v4 se vuelve a firmar con OTRA llave: el manifiesto sigue diciendo el certificado bueno.
keytool -genkeypair -keystore "$TMP/otra.jks" -storepass otra123 -keypass otra123 -alias otra -keyalg RSA -keysize 2048 \
  -validity 30 -dname "CN=Otra" >/dev/null 2>&1
"$APKSIGNER" sign --ks "$TMP/otra.jks" --ks-pass pass:otra123 --out "$TMP/tc-v4-otra.apk" "$TMP/tc-v4.apk"
[[ "$(cert_of "$TMP/tc-v4-otra.apk")" != "$CERT" ]] || fail "la v4 debía quedar con otro certificado"

publish_policy >/dev/null
agent heartbeat >/dev/null
wait_for 60 policy_is 1 || fail "no tomó la política (versión: $(policy_of))"

echo "1) Instala una versión nueva sin tocar la pantalla"
release "$TMP/tc-v2.apk" "$TC" "$V2" "$CERT" >/dev/null
agent heartbeat >/dev/null
wait_for 120 tc_is "$V2" || fail "no instaló la versión $V2 (quedó en $(version_of $TC))"
pass "pasó de $BASE_TC a $V2 por el canal canary"
wait_for 20 audit_has "INSTALL.*instalado $TC $V2" || fail "no quedó auditada la instalación"
pass "instalación auditada"

echo "2) Rechaza un APK firmado con otro certificado"
release "$TMP/tc-v4-otra.apk" "$TC" "$V4" "$CERT" >/dev/null
send_command --type CHECK_UPDATE >/dev/null
agent heartbeat >/dev/null
wait_for 60 audit_has "certificado_distinto" || fail "no rechazó el APK con otro certificado"
tc_is "$V2" || fail "instaló un APK con otro certificado (versión $(version_of $TC))"
pass "certificado distinto: no instaló y lo dejó auditado"

echo "3) No instala con la app ocupada"
release "$TMP/tc-v3.apk" "$TC" "$V3" "$CERT" >/dev/null
agent busy true >/dev/null
adb logcat -c || true
send_command --type CHECK_UPDATE >/dev/null
agent heartbeat >/dev/null
sleep 10
tc_is "$V2" || fail "instaló con la app ocupada (versión $(version_of $TC))"
pass "con setBusy=true sigue en $V2"
wait_for 20 audit_has "actualización pendiente $TC $V3" || fail "no avisó que la versión $V3 quedó esperando"
pass "avisó (auditoría y onUpdatePending) que la versión $V3 espera"
agent busy false >/dev/null
send_command --type CHECK_UPDATE >/dev/null
agent heartbeat >/dev/null
wait_for 120 tc_is "$V3" || fail "no instaló al quedar libre (versión $(version_of $TC))"
pass "al quedar libre instala la $V3"

echo "4) Despliegue escalonado: 0 % no recibe"
build_tc "$((V4 + 1))" "$TMP/tc-v5.apk"
release "$TMP/tc-v5.apk" "$TC" "$((V4 + 1))" "$CERT" 0 >/dev/null
send_command --type CHECK_UPDATE >/dev/null
agent heartbeat >/dev/null
sleep 10
tc_is "$V3" || fail "recibió una versión con despliegue en 0 %"
pass "con rollout 0 no se actualiza"

if ((SELF)); then
  echo "5) El agente se actualiza a sí mismo y sigue siendo Device Owner"
  AGENT_BASE=$(version_of "$AGENT_PKG")
  AGENT_NEW=$(($(date +%s) / 10))
  ./gradlew --console=plain -q -PagentVersionCode="$AGENT_NEW" -PagentTestOnly=false :agent:assembleDebug
  cp "$AGENT_APK" "$TMP/agent-new.apk"
  release "$TMP/agent-new.apk" "$AGENT_PKG" "$AGENT_NEW" "$(cert_of "$TMP/agent-new.apk")" >/dev/null
  send_command --type CHECK_UPDATE >/dev/null
  agent heartbeat >/dev/null
  wait_for 180 agent_is "$AGENT_NEW" || fail "el agente no se actualizó (versión $(version_of "$AGENT_PKG"))"
  pass "agente $AGENT_BASE → $AGENT_NEW"
  adb shell dpm list-owners | grep -q "$AGENT_PKG" || fail "perdió el Device Owner"
  pass "sigue siendo Device Owner"
  wait_for 60 bash -c "adb shell am broadcast -n $AGENT_PKG/.debug.DebugCommandsReceiver --es cmd status 2>&1 | grep -q 'enrolled=true'" ||
    fail "el agente no volvió a responder enrolado"
  pass "volvió a arrancar enrolado"
  # Se deja la versión de siempre para que las demás verificaciones puedan instalar la suya.
  ./gradlew --console=plain -q :agent:assembleDebug
  adb install -r -d -t "$AGENT_APK" >/dev/null
fi
./gradlew --console=plain -q :testclient:assembleTrustedDebug
adb install -r -d -t "$TC_APK" >/dev/null

echo "F5 OK."
