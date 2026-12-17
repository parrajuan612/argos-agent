#!/usr/bin/env bash
# Criterios de aceptación de F4 (SDD §13) sobre un equipo donde el agente debug ya es Device Owner
# (correr antes scripts/verify-f1.sh). Levanta su propio mock-server; el equipo no necesita Wi-Fi.
# Uso: scripts/verify-f4.sh   (ANDROID_SERIAL elige el dispositivo si hay varios)
set -euo pipefail
cd "$(dirname "$0")/.."

pass() { echo "  ✔ $*"; }
annotate() { [[ -n "${GITHUB_ACTIONS:-}" ]] && echo "::error title=verify-f4::$*" || true; }
fail() {
  echo "  ✘ $*" >&2
  annotate "$*"
  exit 1
}
trap 'rc=$?; annotate "línea $LINENO: \"$BASH_COMMAND\" terminó con código $rc"' ERR
source scripts/lib-mock.sh

# Un cliente propio: la política publicada aquí no la toma ninguna otra verificación.
ENROLL_TENANT="t_f4_$(date +%s)"  # tenant nuevo por corrida: el mock conserva las políticas publicadas
APP=com.vault.argos.demo
TMP=$(mktemp -d)

adb shell dpm list-owners | grep -q "$AGENT_PKG" || fail "el agente no es Device Owner (corre verify-f1.sh)"
LEASE_SECONDS=${LEASE_SECONDS:-40} # licencias cortas para ver el vencimiento
export LEASE_SECONDS
start_mock
trap 'agent policyreset >/dev/null 2>&1 || true; rm -rf "$TMP"; stop_mock' EXIT # start_mock fijó el suyo
adb shell input keyevent KEYCODE_WAKEUP
enroll_agent

policy_of() { field "$(agent status)" policy; }
wait_policy() { # $1=versión que se espera
  for _ in $(seq 1 60); do
    [[ "$(policy_of)" == "$1" ]] && return 0
    sleep 1
  done
  return 1
}
publish() { # $1=teléfono de soporte; usa el mock en $2 (por defecto el principal)
  cat >"$TMP/policy.json" <<JSON
{"version":0,
 "kiosk":{"homePackage":"$APP","allowedPackages":["$APP","$AGENT_PKG"]},
 "appConfig":{"$APP":{"siteId":"s_prueba","defaultPowerDbm":26,"demo":true}},
 "wifi":${WIFI_JSON:-[]},
 "lease":{"enforced":${LEASE_ENFORCED:-false},"days":1},
 "branding":{"supportPhone":"$1","lockScreenInfo":"Equipo de prueba F4"}}
JSON
  "$CLI" policy publish --server "$SERVER" --tenant "$ENROLL_TENANT" --file "$TMP/policy.json" | tail -1
}

echo "1) Política firmada"
[[ "$(policy_of)" == 0 ]] || fail "antes de publicar no debe haber política del servidor"
publish "+57 300 1111111"
agent heartbeat >/dev/null
wait_policy 1 || fail "la pistola no tomó la política (versión: $(policy_of))"
pass "tomó la política v1 en un latido"
info=$(agent policyinfo "$APP")
[[ "$(field "$info" phone)" == "+57_300_1111111" ]] || fail "no aplicó el teléfono de soporte: $info"
[[ "$(field "$info" lockInfo)" == "Equipo_de_prueba_F4" ]] || fail "no aplicó el texto de la pantalla de bloqueo: $info"
[[ "$info" == *"app=defaultPowerDbm:26,demo:true,siteId:s_prueba"* ]] || fail "no aplicó la configuración de la app: $info"
pass "aplicó marca y configuración administrada de la app"

mode_of() { field "$(agent status)" mode; }
wait_mode() { # $1=modo que se espera
  for _ in $(seq 1 60); do
    [[ "$(mode_of)" == "$1" ]] && return 0
    sleep 1
  done
  return 1
}
send_command() { "$CLI" command send --server "$SERVER" --device "$(field "$(agent status)" device)" "$@" | tail -1; }

echo "2) Comandos remotos firmados"
send_command --type LOCK --message "Equipo bloqueado por prueba" >/dev/null
agent heartbeat >/dev/null
wait_mode LOCKED || fail "LOCK no bloqueó el equipo (modo: $(mode_of))"
pass "LOCK bloquea en un latido"
send_command --type UNLOCK >/dev/null
agent heartbeat >/dev/null
wait_mode KIOSK || fail "UNLOCK no devolvió al kiosco (modo: $(mode_of))"
pass "UNLOCK vuelve al kiosco"
send_command --type START_MAINTENANCE --minutes 5 >/dev/null
agent heartbeat >/dev/null
wait_mode MAINTENANCE || fail "START_MAINTENANCE no abrió mantenimiento (modo: $(mode_of))"
send_command --type END_MAINTENANCE >/dev/null
agent heartbeat >/dev/null
wait_mode KIOSK || fail "END_MAINTENANCE no cerró el mantenimiento (modo: $(mode_of))"
pass "mantenimiento remoto abre y cierra"
adb logcat -d -s ArgosAudit:I | grep -q "COMMAND_EXECUTED.* LOCK DONE" || fail "no quedó auditado el comando"
pass "comandos auditados"

echo "3) Wi-Fi: la contraseña viaja cifrada para este equipo"
"$CLI" wifi set-secret --server "$SERVER" --tenant "$ENROLL_TENANT" --ref wifi-prueba --password "clave-de-prueba-f4" >/dev/null
WIFI_JSON='[{"ssid":"Red F4 Prueba","security":"WPA2","passwordRef":"wifi-prueba"}]' publish "+57 300 1111111" >/dev/null
agent heartbeat >/dev/null
wait_policy 2 || fail "no tomó la política con Wi-Fi (versión: $(policy_of))"
for _ in $(seq 1 30); do
  adb shell dumpsys wifi | grep -q "Red F4 Prueba" && break
  sleep 1
done
adb shell dumpsys wifi | grep -q "Red F4 Prueba" || fail "no quedó guardada la red"
pass "la red quedó guardada con su contraseña descifrada en el equipo"
adb logcat -d | grep -q "clave-de-prueba-f4" && fail "la contraseña apareció en el log"
pass "la contraseña no aparece en el log"

echo "4) Una política con firma inválida se rechaza y se conserva la anterior"
# Un segundo mock con OTRA llave de servidor, el mismo equipo y la misma política v1.
kill "$MOCK_PID" 2>/dev/null || true
wait "$MOCK_PID" 2>/dev/null || true
HOME2="$TMP/home"
mkdir -p "$HOME2/.argos-dev"
cp "${ARGOS_DEV_DIR:-$HOME/.argos-dev}/mock-store.json" "$HOME2/.argos-dev/"
JAVA_OPTS="-Duser.home=$HOME2" "$CLI" dev init >/dev/null 2>&1
JAVA_OPTS="-Duser.home=$HOME2" PORT=$PORT_MOCK "$MOCK" >"$TMP/mock2.log" 2>&1 &
MOCK_PID=$!
for _ in $(seq 1 60); do
  curl -fs "$SERVER/health" >/dev/null 2>&1 && break
  sleep 0.5
done
curl -fs "$SERVER/health" >/dev/null || fail "el segundo mock-server no arrancó"
adb reverse "tcp:$PORT_MOCK" "tcp:$PORT_MOCK" >/dev/null
JAVA_OPTS="-Duser.home=$HOME2" publish "+57 300 9999999" >/dev/null
adb logcat -c || true
agent heartbeat >/dev/null
for _ in $(seq 1 30); do
  adb logcat -d -s ArgosAudit:I | grep -q "POLICY_REJECTED" && break
  sleep 1
done
adb logcat -d -s ArgosAudit:I | grep "POLICY_REJECTED" | grep -q "firma_invalida" ||
  fail "no quedó auditado el rechazo: $(adb logcat -d -s ArgosAudit:I | tail -3)"
pass "la rechazó y lo dejó auditado"
[[ "$(policy_of)" == 2 ]] || fail "debía conservar la política v2: $(agent status)"
info=$(agent policyinfo "$APP")
[[ "$(field "$info" phone)" == "+57_300_1111111" ]] || fail "cambió algo con una política inválida: $info"
pass "conserva la v2"

echo "5) Licencia vencida bloquea y renovada desbloquea"
kill "$MOCK_PID" 2>/dev/null || true
wait "$MOCK_PID" 2>/dev/null || true
PORT=$PORT_MOCK "$MOCK" >"$TMP/mock3.log" 2>&1 &
MOCK_PID=$!
for _ in $(seq 1 60); do
  curl -fs "$SERVER/health" >/dev/null 2>&1 && break
  sleep 0.5
done
curl -fs "$SERVER/health" >/dev/null || fail "el mock-server no volvió a arrancar"
adb reverse "tcp:$PORT_MOCK" "tcp:$PORT_MOCK" >/dev/null
LEASE_ENFORCED=true publish "+57 300 1111111" >/dev/null
agent heartbeat >/dev/null
for _ in $(seq 1 60); do
  [[ "$(policy_of)" == 3 ]] && break
  sleep 1
done
[[ "$(policy_of)" == 3 ]] || fail "no tomó la política con licencia exigida (versión: $(policy_of))"
sleep 3
[[ "$(mode_of)" == KIOSK ]] || fail "con licencia vigente debía seguir en kiosco (modo: $(mode_of))"
pass "con licencia vigente sigue en kiosco"
kill "$MOCK_PID" 2>/dev/null || true # sin servidor la licencia no se renueva
wait "$MOCK_PID" 2>/dev/null || true
for _ in $(seq 1 $((LEASE_SECONDS + 60))); do
  [[ "$(mode_of)" == LOCKED ]] && break
  sleep 1
done
[[ "$(mode_of)" == LOCKED ]] || fail "la licencia vencida no bloqueó el equipo (modo: $(mode_of))"
pass "licencia vencida: BLOQUEADO sin intervención"
PORT=$PORT_MOCK "$MOCK" >"$TMP/mock4.log" 2>&1 &
MOCK_PID=$!
for _ in $(seq 1 60); do
  curl -fs "$SERVER/health" >/dev/null 2>&1 && break
  sleep 0.5
done
adb reverse "tcp:$PORT_MOCK" "tcp:$PORT_MOCK" >/dev/null
agent heartbeat >/dev/null
wait_mode KIOSK || fail "al volver el servidor la licencia no desbloqueó (modo: $(mode_of))"
pass "al renovarse la licencia vuelve al kiosco"
# Se deja el equipo sin exigir licencia para que no vuelva a bloquearse al terminar.
publish "+57 300 1111111" >/dev/null
agent heartbeat >/dev/null
wait_policy 4 || fail "no tomó la política sin licencia exigida"

echo "F4 OK."
