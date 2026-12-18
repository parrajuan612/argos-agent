# SDD · `argos-agent` — Agente de administración de pistolas Intact

| Campo | Valor |
|---|---|
| Versión | 1.0 (decisiones de producto cerradas el 4-dic-2026) |
| Fecha | 4-dic-2026 |
| Dueño | Juan Camilo (J8–J12) |
| Revisores | Alexis (contrato AIDL, A11, A28) · Gringo (aprovisionamiento) · Juanda (cláusulas legales) |
| Historias Jira | SCRUM-81 (J8), SCRUM-83 (J9), SCRUM-203 (J10), SCRUM-86 (J11), SCRUM-218 (J12) |
| Estado | Aprobado para iniciar F1. Pendientes menores en §15 (no bloquean F1) |

---

## 0. Instrucciones para Claude Code

1. Este documento es la fuente de verdad. Si algo del código contradice el SDD, se detiene y se pregunta; no se improvisa.
2. Se construye **por fases (§13)**, en orden. Cada fase termina con sus criterios de aceptación en verde y un PR propio.
3. **El backend real no existe todavía.** Todo lo que hable con el servidor usa `mock-server/` (incluido en este repo), que implementa el contrato de §10. No se espera al backend.
4. Kotlin en todo (agente, mock-server, herramientas). Sin dependencias de Google Play Services (la N78 puede no tenerlos).
5. Ningún secreto en el repositorio: llaves de firma, llaves de servidor y tokens de aprovisionamiento salen del administrador de claves (§11) o de variables de entorno de CI.
6. Toda acción de seguridad (cambio de modo, comando remoto, instalación, borrado) deja evento de auditoría (§9.6).
7. Pruebas: unitarias en JVM para la lógica (máquina de estados, verificación de firmas, políticas); instrumentadas en emulador API 31 y 33 como Device Owner (`adb shell dpm set-device-owner`).

---

## 1. Contexto y objetivo

Intact entrega pistolas RFID (hoy N78, ~$3.2M COP c/u) a clientes, posiblemente en **comodato o leasing**. Necesitamos que cada pistola:

- **Solo ejecute la app de Intact** (modo kiosco): el operario no puede salir, instalar apps ni cambiar ajustes.
- **Se pueda administrar a distancia**: bloquear, desbloquear para mantenimiento, configurar y actualizar sin ir al sitio.
- **Tenga identidad propia**, verificable por el servidor, para saber qué equipo hizo qué y con qué cliente está.
- **Proteja el activo**: si el cliente deja de pagar o el equipo se pierde, se puede bloquear.

`argos-agent` es una app Android que se instala como **Device Owner** (administrador total del dispositivo, API `DevicePolicyManager`) y cumple estas funciones. La app de operación (de Alexis, en adelante **"la app Argos"**) se mantiene enfocada en inventario y habla con el agente por una interfaz AIDL.

### 1.1 Principio de diseño
**Agnóstico de hardware** (coherente con la visión de Intact): nada específico de la N78 en el núcleo. Lo que sea del fabricante (paquetes del motor RFID, teclas físicas) va en la política como lista de paquetes permitidos, no en código.

---

## 2. Alcance

### Dentro (v1)
- Aprovisionamiento como Device Owner (QR en producción, `adb` en desarrollo).
- Modo kiosco con 3 estados operativos: **Kiosco, Mantenimiento, Bloqueado**.
- Marca Intact en todo lo que se ve después de cargar Android (§17): aprovisionamiento, kiosco, bloqueo, pantalla de bloqueo, fondo.
- Salida profesional del kiosco: **remota** desde el servidor y **local sin red** con código firmado.
- Bloqueo remoto y **licencia (lease) con vencimiento** que bloquea si el equipo pasa demasiados días sin contactar al servidor.
- Identidad criptográfica del dispositivo y token para la app.
- Política administrada firmada: restricciones, apps permitidas, Wi-Fi, configuración de la app Argos.
- Restablecimiento seguro (datos de la app) y borrado total remoto.
- Actualización silenciosa de la app Argos y del propio agente.
- Telemetría básica (latido) y registro de auditoría.
- `mock-server` + herramientas CLI para operar mientras no exista consola web.

### Fuera (v1)
- Consola web de administración (fase posterior; v1 se opera por CLI).
- Ubicación GPS del equipo (pendiente decisión legal, §15).
- Actualización de firmware/sistema operativo del fabricante.
- Notificaciones push (FCM): se usa sondeo periódico porque no se asume Google Play.
- Multiusuario Android, perfiles de trabajo, BYOD.

---

## 3. Supuestos de hardware y plataforma

| Supuesto | Valor | Cómo verificar en la N78 |
|---|---|---|
| Android | 12 (API 31) | `adb shell getprop ro.build.version.sdk` |
| Google Play Services | **Sí, confirmado en la N78** (4-dic). El agente igual no depende de él, para servir a pistolas sin Google | `adb shell pm list packages \| grep gms` |
| Aprovisionamiento por QR en el asistente inicial | Muy probable: viene en el asistente de configuración de Google, que la N78 trae. Confirmar en F2 | Restablecer de fábrica y tocar 6 veces la pantalla de bienvenida |
| Paquetes del fabricante necesarios en kiosco (servicio RFID, teclas, teclado) | Por levantar | `adb shell pm list packages -s` + prueba de lectura dentro del kiosco |
| Cámara / motor de códigos para leer QR | Sí (motor Zebra SE4710 + cámara) | Prueba con QR en pantalla de celular |

**SDK:** `minSdk 29` (Android 10, para soportar otras pistolas chinas), `targetSdk` el último estable. Funciones que exigen API mayor se activan por versión.

---

## 4. Arquitectura

```
┌──────────────── Pistola (Android, agente = Device Owner) ────────────────┐
│                                                                          │
│  ┌──────────── argos-agent ────────────┐        ┌──── App Argos ─────┐  │
│  │ StateMachine (Kiosco/Mant./Bloq.)   │  AIDL  │ Inventario:        │  │
│  │ PolicyEngine (aplica política)      │◄──────►│ Auditar · Ingresar │  │
│  │ IdentityManager (Keystore)          │        │ · Encontrar        │  │
│  │ CommandProcessor                    │        │                    │  │
│  │ UpdateManager (PackageInstaller)    │ App    │ Lee su config. con │  │
│  │ HeartbeatWorker (WorkManager)       │ Restr. │ RestrictionsManager│  │
│  │ AuditLog (Room)                     │───────►│                    │  │
│  │ UI: Aprovisionar · Bloqueado ·      │        └────────────────────┘  │
│  │     Mantenimiento · Desbloqueo      │                                 │
│  └──────────────┬──────────────────────┘                                 │
└─────────────────┼────────────────────────────────────────────────────────┘
                  │ HTTPS + pin de certificado
                  ▼
     atlas-api /agent/v1/*  (hoy: mock-server)  ◄──── CLI de administración
```

### 4.1 Frontera agente ↔ app Argos (acuerdo con Alexis)

| Responsabilidad | Agente | App Argos |
|---|---|---|
| Bloquear/desbloquear dispositivo, kiosco | ✅ | — |
| Autenticar al técnico para salir del kiosco | ✅ (pantalla propia) | Solo un botón "Modo técnico" que llama `requestMaintenance()` |
| Diagnóstico del lector RFID (A11) | — | ✅ (en su propia pantalla, dentro del kiosco) |
| Identidad de la pistola | ✅ entrega `deviceId` y token | ✅ los adjunta a sus llamadas (A28) |
| Login de usuario con PIN (A9) | — | ✅ |
| Configuración de la app (URL servidor, sede, potencia por defecto) | ✅ la entrega vía *app restrictions* | ✅ la lee con `RestrictionsManager` |
| Instalar actualizaciones | ✅ | Reporta si está ocupada (`setBusy`) |
| Saber si hay datos sin sincronizar | Pregunta | ✅ reporta (`setSyncStatus`) |

---

## 5. Estados del dispositivo

```
 [SIN_ADMINISTRAR] ──aprovisionar──► [APROVISIONANDO] ──enrolado + política──► [KIOSCO]
                                                                                │  ▲
                              comando START_MAINTENANCE o código/QR válido      │  │ timeout, END_MAINTENANCE
                                                                                ▼  │ o reinicio
                                                                          [MANTENIMIENTO]
 [KIOSCO] o [MANTENIMIENTO] ──comando LOCK o licencia vencida──► [BLOQUEADO]
 [BLOQUEADO] ──comando UNLOCK o licencia renovada──► [KIOSCO]
```

| Estado | Qué ve el usuario | Qué está permitido |
|---|---|---|
| **APROVISIONANDO** | Pantalla del agente con progreso (enrolar, política, instalar app Argos) | Nada más |
| **KIOSCO** | Solo la app Argos (pantalla de inicio fija) | App Argos + paquetes del fabricante en lista blanca + panel de información del agente. Sin barra de estado, sin instalar, sin restablecer de fábrica, sin modo seguro, sin depuración USB |
| **MANTENIMIENTO** | Banda persistente "Modo técnico · vence en mm:ss · Terminar" | Ajustes del sistema, Wi-Fi, otras apps. **Siguen prohibidos:** restablecer de fábrica, desinstalar agente/app Argos, agregar cuentas. Vuelve solo a KIOSCO al vencer (máx. configurable, por defecto 30 min) o al reiniciar |
| **BLOQUEADO** | Pantalla completa con logo Intact: "Equipo bloqueado. Soporte Intact: +57 313 4963159" (de `branding.supportPhone`) + ID del equipo + motivo (sin conexión N días / bloqueo administrativo) | Solo el agente. Sigue enviando latidos para poder ser desbloqueado. **No borra datos** |

Reglas:
- Un equipo pasa de APROVISIONANDO a KIOSCO solo cuando está enrolado (F3): sin las llaves del servidor no habría forma local de salir.
- El estado se persiste; al encender, el agente arranca primero (`BOOT_COMPLETED` + actividad de inicio persistente) y restaura el estado.
- **BLOQUEADO tiene prioridad** sobre todo; MANTENIMIENTO no puede iniciarse desde BLOQUEADO.

---

## 6. Salida del kiosco (modo técnico) — diseño "profesional"

Tres vías, todas con auditoría y caducidad. **No existe un PIN fijo compartido.**

**Quién puede activarlo:** solo el equipo TIC de Intact (rol `intact_tic` en la CLI/consola). El cliente, su supervisor y sus técnicos **nunca** pueden salir del kiosco; no existe ninguna vía local que no requiera un QR o código emitido por Intact.

### 6.1 Remota (preferida)
1. Admin ejecuta en CLI/consola: `START_MAINTENANCE {deviceId, duración, motivo}`.
2. El servidor encola el comando; el agente lo recibe en el siguiente latido (≤ 15 min) o al instante si el técnico pulsa "Buscar instrucciones" en el panel del agente.
3. El agente entra a MANTENIMIENTO y reporta `ack`.

### 6.2 Local sin red — QR firmado (principal en sitio)
1. Técnico pulsa "Modo técnico" en la app Argos (o gesto oculto en el panel del agente: 7 toques en el logo).
2. El agente muestra un **código de reto**: `deviceId corto + nonce de 6 caracteres`.
3. El admin, desde CLI/consola, genera un **token de desbloqueo**: `{deviceId, nonce, duración, emitido, vence(+10 min)}` firmado con la llave Ed25519 del servidor, presentado como **QR**.
4. El técnico escanea el QR con la pistola (cámara o motor de códigos). El agente verifica firma con la llave pública fijada en el enrolamiento, nonce y vigencia → MANTENIMIENTO.
5. Un solo uso: el nonce se invalida.
6. (Agregado en F3, 16-dic) La vigencia del token se valida con la **hora del servidor** vista en el último contacto, porque sin red el reloj de la pistola puede ir atrasado. Se cuenta con el reloj monotónico desde ese contacto; tras un reinicio, con la diferencia que tenía el reloj del equipo.

### 6.3 Local sin red — código numérico (respaldo)
Si no hay cámara útil: el admin dicta un **código de 8 dígitos** = HMAC-SHA256(`secretoDispositivo`, `nonce‖duración`) truncado. El `secretoDispositivo` se crea en el enrolamiento, vive en Android Keystore (no exportable) y en el servidor cifrado. Límite: 5 intentos fallidos → bloqueo de la pantalla de reto por 15 min (crece exponencialmente).

### 6.4 Terminar mantenimiento
Botón "Terminar" en la banda, comando `END_MAINTENANCE`, vencimiento del tiempo o reinicio. Al volver a KIOSCO el agente reaplica la política completa (por si el técnico cambió algo).

---

## 7. Protección del activo: bloqueo remoto y licencia

- **Bloqueo explícito:** comando `LOCK {mensaje}` → BLOQUEADO. `UNLOCK` lo revierte.
- **Licencia (lease):** cada latido exitoso devuelve una licencia firmada `{deviceId, tenantId, vence}`. Si el agente llega a `vence` sin renovarla → BLOQUEADO con mensaje "Sin contacto con Intact por N días".
  - `N` = **7 días para todas las pistolas** (comodato, leasing o vendidas). Al vencer queda BLOQUEADO **hasta que vuelva a tener internet** y el latido renueve la licencia; no se necesita intervención humana para desbloquear.
  - En pistolas vendidas, el contrato lo presenta como condición de la licencia de software (no como cobro), ver §15.
  - Aviso previo en el panel del agente y en la app Argos (vía `IAgentListener.onLeaseWarning`) a partir de 48 h antes. Coordina con A7c (avisos por días sin sincronizar).
- **Reloj:** se exige hora automática (`setAutoTimeRequired`/restricción de fecha) para que no se pueda atrasar el reloj y burlar la licencia; además el agente guarda el último tiempo de servidor visto y no acepta retrocesos.
- **Legal (Juanda):** el contrato de comodato/leasing debe declarar el bloqueo remoto y la licencia. No se activa en clientes sin esa cláusula (bandera `leaseEnforced` en política).

---

## 8. Identidad del dispositivo (J10)

1. En el aprovisionamiento, el QR trae un **token de enrolamiento** de un solo uso, ligado a un cliente (`tenantId`), vigente 24 h.
2. El agente genera un par de llaves **EC P-256 en Android Keystore** (StrongBox si existe; no exportable) y pide **certificado de atestación** si el hardware lo soporta.
2b. (Agregado en F3, 16-dic) Genera además un par **RSA 2048** en Keystore que solo sirve para recibir cifrado el secreto HMAC: la llave EC es de firma y no descifra.
3. `POST /agent/v1/enroll` con token, llaves públicas, atestación, serial y modelo → recibe `deviceId`, `tenantId`, **llave pública Ed25519 del servidor** (se fija y se usa para verificar política, licencia, desbloqueo y manifiestos de versión) y el secreto HMAC de §6.3 (cifrado para la llave del dispositivo).
4. Autenticación posterior: reto-respuesta. `POST /auth/challenge` → nonce; el agente firma con su llave privada; `POST /auth/token` → **token de dispositivo** (JWT, 15 min).
   El token es un JWT firmado con la Ed25519 del servidor (`alg=EdDSA`). Cuerpos de las peticiones: [agent-api.md](agent-api.md).
5. La app Argos obtiene `deviceId` y token por AIDL (`getDeviceToken`) y los envía como cabecera `Authorization: Bearer <token>` (A28; acordado con Alexis, SCRUM-233).

---

## 9. Componentes

### 9.1 Política administrada (J11)
Documento JSON versionado y **firmado** por el servidor. El agente solo aplica políticas con firma válida y `version` mayor; guarda la última buena.

```json
{
  "version": 12,
  "tenantId": "t_cafe_wm",
  "kiosk": {
    "homePackage": "com.vault.argos",
    "allowedPackages": ["com.vault.argos", "co.intact.argos.agent", "<paquetes del fabricante>"],
    "lockTaskFeatures": ["GLOBAL_ACTIONS"],
    "statusBarDisabled": true
  },
  "restrictions": {
    "disallowFactoryReset": true, "disallowSafeBoot": true, "disallowUsbDebugging": true,
    "disallowInstallUnknownSources": true, "disallowAddUser": true, "disallowModifyAccounts": true,
    "disallowUsbFileTransfer": true, "autoTimeRequired": true
  },
  "wifi": [{"ssid": "WM-Bodega", "security": "WPA2", "passwordRef": "secret:wifi/wm-bodega"}],
  "appConfig": {
    "com.vault.argos": {"serverUrl": "https://api.intact.co", "siteId": "s_castellana", "defaultPowerDbm": 26}
  },
  "maintenance": {"maxMinutes": 30},
  "lease": {"enforced": true, "days": 7},
  "heartbeat": {"intervalMinutes": 15},
  "updates": {"channel": "stable", "window": "23:00-04:00", "timezone": "America/Bogota", "requireCharging": false, "minBatteryPct": 30},
  "deviceTimezone": "America/Bogota",
  "branding": {"orgName": "Intact Solutions", "supportPhone": "+57 313 4963159", "lockScreenInfo": "Equipo de Intact Solutions · Soporte: +57 313 4963159"},
  "trustedCallers": {"com.vault.argos": ["<sha256 cert app Argos>"]}
}
```

- `appConfig` se entrega con `DevicePolicyManager.setApplicationRestrictions()`; la app Argos lo lee con `RestrictionsManager` y escucha `ACTION_APPLICATION_RESTRICTIONS_CHANGED`. Esto cubre "potencia por defecto" (A26) sin AIDL.
- Aplicación **idempotente**: aplicar dos veces la misma política no cambia nada.
- Las contraseñas Wi-Fi viajan cifradas, nunca en texto plano en logs.
- `deviceTimezone` (agregado en F2, 4-dic-2026): zona horaria que el agente fija en el equipo con `setTimeZone` (las pistolas vienen de fábrica en `Asia/Shanghai`). No confundir con `updates.timezone`, que solo define la ventana de actualizaciones.

### 9.2 Comandos remotos
Entregados en la respuesta del latido; cada uno con `id`, `tipo`, `parámetros`, `vence`, firma. El agente responde `ack` con resultado.

| Comando | Efecto | Salvaguarda |
|---|---|---|
| `LOCK` / `UNLOCK` | Entra/sale de BLOQUEADO | — |
| `START_MAINTENANCE` / `END_MAINTENANCE` | Modo técnico | Duración ≤ `maintenance.maxMinutes` |
| `SYNC_POLICY` | Descarga y aplica política ya | — |
| `CHECK_UPDATE` | Busca versión nueva ya | Respeta `setBusy` |
| `RESET_APP_DATA` | Borra datos de la app Argos (`clearApplicationUserData`) | Rechaza si la app reporta datos sin sincronizar, salvo `force=true` |
| `WIPE` | Restablecimiento de fábrica (`wipeData`) | Requiere doble confirmación en CLI. Evaluar en F4 la protección contra restablecimiento (`setFactoryResetProtectionPolicy`, API 30+) para que un equipo borrado no quede usable sin Intact |
| `REBOOT` | Reinicia (`DevicePolicyManager.reboot`) | Respeta `setBusy` salvo `force=true` |
| `COLLECT_DIAGNOSTICS` | Sube logs del agente | Sin datos de inventario |

### 9.3 Actualización remota (J12)
1. El agente consulta `GET /agent/v1/releases?channel=` → **manifiesto firmado**: `{package, versionCode, url, sha256, signingCertSha256, minAgentVersion, rollout}`.
2. Condiciones para instalar: firma del manifiesto válida, `versionCode` mayor al instalado, dentro de la ventana **23:00–04:00 en la zona horaria del país del cliente** (`updates.timezone` de la política, no la del teléfono) o `CHECK_UPDATE` explícito, app Argos no ocupada (`setBusy=false`), batería ≥ mínimo, red no medida.
3. Descarga → verifica `sha256` → verifica que el certificado del APK coincide con `signingCertSha256` fijado → instala con `PackageInstaller` (silencioso por ser Device Owner).
4. Resultado por broadcast → `ack` + evento de auditoría. Si falla, reintento con espera exponencial, máximo 3 por versión.
5. **Autoactualización del agente:** mismo flujo sobre su propio paquete. El agente sigue siendo Device Owner porque conserva paquete y firma. **Por eso perder la llave del agente es catastrófico (§11).**
6. **Despliegue escalonado:** canal `canary` (pistolas internas de Intact) antes de `stable`.
7. Sin regresión de versión en v1 (Android no permite bajar versión sin desinstalar). Se corrige publicando una versión mayor.

### 9.4 Latido y comunicación
- `WorkManager` periódico (15 min, el mínimo de Android), más al arrancar, al recuperar red y al pulsar "Buscar instrucciones".
- Envía: estado, versión de agente y app, versión de política, batería, almacenamiento, señal Wi-Fi, último sync de la app (`setSyncStatus`), eventos de auditoría pendientes.
- Recibe: licencia renovada, versión de política vigente, comandos pendientes.
- HTTPS con **fijación de llave pública** del servidor (más una llave de respaldo). Sin red: todo se encola y se reintenta.

### 9.5 Interfaz AIDL (`agent-api`)
Módulo publicado como AAR para que la app Argos lo consuma.

```aidl
interface IArgosAgent {
    int getApiVersion();
    DeviceIdentity getDeviceIdentity();            // deviceId, tenantId, serial, enrolled
    AgentState getState();                         // modo, policyVersion, leaseExpiresAt
    void getDeviceToken(ITokenCallback cb);        // asíncrono; renueva si vence
    void setBusy(boolean busy, String reason);     // p. ej. "auditoría en curso"
    void setSyncStatus(int unsyncedCount, long lastSyncAt);
    void requestMaintenance();                     // abre la pantalla de desbloqueo del agente
    void registerListener(IAgentListener l);       // onStateChanged, onLeaseWarning, onUpdatePending
    void unregisterListener(IAgentListener l);
}
```

**Seguridad del canal:** en cada llamada el agente toma `Binder.getCallingUid()`, resuelve el paquete y compara el SHA-256 de su certificado de firma con `trustedCallers` de la política. Así la app y el agente pueden tener **llaves distintas** y funciona desde API 29. Cualquier otro llamador recibe `SecurityException` y se registra.

### 9.6 Auditoría
Tabla local (Room) con `{ts, tipo, actor(local|remoto|sistema), detalle, resultado}`; se sube en el latido y se conserva 30 días local. Eventos mínimos: cambio de estado, intento de desbloqueo (ok/fallido), comando recibido/ejecutado, política aplicada, instalación, llamador AIDL rechazado.

---

## 10. Contrato con el servidor (agregar a `argos-api.yaml`, tag `agent`)

| Método | Ruta | Uso |
|---|---|---|
| POST | `/agent/v1/enroll` | Enrolamiento con token de un solo uso |
| POST | `/agent/v1/auth/challenge` | Nonce para autenticación |
| POST | `/agent/v1/auth/token` | Token de dispositivo (JWT 15 min) |
| POST | `/agent/v1/heartbeat` | Telemetría → licencia, versión de política, comandos |
| GET | `/agent/v1/policy` | Política firmada vigente |
| POST | `/agent/v1/commands/{id}/ack` | Resultado de comando |
| GET | `/agent/v1/releases` | Manifiesto firmado por canal |
| POST | `/agent/v1/events` | Lote de auditoría (si no cupo en el latido) |
| POST | `/admin/v1/enrollment-tokens` | Crear token de enrolamiento (CLI) |
| POST | `/admin/v1/devices/{id}/commands` | Encolar comando (CLI) |
| POST | `/admin/v1/devices/{id}/unlock-token` | Generar QR/código de desbloqueo (CLI) |
| PUT | `/admin/v1/tenants/{id}/policy` | Publicar política (CLI) |

`mock-server/` (Ktor) implementa todo esto con almacenamiento en memoria/archivo y firma con una llave de desarrollo. Cuando el backend tenga dueño, se implementa en `atlas-api` contra el mismo contrato.

---

## 11. Llaves y secretos

| Llave | Para qué | Dónde vive | Si se pierde |
|---|---|---|---|
| Firma del **agente** (Android keystore) | Firmar APK del agente | Administrador de claves + 2 respaldos cifrados fuera de línea (custodios: CEO y CTO) | **Catastrófico:** no se puede actualizar el agente en ninguna pistola sin restablecerla de fábrica |
| Firma de la **app Argos** | Firmar APK de la app | Igual que la anterior, llave distinta | Grave: no se puede actualizar la app |
| Ed25519 del **servidor** | Firmar política, licencia, desbloqueo, manifiestos | Administrador de claves; nunca sale del servidor | Grave: hay que rotar (§11.1) |
| TLS / pin | HTTPS | Proveedor del certificado; se fijan llave principal + respaldo | Medio |

- **Administrador de claves recomendado:** OCI Vault (ya están en Oracle) o un gestor tipo Bitwarden Secrets/1Password. CI obtiene la llave en tiempo de compilación; nunca queda en disco del runner ni en el repo.
- **Rotación (11.1):** la política puede llevar una segunda llave pública "siguiente"; el agente acepta ambas durante la transición.

---

## 12. Aprovisionamiento (lo hace Gringo antes de entregar)

**Producción (QR) — método oficial; lo ejecuta Gringo.** Meta inicial: 20 pistolas.

**Pasos:**
1. Restablecer de fábrica la N78. En la bienvenida, tocar 6 veces → lector QR.
2. Escanear QR generado por la CLI con: URL de descarga del APK del agente, checksum de su firma, Wi-Fi de la estación de preparación y extras `{enrollmentToken, tenantId, apiUrl}`.
3. Android instala el agente como Device Owner. El agente implementa los intents obligatorios desde Android 12: `GET_PROVISIONING_MODE` y `ADMIN_POLICY_COMPLIANCE`.
4. El agente enrola, descarga política, instala la app Argos por el flujo de §9.3 y entra en KIOSCO.
5. Checklist de salida: ID visible en panel, lectura RFID dentro del kiosco OK, latido recibido en servidor.

**Desarrollo:** `adb shell dpm set-device-owner co.intact.argos.agent/.AgentAdminReceiver` (requiere equipo sin cuentas).

**Riesgo:** algunas ROM chinas no traen el lector QR del asistente. Plan B: aprovisionamiento por `adb` en la estación de Gringo (válido para flota pequeña).

---

## 13. Plan por fases (mapeo a Jira)

| Fase | Historia | Entregable | Criterios de aceptación |
|---|---|---|---|
| **F1** | J8 · SCRUM-81 | Repo `argos-agent` (módulos `agent`, `agent-api`, `mock-server`, `tools/cli`), CI (compilar, lint, pruebas, APK firmado desde secretos), `DeviceAdminReceiver`, intents de aprovisionamiento, servicio AIDL con verificación de llamador, auditoría local | En emulador API 31 queda como Device Owner por adb; una app de prueba con firma permitida llama `getApiVersion()`; una no permitida recibe `SecurityException` y se audita; CI verde sin secretos en repo |
| **F2** | J9 · SCRUM-83 (parte local) | Máquina de estados, KIOSCO, MANTENIMIENTO, BLOQUEADO; desbloqueo con QR firmado y código HMAC; pantallas del agente | Tras reinicio vuelve a KIOSCO; no se puede salir con botones de sistema; QR válido abre mantenimiento y vence solo; QR reusado o vencido se rechaza; 5 códigos fallidos → espera; todo auditado |
| **F3** | J10 · SCRUM-203 | Llaves en Keystore, enrolamiento, reto-respuesta, token, latido, `getDeviceToken` | Enrola contra mock-server; token se renueva solo; latido llega cada 15 min y al recuperar red; app de prueba obtiene token por AIDL |
| **F4** | J9 · SCRUM-83 (parte remota) + J11 · SCRUM-86 | Comandos remotos, licencia, política firmada, app restrictions, Wi-Fi, `RESET_APP_DATA`, `WIPE` | `LOCK`/`UNLOCK` desde CLI en ≤ 1 latido; licencia vencida bloquea; política con firma inválida se rechaza y se conserva la anterior; `RESET_APP_DATA` se niega con datos sin sincronizar |
| **F5** | J12 · SCRUM-218 | Manifiesto, instalación silenciosa, autoactualización, canal canary | Instala versión nueva sin tocar pantalla; rechaza APK con hash o certificado distinto; no instala con `setBusy=true`; autoactualización conserva Device Owner |
| **F6** | — | Prueba en N78 real + aprovisionamiento QR + checklist de Gringo | Checklist §12 completo en la N78 física |

Orden sugerido con el resto del trabajo de Juan: F1 → (J4, J5 para desbloquear a Alexis) → F2 → F3 → F4 → F5 → F6.

---

## 14. Riesgos

| Riesgo | Impacto | Mitigación |
|---|---|---|
| Servicios del fabricante (motor RFID, tecla de gatillo) no funcionan dentro del kiosco | Alto | Levantar paquetes en F2 con la N78 y ponerlos en `allowedPackages` |
| ROM sin aprovisionamiento por QR | Medio | Plan B por adb (§12) |
| Pérdida de la llave del agente | Crítico | Administrador de claves + 2 respaldos fuera de línea + procedimiento escrito |
| Backend sin dueño | Alto para producción | Contrato §10 + mock-server; asignar dueño antes de F6 |
| Bloqueo remoto sin respaldo contractual | Legal | Bandera `leaseEnforced` apagada hasta tener cláusula |
| Sondeo de 15 min se siente lento para desbloqueo remoto | Bajo | Botón "Buscar instrucciones" y vía QR local |

---

## 15. Decisiones cerradas (4-dic-2026)

| # | Tema | Decisión |
|---|---|---|
| 1 | Quién prepara las pistolas | **Gringo**, en Intact, antes de entregar. El cliente las recibe listas |
| 2 | Método de preparación | **QR** (oficial). Adb solo como plan B si la ROM no lo permite. Meta: 20 pistolas |
| 3 | Quién activa el modo técnico | **Solo TIC de Intact.** El cliente nunca |
| 4 | Sin internet | Funciona hasta **7 días**; luego BLOQUEADO hasta recuperar conexión. Aplica a todas las pistolas |
| 5 | Actualizaciones | **23:00–04:00 hora del país del cliente**, o cuando Intact lo ordene |
| 6 | Duración del modo técnico | **30 minutos** |
| 7 | Pantalla de bloqueo / soporte | "Equipo de Intact Solutions · Soporte: +57 313 4963159" (número de Gringo). Vive en la política: se cambia sin publicar versión cuando exista una línea de soporte de empresa |
| 8 | Google Play en la N78 | Sí |
| 9 | Administrador de claves | OCI Vault; custodios Juan y Alexis; 2 respaldos cifrados fuera de línea |
| 10 | Endpoints del agente en el servidor | Los implementa Juan |
| 11 | Wi-Fi | Redes precargadas por política; cambios solo en modo técnico |
| 12 | Logo | Vector generado del PNG (`intact_solutions_logo.svg` oscuro y `_blanco.svg`). Sirve para pantallas; para grabado en carcasa conviene el archivo original del diseñador |

### Pendientes (no bloquean F1)
- ~~Nombre de paquete de la app Argos~~ **Resuelto (4-dic):** la app ya existe como `com.vault.argos` y se respeta (en desarrollo, `com.vault.argos.demo`). Reconfirmar con Alexis. El del agente queda fijo: `co.intact.argos.agent`.
- **Juanda:** cláusulas de bloqueo por licencia (comodato y venta) y aviso de tratamiento de datos (Ley 1581). Sin GPS en v1.
- **Paquetes del fabricante** necesarios dentro del kiosco: se levantan en F2.
- **Cotización de firmware con marca** a Rayoutek (§17).

## 16. Decisión: agente propio vs. Android Management API de Google

Con Google Play en la N78 se evaluó usar la API de administración de Google en vez de construir el agente. **Se descarta para Intact** porque:
- Sus reglas de uso prohíben soluciones de "pago a plazos" atadas a arriendo de hardware para controlar el uso del equipo, que es justo la licencia/bloqueo de §7 para comodato.
- Exige aprobación de Google con justificación comercial y tiene cuota de 500 dispositivos por proyecto.
- Requiere Google Play: no sirve para pistolas chinas sin Google, contra la visión agnóstica.

Se mantiene el agente propio (Device Owner). Se puede reevaluar solo para clientes que compren la pistola y no necesiten bloqueo por pago.

## 17. Marca Intact en la pistola (rebranding)

El encendido de Android tiene 3 pantallas, y no todas se pueden cambiar con software:

| Pantalla | Qué es | ¿La cambia el agente? | Cómo se cambia |
|---|---|---|---|
| 1. Logo de arranque | Imagen fija del cargador de arranque (hoy "Rayoutek") | **No** | Firmware del fabricante (partición `logo`/`splash`) |
| 2. Animación de arranque | Animación mientras carga Android | **No** | Firmware del fabricante (`bootanimation.zip` en partición de sistema) |
| 3. Después de cargar | Configuración, pantalla de bloqueo, inicio | **Sí** | Agente: pantallas de aprovisionamiento con marca Intact, fondo de pantalla, mensaje en pantalla de bloqueo (`setDeviceOwnerLockScreenInfo`), nombre de organización, kiosco con logo |

**Camino recomendado para 1 y 2: pedírselo al fabricante (personalización OEM).** Es un servicio habitual de los fabricantes chinos de terminales: entregan un firmware con logo y animación del cliente, a veces también nombre de modelo y logo grabado en la carcasa, normalmente con pedido mínimo.

**No recomendado: rootear o desbloquear el cargador de arranque** para cambiarlo nosotros. Rompe el arranque verificado, puede invalidar la garantía y la certificación de Google Play y no escala a una flota.

**Entra al plan como F7 (paralela, sin código):** Gringo/Juan piden a Rayoutek la cotización; Juan entrega los archivos de marca. Lo de la pantalla 3 se construye dentro de F2.

**Archivos que pedirá el fabricante (preparar con el logo de Intact Solutions):**
- Logo de arranque: PNG/BMP a la resolución exacta de la pantalla de la N78, fondo sólido.
- Animación: secuencia de PNG (o el logo fijo + color de fondo) y duración.
- Nombre del modelo a mostrar (p. ej. "Intact N78"), si se cambia.
- Logo para carcasa (vector), si se graba.
