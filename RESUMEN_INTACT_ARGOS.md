# Resumen de estado · argos-agent (Intact)

Actualizado: 16-dic-2026. Fuente de verdad: [docs/SDD_argos-agent.md](docs/SDD_argos-agent.md). Fases en §13.

## 1. Dónde vamos

| Fase (SDD §13) | Qué entrega | Estado |
|---|---|---|
| **F1** · SCRUM-81 | Proyecto, CI, Device Owner, AIDL, auditoría | ✅ En `main` (PR #1) |
| **F2** · SCRUM-83 (local) | Kiosco, modo técnico, bloqueo, QR y código | ✅ En `main` (PR #2) |
| **F3** · SCRUM-203 | Enrolamiento, identidad, token, latido | ✅ Probada en la pistola y CI verde; [PR #3](https://github.com/parrajuan612/argos-agent/pull/3) esperando merge |
| **F4** · SCRUM-83 (remota) + SCRUM-86 | Política firmada, comandos, licencia, Wi-Fi | ✅ CI verde; [PR #4](https://github.com/parrajuan612/argos-agent/pull/4) (borrador, sobre #3) |
| **F5** · SCRUM-218 | Actualización e instalación silenciosas | ✅ CI verde incl. autoactualización en emulador; [PR #5](https://github.com/parrajuan612/argos-agent/pull/5) (borrador, sobre #4) |
| **F6** | Prueba en N78 real, aprovisionamiento por QR, checklist | ⬜ Necesita la N78 |

El código de F1–F5 está terminado y probado; solo F1 y F2 están en `main`. Lo que falta para dar el agente por terminado
está en la sección 2.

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

### F3 (identidad y API del agente; contrato en `docs/agent-api.md`)
- Enrolamiento: llave EC P-256 del Keystore (firma) y una segunda RSA-2048 (solo para recibir el secreto HMAC); sesión por reto-respuesta y JWT EdDSA de 15 min.
- Un equipo nuevo entra a KIOSCO **solo después de enrolarse** (producción: extras `enrollmentToken` y `apiUrl` del QR; desarrollo: comando `enroll` por adb).
- Heartbeat cada 15 min con WorkManager, con pinning de certificados (release exige HTTPS y 2 pines en `ARGOS_API_PINS`).
- El QR de desbloqueo se valida con la hora del servidor, contada con el reloj monotónico.
- `getDeviceIdentity` / `getDeviceToken` reales por AIDL. Fondo de pantalla Intact (§17, faltaba de F2).
- `mock-server` implementa las rutas y guarda su estado en `~/.argos-dev/`; la CLI crea tokens de enrolamiento y QR.
- Verificado en la pistola el 16-dic: `verify-f1.sh`, `verify-f2.sh --reboot` y `verify-f3.sh` en verde; QR aceptado con el reloj atrasado 8 min (antes y después del contacto) y adelantado 30 min.

### F4 (administración remota; contrato en `docs/agent-api.md`)
- Documentos firmados por el servidor (política, licencia, comandos, contraseñas Wi-Fi) con el tipo dentro de lo firmado.
- Política firmada: se rechaza la de firma inválida, otro cliente o versión vieja y se conserva la anterior. Aplica marca, configuración administrada de apps, `trustedCallers` y Wi-Fi (contraseña cifrada con la llave de cada equipo).
- Comandos con `ack`, idempotentes: `LOCK`/`UNLOCK`, mantenimiento, `SYNC_POLICY`, `REBOOT`, `RESET_APP_DATA`, `WIPE`, `COLLECT_DIAGNOSTICS`, `CHECK_UPDATE`. `RESET_APP_DATA` y `WIPE` se niegan con datos sin sincronizar. `WIPE` solo está probado en unitarias.
- Licencia (§7): vencida bloquea solo con `lease.enforced` (apagado hasta tener la cláusula legal, SCRUM-234), aviso 48 h antes y la hora nunca retrocede.

### F5 (actualización remota)
- Manifiesto firmado por canal, descarga por hash, instalación silenciosa con `PackageInstaller`; verifica hash, paquete, versión y certificado del APK; ventana horaria de la política, app libre, batería y red no medida; despliegue escalonado; máximo 3 intentos.
- La autoactualización del agente solo se prueba en emulador (CI): el agente debug es `testOnly` y `PackageInstaller` no lo instala; la prueba construye uno que no lo es, y en una pistola real quitaría la vía de rescate con `dpm`.

## 2. Qué falta para terminar el agente

El detalle (diseño, criterios de aceptación, dueños y orden) está en [docs/SDD_pendientes_agente.md](docs/SDD_pendientes_agente.md).

### A. Código y revisión (lo puedo hacer yo)
1. Merge de los PRs #3 → #4 → #5 (necesita aprobación; #4 y #5 están apilados).
2. `onUpdatePending` del AIDL existe pero el agente nunca lo dispara: avisar a la app Argos cuando hay una versión esperando por `setBusy`.
3. La primera instalación de la app Argos durante el aprovisionamiento (§12 paso 4) hoy respeta la ventana 23:00–04:00: debe instalarse sin esperar.
4. Generador del QR de aprovisionamiento en la CLI (§12): URL del APK, checksum de su firma, Wi-Fi de preparación y extras `{enrollmentToken, tenantId, apiUrl}`.
5. Exponer `leaseExpiresAt` y la versión de política en `getState()` (hecho) y documentar el contrato AIDL final para Alexis.
6. Atestación: el reto lleva el primer token de enrolamiento; resolverlo antes de que el servidor la verifique.

### B. Pruebas en equipo físico (necesitan la pistola o la N78)
- Escanear un QR real con la cámara y completar el aprovisionamiento por QR desde fábrica.
- Lectura RFID dentro del kiosco: descubrir los paquetes del fabricante para `DevPolicy.VENDOR_PACKAGES`.
- APK de release (R8, firmado) instalado en un equipo.
- Observar DuraSpeed durante horas de uso.
- Checklist de salida de §12 completo en la N78: ID visible, lectura RFID, latido en el servidor.

### C. Código que depende de terceros
- Servidor real con los endpoints `/agent` (hoy solo el mock). El contrato está en `docs/agent-api.md`.
- Llaves de producción en OCI Vault y 2 respaldos fuera de línea (§11); pines de certificado del servidor.

### Fuera del código
| Quién | Qué |
|---|---|
| Alexis | Respondió SCRUM-233 el 18-dic: paquete confirmado y certificado debug entregado; propone cambios al contrato (A9). Falta su certificado de release y ajustar su app |
| Juanda | Cláusulas de bloqueo por licencia y aviso de datos (Ley 1581) |
| Rayoutek | Cotización de firmware con marca (§17) y cómo excluir el agente de DuraSpeed |
| Juan / Alexis | Llaves de producción en OCI Vault, 2 respaldos fuera de línea (§11) |
| Juan | Endpoints `/agent` en el servidor real (hoy solo el mock) |

### Cosas a vigilar

- **DuraSpeed** (función de MediaTek activa en la pistola): con la app Argos al frente bloqueó a veces el comando de
  depuración enviado por adb (`suppress to start process of staticReceiver`). El arranque, el vencimiento del
  mantenimiento, "Terminar" (también con Ajustes al frente) y el heartbeat periódico sí llegaron, en plazos de
  minutos. Si `verify-*.sh` dice que el agente no responde, traerlo al frente y repetir. Falta observarlo tras horas
  de uso.
- **Atestación (F4):** lleva como reto el primer token de enrolamiento; si ese intento falla y se usa otro token, el
  certificado queda con el reto viejo. Resolverlo antes de que el servidor la verifique.
- **Reloj y licencia (F4):** la política exige hora automática; en una pistola sin internet hay que confirmar que el
  reloj no quede mal sin forma de corregirlo.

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
- F3: el QR y el código los firma el mock-server con llaves de desarrollo (`argos-cli unlock … --server`); la llave de producción irá en OCI Vault.
- F3: puerto del mock en los scripts `18080` (`ARGOS_MOCK_PORT`); se expone al equipo con `adb reverse`, sin Wi-Fi.

## 4. Qué revisar al retomar

- [ ] Alinear `main` local: `git checkout main && git pull`.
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
git checkout feature/f3-scrum-203
# Requisitos: JDK 17+ (sirve el JBR de Android Studio), Android SDK con platform 37 y build-tools 36.
export JAVA_HOME=/ruta/a/jdk ANDROID_HOME=~/Android/Sdk     # o local.properties con sdk.dir=...
./gradlew ktlintCheck lint :protocol:test :agent:testDebugUnitTest :agent-api:testDebugUnitTest :mock-server:test :tools:cli:test assembleDebug
scripts/verify-f1.sh --no-build      # con la pistola conectada (ver sección 5)
scripts/verify-f2.sh && scripts/verify-f3.sh
```

Notas:
- Este PC no tiene KVM (no hay emulador local); las pruebas locales son en la pistola física. El CI corre el emulador API 31/33.
- Los logs de GitHub Actions piden iniciar sesión; si el job de emulador falla, el paso "Publicar diagnóstico de la falla" deja las últimas 40 líneas como anotación del check.
- Ver `README.md` para módulos, firma y secretos.
