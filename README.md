# argos-agent

Agente Device Owner de las pistolas Intact. La fuente de verdad es [docs/SDD_argos-agent.md](docs/SDD_argos-agent.md);
se construye por fases (§13). Este repo está en **F2 · J9 · SCRUM-83 (parte local)**.

## Módulos

| Módulo | Qué es |
|---|---|
| `agent` | App Android `co.intact.argos.agent` (minSdk 29). `AgentAdminReceiver`, intents de aprovisionamiento de Android 12, servicio AIDL con verificación del llamador, máquina de estados y kiosco (KIOSCO, MANTENIMIENTO, BLOQUEADO), desbloqueo local, auditoría en Room |
| `protocol` | JVM compartido: política, token QR Ed25519, código HMAC, reto |
| `agent-api` | Contrato AIDL `IArgosAgent` (§9.5), publicado como AAR para la app Argos. Su manifiesto agrega el `<queries>` que la app necesita para ver al agente |
| `testclient` | App de prueba: variante `trusted` (llave debug, autorizada) y `untrusted` (llave desechable generada en `build/`) |
| `mock-server` | Ktor en `127.0.0.1`. Contrato §10; implementa `unlock-token`, el resto responde 501 con la fase |
| `tools/cli` | `argos-cli` (clikt): `ping`, `dev init`, `unlock qr`, `unlock code` |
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

## Kiosco y desbloqueo (F2)

**Atención:** al quedar como Device Owner, el agente debug **entra de inmediato en KIOSCO**. La depuración USB
nunca se desactiva en debug.

```bash
./gradlew :tools:cli:installDist
CLI=tools/cli/build/install/argos-cli/bin/argos-cli
$CLI dev init                 # llaves en ~/.argos-dev (o ARGOS_DEV_DIR); después recompilar el agente
scripts/verify-f1.sh
scripts/verify-f2.sh          # --reboot prueba además el reinicio
```

En la pistola: `requestMaintenance()` (botón "Modo técnico" del testclient) abre el panel; 7 toques en el logo
muestran el reto `XXXX-NNNNNN`. Con el ID del equipo:

```bash
$CLI unlock qr   --device dev-xxxxxxxx --challenge XXXX-NNNNNN   # PNG para escanear
$CLI unlock code --device dev-xxxxxxxx --challenge XXXX-NNNNNN   # 8 dígitos
```

Un APK de release de F2 no tiene llaves de desbloqueo, así que **no entra en kiosco** (se queda aprovisionando).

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
