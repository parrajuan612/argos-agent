#!/usr/bin/env bash
# Criterios de aceptación de F2 (SDD §13) sobre un equipo donde el agente debug ya es Device Owner
# (correr antes scripts/verify-f1.sh).
# No reinicia el equipo salvo con --reboot. Levanta el mock-server y enrola el agente (F3).
# Uso: scripts/verify-f2.sh [--reboot]   (ANDROID_SERIAL elige el dispositivo si hay varios)
set -euo pipefail
cd "$(dirname "$0")/.."

pass() { echo "  ✔ $*"; }
annotate() { [[ -n "${GITHUB_ACTIONS:-}" ]] && echo "::error title=verify-f2::$*" || true; }
fail() {
  echo "  ✘ $*" >&2
  annotate "$*"
  exit 1
}
trap 'rc=$?; annotate "línea $LINENO: \"$BASH_COMMAND\" terminó con código $rc"' ERR

source scripts/lib-mock.sh
adb shell dpm list-owners | grep -q "$AGENT_PKG" || fail "el agente no es Device Owner (corre verify-f1.sh)"

expect_mode() {
  local out
  out=$(agent status)
  [[ "$(field "$out" mode)" == "$1" ]] || fail "esperaba estado $1, obtuve: $out"
}
locktask() { adb shell dumpsys activity activities | tr -d '\r' | grep -m1 'mLockTaskModeState' || true; }
expect_pinned() {
  for _ in $(seq 1 20); do
    [[ "$(locktask)" == *LOCKED* ]] && return 0
    sleep 0.5
  done
  fail "el equipo no está en lock task: $(locktask)"
}
token() { # $1=respuesta del agente $2=minutos
  "$CLI" unlock qr --server "$SERVER" --token-only --device "$(field "$1" device)" --challenge "$(field "$1" challenge)" --minutes "$2" |
    tail -1
}

start_mock
enroll_agent

echo "1) Kiosco"
adb shell input keyevent KEYCODE_WAKEUP
adb shell am start -n "$AGENT_PKG/.provisioning.ProvisioningActivity" >/dev/null
agent end >/dev/null
agent unlock >/dev/null
expect_mode KIOSK
adb shell input keyevent KEYCODE_HOME
sleep 2
expect_pinned
for key in BACK HOME APP_SWITCH; do
  adb shell input keyevent "KEYCODE_$key"
  sleep 1
  expect_pinned
done
adb shell cmd statusbar expand-notifications >/dev/null 2>&1 || true
expect_pinned
pass "no se sale con atrás, inicio ni recientes"

echo "2) QR firmado"
status=$(agent status)
[[ -n "$(field "$status" device)" ]] || fail "sin respuesta del agente: $status"
good=$(token "$status" 1)
out=$(agent qr "$good")
[[ "$out" == *"mode=MAINTENANCE"* ]] || fail "un QR válido no abrió mantenimiento (¿se compiló con las llaves?): $out"
pass "QR válido abre mantenimiento"
[[ "$(locktask)" != *LOCKED* ]] || fail "en mantenimiento debe liberarse el lock task"
agent end >/dev/null
out=$(agent qr "$good")
[[ "$out" == *"mode=KIOSK"* && "$out" == *"WRONG_NONCE"* ]] || fail "un QR reusado debe rechazarse: $out"
pass "QR reusado se rechaza"

echo "3) Vencimiento (≈1 min)"
out=$(agent qr "$(token "$(agent status)" 1)")
[[ "$out" == *"mode=MAINTENANCE"* ]] || fail "no abrió mantenimiento: $out"
sleep 75
expect_mode KIOSK
expect_pinned
pass "el mantenimiento vence solo y vuelve al kiosco"

echo "4) Bloqueo"
out=$(agent lock "prueba")
[[ "$out" == *"mode=LOCKED"* ]] || fail "no se bloqueó: $out"
sleep 2
expect_pinned
out=$(agent qr "$(token "$out" 1)")
[[ "$out" == *"mode=LOCKED"* ]] || fail "desde BLOQUEADO no se entra a mantenimiento: $out"
agent unlock >/dev/null
expect_mode KIOSK
pass "BLOQUEADO tiene prioridad y UNLOCK vuelve al kiosco"

if [[ "${1:-}" == "--reboot" ]]; then
  echo "5) Reinicio en mantenimiento"
  agent qr "$(token "$(agent status)" 30)" >/dev/null
  expect_mode MAINTENANCE
  adb reboot
  adb wait-for-device
  adb reverse "tcp:$PORT_MOCK" "tcp:$PORT_MOCK" >/dev/null
  until [[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]; do sleep 2; done
  sleep 10
  expect_mode KIOSK
  expect_pinned
  pass "tras reiniciar vuelve al kiosco"
fi

echo "6) Cinco códigos fallidos"
# Va al final: deja la pantalla de reto en espera 15 min (un QR o código válido posterior se rechaza).
for i in 1 2 3 4 5; do out=$(agent code "0000000$i"); done
[[ "$out" == *"LockedOut"* ]] || fail "esperaba espera tras 5 códigos: $out"
out=$(agent qr "$(token "$(agent status)" 1)")
[[ "$out" == *"mode=KIOSK"* && "$out" == *"LockedOut"* ]] || fail "durante la espera no se acepta nada: $out"
pass "5 fallos → espera de 15 min"

adb logcat -d -s ArgosAudit:I | grep -q "UNLOCK_ATTEMPT" || fail "los intentos no quedaron auditados"
pass "auditado"
echo "F2 OK."
echo "Para volver a tener Ajustes sin restricciones en desarrollo:"
echo "  adb shell dpm remove-active-admin $AGENT_PKG/.AgentAdminReceiver"
