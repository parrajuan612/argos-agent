#!/usr/bin/env bash
# Verifica los criterios de aceptación de F1 (SDD §13) en un dispositivo o emulador conectado por adb:
#   1. El agente queda como Device Owner por adb.
#   2. Una app de prueba con firma permitida llama getApiVersion().
#   3. Una app con firma no permitida recibe SecurityException y el rechazo queda auditado.
#   4. Los intents de aprovisionamiento de Android 12 resuelven al agente.
# Uso: scripts/verify-f1.sh [--no-build]   (ANDROID_SERIAL elige el dispositivo si hay varios)
set -euo pipefail
cd "$(dirname "$0")/.."

AGENT_PKG=co.intact.argos.agent
ADMIN="$AGENT_PKG/.AgentAdminReceiver"
TRUSTED_PKG=co.intact.argos.testclient
UNTRUSTED_PKG=co.intact.argos.testclient.untrusted
AGENT_APK=agent/build/outputs/apk/debug/agent-debug.apk
TRUSTED_APK=testclient/build/outputs/apk/trusted/debug/testclient-trusted-debug.apk
UNTRUSTED_APK=testclient/build/outputs/apk/untrusted/debug/testclient-untrusted-debug.apk

pass() { echo "  ✔ $*"; }
# En GitHub Actions las fallas salen como anotación del check (visibles sin abrir el log).
annotate() { [[ -n "${GITHUB_ACTIONS:-}" ]] && echo "::error title=verify-f1::$*" || true; }
fail() {
  echo "  ✘ $*" >&2
  annotate "$*"
  exit 1
}
trap 'rc=$?; annotate "línea $LINENO: \"$BASH_COMMAND\" terminó con código $rc"' ERR
# Tiempo máximo (s) para que el cliente de prueba responda; los emuladores de CI son lentos.
CLIENT_TIMEOUT=${CLIENT_TIMEOUT:-60}

if [[ "${1:-}" != "--no-build" ]]; then
  ./gradlew --console=plain -q :agent:assembleDebug :testclient:assembleDebug
fi

adb wait-for-device
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
echo "Dispositivo: $(adb shell getprop ro.product.model | tr -d '\r') · API $sdk"
echo "Cuentas: $(adb shell dumpsys account | grep -c 'Account {' || true) · usuarios: $(adb shell pm list users | grep -c UserInfo || true)"
(( sdk >= 29 )) || fail "minSdk del agente es 29"

echo "1) Device Owner"
adb install -r -t "$AGENT_APK" >/dev/null
if adb shell dpm list-owners | grep -q "$AGENT_PKG"; then
  pass "ya era Device Owner"
else
  out=$(adb shell dpm set-device-owner "$ADMIN" 2>&1) || fail "dpm set-device-owner falló: $out"
  echo "$out"
fi
adb shell dpm list-owners | grep -q "$AGENT_PKG" || fail "el agente no quedó como Device Owner"
pass "$(adb shell dpm list-owners | tr -d '\r' | grep "$AGENT_PKG")"

echo "2) Intents de aprovisionamiento (Android 12)"
if (( sdk >= 31 )); then
  for action in android.app.action.GET_PROVISIONING_MODE android.app.action.ADMIN_POLICY_COMPLIANCE; do
    adb shell cmd package query-activities --brief -a "$action" | grep -q "$AGENT_PKG/" \
      || fail "$action no resuelve al agente"
    pass "$action → agente"
  done
else
  pass "API $sdk < 31: no aplica"
fi

run_client() { # $1=paquete → imprime la línea RESULT del cliente
  adb logcat -c || true # en algunos emuladores falla al limpiar un buffer; no es crítico
  adb shell am force-stop "$1"
  adb shell am start -W -n "$1/co.intact.argos.testclient.MainActivity" >/dev/null
  for _ in $(seq 1 $((CLIENT_TIMEOUT * 2))); do
    line=$(adb logcat -d -s ArgosTestClient:I | grep -m1 "RESULT=" || true)
    [[ -n "$line" ]] && { echo "$line"; return; }
    sleep 0.5
  done
  echo "SIN_RESPUESTA en ${CLIENT_TIMEOUT}s: $(adb logcat -d -s ArgosTestClient:* ArgosAudit:* AndroidRuntime:E | tail -5 | tr '\n' ' ')"
}

echo "3) Llamador con firma permitida"
adb install -r -t "$TRUSTED_APK" >/dev/null
out=$(run_client "$TRUSTED_PKG")
[[ "$out" == *"RESULT=OK apiVersion=1"* ]] || fail "esperaba apiVersion=1, obtuve: $out"
pass "getApiVersion() = 1"

echo "4) Llamador con firma NO permitida"
adb install -r -t "$UNTRUSTED_APK" >/dev/null
out=$(run_client "$UNTRUSTED_PKG")
[[ "$out" == *"RESULT=SECURITY_EXCEPTION"* ]] || fail "esperaba SecurityException, obtuve: $out"
pass "SecurityException"
audit=$(adb logcat -d -s ArgosAudit:I | grep "AIDL_CALLER_REJECTED" | grep "$UNTRUSTED_PKG" || true)
[[ -n "$audit" ]] || fail "no se encontró el evento AIDL_CALLER_REJECTED en la auditoría"
pass "auditado: ${audit##*ArgosAudit: }"

adb shell am force-stop "$UNTRUSTED_PKG"
adb shell am start -n "$AGENT_PKG/.provisioning.ProvisioningActivity" >/dev/null
echo "F1 OK. Para quitar el Device Owner (solo builds debug/testOnly):"
echo "  adb shell dpm remove-active-admin $ADMIN"
