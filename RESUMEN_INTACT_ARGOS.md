# Resumen de estado · argos-agent (Intact)

Actualizado: 16-dic-2026. Fuente de verdad: [docs/SDD_argos-agent.md](docs/SDD_argos-agent.md). Fases en §13.

## 1. Dónde vamos

| Fase | Rama | Estado |
|---|---|---|
| **F1 · J8 · SCRUM-81** | `feature/f1-scrum-81` | ✅ En `main` (PR #1). |
| **F2 · J9 · SCRUM-83 (parte local)** | `feature/f2-scrum-83` | ✅ En `main` (PR #2), CI en verde con emulador API 31 y 33. Pendientes en equipo real: §2. |
| **F3 · SCRUM-203** | `feature/f3-scrum-203` | 🟡 Construida y probada en la pistola; PR contra `main` en revisión (falta ver el emulador de CI). |
| F4–F6 | — | Pendientes |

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

## 2. Qué falta

1. Ver el job de emulador del PR de F3 (`verify-f3` se estrena ahí) y hacer el merge.
2. **Escanear un QR real** con la cámara; la lectura del token se probó por adb.
3. Descubrir los paquetes del fabricante para `DevPolicy.VENDOR_PACKAGES` (lectura RFID dentro del kiosco).
4. Probar el APK de release minificado en un equipo (R8 solo se ha compilado).
5. Para F4: la atestación lleva como reto el primer token de enrolamiento; si ese intento falla y se usa otro token,
   el certificado queda con el reto viejo. Resolverlo antes de que el servidor verifique la atestación.

**Ojo con DuraSpeed** (función de MediaTek activa en la pistola): con la app Argos al frente bloqueó el comando de
depuración enviado por adb (`suppress to start process of staticReceiver`). El arranque, el vencimiento del
mantenimiento, "Terminar" (también con Ajustes al frente) y el heartbeat periódico sí llegaron en las pruebas
(plazos de minutos). Si `verify-*.sh` dice que el agente no
responde, traerlo al frente y repetir. Falta observarlo tras horas de uso y preguntar a Rayoutek cómo desactivarlo o
excluir el agente.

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
