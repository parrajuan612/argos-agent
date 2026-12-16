#!/usr/bin/env bash
# Criterios de aceptación de F3 (SDD §13) sobre un equipo donde el agente debug ya es Device Owner
# (correr antes scripts/verify-f1.sh). Levanta su propio mock-server; el equipo no necesita Wi-Fi.
# Uso: scripts/verify-f3.sh   (ANDROID_SERIAL elige el dispositivo si hay varios)
set -euo pipefail
cd "$(dirname "$0")/.."

pass() { echo "  ✔ $*"; }
annotate() { [[ -n "${GITHUB_ACTIONS:-}" ]] && echo "::error title=verify-f3::$*" || true; }
fail() {
  echo "  ✘ $*" >&2
  annotate "$*"
  exit 1
}
trap 'rc=$?; annotate "línea $LINENO: \"$BASH_COMMAND\" terminó con código $rc"' ERR
source scripts/lib-mock.sh

adb shell dpm list-owners | grep -q "$AGENT_PKG" || fail "el agente no es Device Owner (corre verify-f1.sh)"
start_mock
STORE="${ARGOS_DEV_DIR:-$HOME/.argos-dev}/mock-store.json"
# Último latido que el mock guardó de este equipo (ms), o 0.
last_beat() {
  python3 -c "import json,sys;print(json.load(open(sys.argv[1]))['devices'].get(sys.argv[2],{}).get('lastHeartbeat',0))" \
    "$STORE" "$ENROLLED_ID"
}
wait_beat_after() { # $1=ms
  for _ in $(seq 1 60); do
    (($(last_beat) > $1)) && return 0
    sleep 1
  done
  return 1
}

echo "1) Enrolamiento"
adb shell input keyevent KEYCODE_WAKEUP
enroll_agent
pass "enrolado como $ENROLLED_ID"
out=$(agent status)
[[ "$out" == *"mode=KIOSK"* ]] || fail "tras enrolar debe estar en KIOSCO: $out"
pass "en KIOSCO"

echo "2) Latido"
wait_beat_after 0 || fail "no llegó el primer latido"
pass "llegó al enrolar"
out=$(agent schedule)
[[ "$out" == *"periodicMin=15"* ]] || fail "no hay un latido periódico de 15 min programado: $out"
pass "programado cada 15 min"
before=$(last_beat)
agent heartbeat >/dev/null
wait_beat_after "$before" || fail "no llegó el latido pedido"
pass "latido a demanda"

echo "3) Token para la app por AIDL"
adb logcat -c || true
adb shell am force-stop co.intact.argos.testclient
adb shell am start -W -n co.intact.argos.testclient/.MainActivity >/dev/null
line=
for _ in $(seq 1 60); do
  line=$(adb logcat -d -s ArgosTestClient:I | grep -m1 "TOKEN=" || true)
  [[ -n "$line" ]] && break
  sleep 0.5
done
[[ "$line" == *"TOKEN=OK"* ]] || fail "la app de prueba no obtuvo token: ${line:-sin respuesta}"
pass "${line##*ArgosTestClient: }"
adb logcat -d -s ArgosTestClient:I | grep -q "enrolled=true deviceId=$ENROLLED_ID" || fail "getDeviceIdentity no coincide"
pass "getDeviceIdentity() = $ENROLLED_ID"

echo "4) Sin servidor y al volver"
adb reverse --remove "tcp:$PORT_MOCK"
before=$(last_beat)
agent heartbeat >/dev/null
sleep 8
(($(last_beat) == before)) || fail "no debía llegar el latido sin conexión"
adb reverse "tcp:$PORT_MOCK" "tcp:$PORT_MOCK" >/dev/null
# El reintento de WorkManager espera; pedirlo otra vez equivale a "volvió la red".
agent heartbeat >/dev/null
wait_beat_after "$before" || fail "no llegó el latido al volver la conexión"
pass "lo pendiente sale al volver la conexión"

echo "F3 OK."
