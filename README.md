# argos-agent

Agente Device Owner de las pistolas Intact. La fuente de verdad es [docs/SDD_argos-agent.md](docs/SDD_argos-agent.md);
se construye por fases (§13). Este repo está en **F3 · J10 · SCRUM-203**.

## Módulos

| Módulo | Qué es |
|---|---|
| `agent` | App Android `co.intact.argos.agent` (minSdk 29). `AgentAdminReceiver`, intents de aprovisionamiento de Android 12, servicio AIDL con verificación del llamador, máquina de estados y kiosco (KIOSCO, MANTENIMIENTO, BLOQUEADO), desbloqueo local, auditoría en Room |
| `protocol` | JVM compartido: política, token QR Ed25519, código HMAC, reto |
| `agent-api` | Contrato AIDL `IArgosAgent` (§9.5), publicado como AAR para la app Argos. Su manifiesto agrega el `<queries>` que la app necesita para ver al agente |
| `testclient` | App de prueba: variante `trusted` (llave debug, autorizada) y `untrusted` (llave desechable generada en `build/`) |
| `mock-server` | Ktor en `127.0.0.1`. Contrato §10: enrolamiento, autenticación, latido y `unlock-token`; lo demás responde 501 con la fase |
| `tools/cli` | `argos-cli` (clikt): `ping`, `dev init`, `enroll-token create`, `unlock qr`, `unlock code` |
| `tools/logo` | `svg2vd.py`: genera los VectorDrawable del logo desde `docs/*.svg` |

## Compilar y probar

Requisitos: JDK 17+ y Android SDK (`compileSdk` 37).

```bash
./gradlew ktlintCheck lint :protocol:test :agent:testDebugUnitTest :agent-api:testDebugUnitTest :mock-server:test :tools:cli:test assembleDebug
./gradlew :mock-server:run                         # mock en http://localhost:8080
./gradlew :tools:cli:run --args="ping"
```

## Verificar F1 en un dispositivo (API 29+, sin cuentas)

```bash
scripts/verify-f1.sh        # instala, hace dpm set-device-owner y prueba los criterios de §13
```

El agente debug lleva `android:testOnly="true"`, así que en desarrollo el Device Owner se quita sin restablecer:

```bash
adb shell dpm remove-active-admin co.intact.argos.agent/.AgentAdminReceiver
```

## Enrolamiento, kiosco y desbloqueo (F2 y F3)

El agente entra en **KIOSCO solo después de enrolarse**. La depuración USB nunca se desactiva en debug.

```bash
./gradlew :tools:cli:installDist :mock-server:installDist
CLI=tools/cli/build/install/argos-cli/bin/argos-cli
$CLI dev init                                  # llave del mock en ~/.argos-dev (o ARGOS_DEV_DIR)
scripts/verify-f1.sh
scripts/verify-f2.sh                           # --reboot prueba además el reinicio
scripts/verify-f3.sh
scripts/verify-f4.sh                           # política firmada, comandos remotos y licencia
scripts/verify-f5.sh                           # actualización remota (la autoactualización del agente, solo en emulador)
```

Los scripts levantan y detienen su propio mock-server. Para enrolar a mano (mock corriendo, sin Wi-Fi):

```bash
./gradlew :mock-server:run                     # en otra terminal (PORT=… si 8080 está ocupado; la CLI usa --server)
adb reverse tcp:8080 tcp:8080
TOKEN=$($CLI enroll-token create --tenant t_demo)
adb shell "am broadcast -n co.intact.argos.agent/.debug.DebugCommandsReceiver --es cmd enroll --es value 'http://localhost:8080|$TOKEN'"
```

En producción el QR de aprovisionamiento trae los extras `enrollmentToken` y `apiUrl`, y la app se compila con
`ARGOS_API_PINS="sha256/…,sha256/…"` (llave del servidor y respaldo). Sin HTTPS y dos pines, un release no se conecta.

Desbloqueo local: `requestMaintenance()` (botón "Modo técnico" del testclient) abre el panel; 7 toques en el logo
muestran el reto `XXXX-NNNNNN`:

```bash
$CLI unlock qr   --device dev-xxxxxxxx --challenge XXXX-NNNNNN   # PNG para escanear
$CLI unlock code --device dev-xxxxxxxx --challenge XXXX-NNNNNN   # 8 dígitos
```

Contrato con el servidor: [docs/agent-api.md](docs/agent-api.md).

## `trustedCallers` en F1

Hasta que exista la política firmada (F4), la lista va en `BuildConfig.TRUSTED_CALLERS` con el formato
`paquete=SHA256|SHA256;paquete2=SHA256`:
- **debug:** el `testclient` firmado con `~/.android/debug.keystore` (se calcula al compilar).
- **release:** variable de entorno `ARGOS_TRUSTED_CALLERS` (en CI, la *variable* de repositorio del mismo nombre). Vacía = nadie autorizado.

## Firma y secretos (SDD §11)

Ninguna llave se versiona: `scripts/check-no-secrets.sh` lo verifica en CI. El APK de release se firma solo si existen
estos secretos de GitHub (hoy con una llave de **desarrollo**; la de producción vive en OCI Vault):

| Secreto | Contenido |
|---|---|
| `AGENT_KEYSTORE_B64` | Keystore en base64 (`base64 -w0 agent-dev.jks`) |
| `AGENT_KEYSTORE_PASSWORD` | Contraseña del keystore |
| `AGENT_KEY_ALIAS` | Alias de la llave |
| `AGENT_KEY_PASSWORD` | Contraseña de la llave |

Localmente: `AGENT_KEYSTORE_PATH=... AGENT_KEYSTORE_PASSWORD=... AGENT_KEY_ALIAS=... AGENT_KEY_PASSWORD=... ./gradlew :agent:assembleRelease`.
