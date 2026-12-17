# Para los scripts de verificación: levanta el mock-server, lo expone al equipo con `adb reverse`
# y enrola el agente. Se usa con `source`; necesita que ya existan pass() y fail().
AGENT_PKG=co.intact.argos.agent
CLI=tools/cli/build/install/argos-cli/bin/argos-cli
MOCK=mock-server/build/install/mock-server/bin/mock-server
PORT_MOCK=${ARGOS_MOCK_PORT:-18080}
SERVER=http://localhost:$PORT_MOCK
MOCK_PID=

agent() { # $1=comando $2=valor → "mode=… device=… enrolled=… challenge=… result=…"
  adb shell "am broadcast -n $AGENT_PKG/.debug.DebugCommandsReceiver --es cmd '$1' --es value '${2:-}'" |
    tr -d '\r' | sed -n 's/.*data="\(.*\)".*/\1/p'
}
field() { sed -n "s/.*$2=\([^ ]*\).*/\1/p" <<<"$1"; } # $1=respuesta $2=campo

start_mock() {
  if [[ ! -x "$CLI" || ! -x "$MOCK" ]]; then
    ./gradlew --console=plain -q :tools:cli:installDist :mock-server:installDist
  fi
  "$CLI" dev init >/dev/null 2>&1
  if (exec 3<>"/dev/tcp/127.0.0.1/$PORT_MOCK") 2>/dev/null; then
    fail "el puerto $PORT_MOCK está ocupado; usa ARGOS_MOCK_PORT=<otro>"
  fi
  PORT=$PORT_MOCK "$MOCK" >"${MOCK_LOG:-/tmp/argos-mock.log}" 2>&1 &
  MOCK_PID=$!
  trap 'stop_mock' EXIT
  for _ in $(seq 1 60); do
    curl -fs "$SERVER/health" >/dev/null 2>&1 && break
    sleep 0.5
  done
  curl -fs "$SERVER/health" >/dev/null || fail "el mock-server no arrancó (ver ${MOCK_LOG:-/tmp/argos-mock.log})"
  adb reverse "tcp:$PORT_MOCK" "tcp:$PORT_MOCK" >/dev/null
}
stop_mock() {
  [[ -n "$MOCK_PID" ]] && kill "$MOCK_PID" 2>/dev/null || true
  adb reverse --remove "tcp:$PORT_MOCK" >/dev/null 2>&1 || true
}

enroll_agent() { # enrola (de nuevo) contra el mock; deja ENROLLED_ID
  local token out
  token=$("$CLI" enroll-token create --server "$SERVER" --tenant "${ENROLL_TENANT:-t_demo}" | tail -1)
  agent enroll "$SERVER|$token" >/dev/null
  for _ in $(seq 1 60); do
    out=$(agent status)
    [[ "$out" == *"enrolled=true"* ]] && break
    sleep 1
  done
  [[ "$out" == *"enrolled=true"* ]] || fail "el agente no se enroló: $out"
  ENROLLED_ID=$(field "$out" device)
}
