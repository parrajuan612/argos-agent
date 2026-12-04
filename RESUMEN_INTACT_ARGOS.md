# Resumen de estado · argos-agent (Intact)

Actualizado: 4-dic-2026. Fuente de verdad: [docs/SDD_argos-agent.md](docs/SDD_argos-agent.md). Fases en §13.

## 1. Dónde vamos

| Fase | Rama | Estado |
|---|---|---|
| **F1 · J8 · SCRUM-81** | `feature/f1-scrum-81` → PR #1 contra `main` | ✅ Terminada. CI en verde (compilación, lint, pruebas, Device Owner en emulador API 31 y 33). **Falta: hacer merge del PR #1.** |
| **F2 · J9 · SCRUM-83 (parte local)** | `feature/f2-scrum-83` (sale de F1) | 🟡 En curso. Primer bloque hecho (protocol + estados + política). Sin PR todavía |
| F3–F6 | — | Pendientes |

### F1 (hecho)
- Módulos: `agent`, `agent-api` (AIDL `IArgosAgent`, AAR), `testclient`, `mock-server` (Ktor, rutas §10 en 501), `tools/cli` (`argos-cli ping`).
- `AgentAdminReceiver` + intents de Android 12 `GET_PROVISIONING_MODE` y `ADMIN_POLICY_COMPLIANCE`.
- Servicio AIDL que verifica el SHA-256 del certificado del llamador (§9.5); rechazos → `SecurityException` + auditoría.
- Auditoría local en Room, 30 días (§9.6). Pantalla de aprovisionamiento con logo Intact.
- CI: chequeo de secretos, ktlint, lint, pruebas, APK firmado desde secretos (si existen), `verify-f1.sh` en emulador.
- Verificado en la pistola física (API 31): Device Owner, `getApiVersion()=1` con firma permitida, `SecurityException` + auditoría con firma no permitida.

### F2 (hecho hasta ahora, commit `169c429`)
- `protocol/` (JVM, compartido): token QR firmado Ed25519 (`ARGOS1.<payload>.<firma>`, BouncyCastle), código HMAC de 8 dígitos (duraciones {15, 30}), reto `XXXX-NNNNNN`, modelo de política §9.1 con `deviceTimezone`.
- `agent/state/`: máquina de estados §5 (BLOQUEADO con prioridad, mantenimiento vence solo o al reiniciar, máx. 30 min), persistencia en almacenamiento protegido, controlador que audita.
- `agent/policy/`: plan por estado (KIOSCO / MANTENIMIENTO / BLOQUEADO) y aplicación con `DevicePolicyManager`. **Aún no se activa en el equipo** (falta la actividad HOME del kiosco).
- SDD actualizado: `deviceTimezone` y `com.vault.argos` en §9.1; pendiente de §15 resuelto.
- 57 pruebas unitarias en verde, lint sin avisos.

## 2. Qué falta de F2 (siguiente bloque)

1. `kiosk/KioskHomeActivity` (HOME persistente: arranca primero, restaura estado, `startLockTask`, abre la app Argos) y **recién ahí** conectar `PolicyEngine` + `AgentStateController` en `ArgosAgentApp`.
2. `boot/BootReceiver` (`LOCKED_BOOT_COMPLETED` / `BOOT_COMPLETED` → `AgentEvent.Boot`).
3. `kiosk/LockedActivity` (logo, mensaje, soporte +57 313 4963159, ID, motivo).
4. `maintenance/MaintenanceService`: notificación fija con cuenta regresiva + "Terminar", alarma exacta al vencer.
5. `unlock/ChallengeActivity` + `UnlockVerifier`: reto, cámara con ZXing, teclado de código, nonce de un solo uso, 5 intentos → 15 min (crece ×2). `AgentPanelActivity` con 7 toques en el logo.
6. Identidad temporal: `deviceId = dev-` + 8 caracteres de `ANDROID_ID`.
7. Llaves de desarrollo: `argos-cli dev init` → `~/.argos-dev/` (Ed25519 + secreto HMAC, **fuera del repo**); el agente debug las lee al compilar. `argos-cli unlock qr` / `unlock code`.
8. `mock-server`: `POST /admin/v1/devices/{id}/unlock-token` con `:protocol`.
9. `DebugCommandsReceiver` (solo debug): forzar estado y entregar token "como escaneado" para automatizar.
10. Activar R8 en release con reglas `keep` (AIDL, BouncyCastle, kotlinx.serialization).
11. `scripts/verify-f2.sh` + job de CI, y descubrir paquetes del fabricante para `DevPolicy.VENDOR_PACKAGES`.
12. Abrir PR de F2 contra `main` (después del merge de F1).

**Criterios de aceptación F2 (§13):** tras reinicio vuelve a KIOSCO; no se sale con botones de sistema; QR válido abre mantenimiento y vence solo; QR reusado o vencido se rechaza; 5 códigos fallidos → espera; todo auditado.

## 3. Decisiones tomadas (no re-preguntar)

- Paquete de la app Argos: **`com.vault.argos`** (ya existe, §15). En desarrollo el kiosco usa **`com.vault.argos.demo`**. Reconfirmar con Alexis.
- Paquete AIDL: `co.intact.argos.agent.api` (revisar con Alexis).
- `trustedCallers` en F1/F2: `BuildConfig.TRUSTED_CALLERS` (debug = hash de la llave debug; release = variable `ARGOS_TRUSTED_CALLERS`). F4 lo reemplaza por la política firmada.
- Versiones: AGP 9.3.2, Kotlin 2.2.10, Gradle 9.5.0 (las de `argos-app`), `compileSdk`/`targetSdk` 37, `minSdk` 29, JDK 17.
- Banda de mantenimiento = notificación fija con cuenta regresiva + "Terminar"; barra de estado habilitada en mantenimiento.
- Código HMAC con duraciones fijas {15, 30} min.
- Panel del agente: se abre con `requestMaintenance()`; 7 toques en el logo; `testclient` permitido en el kiosco en debug.
- Keyguard desactivado en KIOSCO, con `setDeviceOwnerLockScreenInfo` y `setOrganizationName`.
- `deviceTimezone: "America/Bogota"` en la política (las pistolas vienen en `Asia/Shanghai`; la hora en sí está bien).
- BouncyCastle para Ed25519; R8 en release.
- Lector de QR: cámara + ZXing (no el SDK del motor de códigos).
- Tokens de prueba generados por la CLI con llaves de desarrollo hasta F3.

## 4. Qué revisar al retomar

- [ ] **Merge del PR #1** (CI ya en verde): https://github.com/parrajuan612/argos-agent/pull/1
- [ ] Después del merge, `feature/f2-scrum-83` ya contiene F1; se puede seguir en ella y abrir su PR contra `main`.
- [ ] Alinear `main` local: `git checkout main && git pull` (si el `main` local tiene el commit viejo `d816808`: `git reset --hard origin/main`).
- [ ] Crear en GitHub los secretos de firma (llave de **desarrollo**): `AGENT_KEYSTORE_B64`, `AGENT_KEYSTORE_PASSWORD`, `AGENT_KEY_ALIAS`, `AGENT_KEY_PASSWORD`. Opcional: variable `ARGOS_TRUSTED_CALLERS`.
- [ ] Con Alexis: paquete `com.vault.argos`, contrato AIDL y botón "Modo técnico" (`requestMaintenance()`).
- [ ] Paquetes del fabricante para el kiosco. Candidatos vistos en la pistola: `com.pda.zebrascannerservice`, `com.pda.huoniscannerservice`, `com.pda.dlscanservice`, `com.niaoniao.scanner`, `com.pda.adminsetings`.

## 5. ⚠️ Cambiar de PC: la llave debug y la pistola

La pistola de pruebas (alps "pda", API 31, serial `007052212120000940`) quedó como **Device Owner** con el agente **debug firmado con la llave debug de este PC** (`~/.android/debug.keystore`). Desde otro PC, con otra llave debug, `adb install` del agente falla con `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, y Android no deja desinstalar al Device Owner.

Dos opciones:
1. **Recomendada:** copiar `~/.android/debug.keystore` de este PC al otro (USB o canal privado; **nunca por git**). Así todo sigue igual.
2. Quitar y volver a poner el Device Owner (el agente debug es `testOnly`, no hace falta restablecer):
   ```bash
   adb shell dpm remove-active-admin co.intact.argos.agent/.AgentAdminReceiver
   adb uninstall co.intact.argos.agent
   scripts/verify-f1.sh        # reinstala y hace dpm set-device-owner
   ```
   La pistola no debe tener cuentas.

## 6. Preparar el otro PC

```bash
git clone git@github.com:parrajuan612/argos-agent.git && cd argos-agent
git checkout feature/f2-scrum-83
# Requisitos: JDK 17+ (sirve el JBR de Android Studio), Android SDK con platform 37 y build-tools 36.
export JAVA_HOME=/ruta/a/jdk ANDROID_HOME=~/Android/Sdk     # o local.properties con sdk.dir=...
./gradlew ktlintCheck lint :protocol:test :agent:testDebugUnitTest :agent-api:testDebugUnitTest :mock-server:test :tools:cli:test assembleDebug
scripts/verify-f1.sh --no-build      # con la pistola conectada (ver sección 5)
```

Notas:
- Este PC no tiene KVM (no hay emulador local); las pruebas locales son en la pistola física. El CI corre el emulador API 31/33.
- Los logs de GitHub Actions piden iniciar sesión; si el job de emulador falla, el paso "Publicar diagnóstico de la falla" deja las últimas 40 líneas como anotación del check.
- Ver `README.md` para módulos, firma y secretos.
