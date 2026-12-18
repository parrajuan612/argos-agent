# SDD de lo que falta · argos-agent

Complementa a [SDD_argos-agent.md](SDD_argos-agent.md) (la fuente de verdad del diseño) y no lo reemplaza. Aquí está solo
lo que falta para dar el agente por terminado y avisarle a Alexis. Estado de partida: F1–F5 en `main` (`64882ae`).

Convenciones: **S** = menos de medio día, **M** = 1–2 días, **L** = más de 2 días de trabajo de Claude + revisión.
"Dueño" es quien tiene que mover la pieza; los tickets son de Jira (proyecto SCRUM).

## 1. Qué significa "agente terminado"

El agente se da por terminado, y se le avisa a Alexis, cuando se cumple **todo** esto:

1. Código de los bloques A1–A11 en `main`, con CI verde.
2. Alexis recibió el módulo `agent-api` (AAR) y la guía de integración, y su app habla con el agente en la pistola de pruebas.
3. El checklist de §12 del SDD (ID visible, lectura RFID dentro del kiosco, latido en el servidor) pasa en **una N78 real**
   aprovisionada por QR desde fábrica.
4. Hay un servidor que cumple `docs/agent-api.md` (el real o, para el piloto, el mock desplegado) y llaves de producción
   con respaldo.
5. Si se va a exigir licencia a un cliente, existe la cláusula legal; sin ella `lease.enforced` queda apagado.

Los puntos 1 y 2 se pueden cerrar sin la N78. Mi propuesta es avisarle a Alexis al cerrar **1 y 2**, y decirle que la
prueba en N78 viene después.

## 2. Roadmap

| Hito | Contenido | Necesita | Resultado |
|---|---|---|---|
| **H1 · Código sin hardware** | A1–A11 | Solo a Claude | Agente completo en `main` |
| **H2 · Integración con Alexis** | A1 entregado, C5 | Alexis | Su app usa el agente en la pistola de pruebas |
| **H3 · Aprovisionamiento** | A4, B1, B5 | N78 + Gringo (C4) | N78 aprovisionada por QR desde fábrica |
| **H4 · Equipo físico** | B2–B6 | N78 | Checklist de §12 en verde |
| **H5 · Producción** | C1–C3, C6 | Juan, Alexis, Juanda | Servidor real, llaves y cláusula legal |

H1 y H2 corren en paralelo con la espera de la N78. H3 y H4 no empiezan sin hardware. H5 puede ir antes, pero no bloquea
el aviso a Alexis.

## 3. Bloque A · Código (Claude)

| ID | Tema | Tam. | Dependencia |
|---|---|---|---|
| A1 | Guía de integración para Alexis y publicación del AAR | M | — |
| A2 | `onUpdatePending` | S | — |
| A3 | Primera instalación de la app Argos sin esperar la ventana | S | — |
| A4 | `argos-cli provisioning-qr` | M | A3 para probarlo completo |
| A5 | Atestación con reto estable | M | — |
| A6 | Política de reloj para equipos sin internet | S | decisión |
| A7 | Endurecer la compilación de release | M | llaves de pruebas |
| A8 | Protección contra restablecimiento (FRP) y pruebas de contrato | M | decisión |
| A9 | Contrato AIDL v1 con Alexis (token, errores, listener, modo técnico) | M | acuerdo con Alexis |
| A10 | Conectividad del técnico: poder poner el Wi-Fi con el kiosco puesto | M | decisión |
| A11 | Certificado de la app Argos de desarrollo en `trustedCallers` | S | — |

### A1 · Guía de integración y AAR
- **Problema:** el módulo `agent-api` solo se compila localmente y no hay guía; Alexis tendría que leer el código.
- **Diseño:** `docs/integracion-argos-app.md` con: `queries` y permiso de `bindService`, el `bindIntent`, uso de
  `getDeviceToken` (token de 15 min, renovación), `setBusy`/`setSyncStatus` (cuándo llamarlos), el botón "Modo técnico"
  (`requestMaintenance()`), `IAgentListener` y errores (`SecurityException`). AAR adjunto a un release de GitHub con su
  SHA-256 y la versión de la API.
- **Aceptación:** una persona que no conoce el repo integra el AAR en un proyecto vacío siguiendo solo la guía; el
  `testclient` es el ejemplo de referencia.

### A2 · `onUpdatePending`
- **Diseño:** cuando `UpdateManager` no instala por `app_ocupada` (o por ventana), avisar una sola vez por versión a los
  oyentes: `onUpdatePending(packageName, versionCode)`. Al terminar la instalación se deja de avisar.
- **Aceptación:** prueba unitaria (se emite una vez, no se repite en cada latido) y `verify-f5.sh` ve el aviso con
  `setBusy=true`.

### A3 · Primera instalación sin ventana
- **Problema:** durante el aprovisionamiento (§12 paso 4) la app Argos aún no está instalada y hoy esperaría a las 23:00.
- **Diseño:** si el paquete de `homePackage` no está instalado, la ventana horaria no aplica; sí aplican firma, hash,
  certificado, batería y red.
- **Aceptación:** prueba unitaria y un caso en `verify-f5.sh` desinstalando la app de pruebas.

### A4 · QR de aprovisionamiento
- **Diseño:** `argos-cli provisioning-qr --apk-url … --apk-file … --tenant … --api-url … [--wifi-ssid … --wifi-password …
  --wifi-security WPA]` imprime el JSON de Android y lo escribe como PNG. Claves: componente administrador
  (`co.intact.argos.agent/.AgentAdminReceiver`), `PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION`,
  `PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM` (SHA-256 del certificado del APK en base64url), Wi-Fi, y en
  `PROVISIONING_ADMIN_EXTRAS_BUNDLE` los datos `{enrollmentToken, tenantId, apiUrl}`. El token se pide al servidor.
- **Aceptación:** pruebas unitarias del JSON y del checksum; el QR se lee con ZXing y el agente lo consume en un emulador
  (`ADMIN_POLICY_COMPLIANCE` ya existe). La prueba con la N78 va en B1/B5.
- **Riesgo:** el QR lleva el token de enrolamiento y, si se incluye, el Wi-Fi: es un secreto, un solo uso y con
  vencimiento corto (ya lo es en el mock: 24 h).

### A5 · Atestación con reto estable
- **Problema:** la llave de firma se crea con el primer token de enrolamiento como reto; si ese intento falla y se usa otro
  token, el certificado conserva el reto viejo y el servidor no podría verificarlo.
- **Diseño:** guardar con qué reto se creó la llave y **regenerarla** cuando el reto del intento es otro (la llave aún no
  se registró en ningún servidor). Opcionalmente, un nonce del servidor para el enrolamiento.
- **Aceptación:** prueba unitaria con `DeviceCrypto` falso: dos intentos con tokens distintos terminan con la llave del
  segundo; el enrolamiento que ya tuvo éxito nunca regenera.

### A6 · Reloj sin internet
- **Problema:** la política exige hora automática; una pistola sin red puede quedar con el reloj mal y sin forma de
  corregirlo, y el QR de desbloqueo y la licencia dependen del reloj.
- **Decisión pendiente (Juan):** (a) aceptar el riesgo porque el reloj ya no afecta lo crítico (la hora del servidor se
  guarda y no retrocede), o (b) permitir al técnico corregir la hora en modo mantenimiento. Mi recomendación: (a) y
  documentarlo en la checklist.

### A7 · Compilación de release
- **Diseño:** compilar el APK de release con R8 y llaves de prueba, comprobar que arranca en la pistola
  (`verify-f1`, `verify-f3`) y que los pines/`trustedCallers` salen de variables, no del código. Reintento de la descarga
  de dependencias en CI (un 429 de Maven Central ya costó un re-run) y crear los secretos de firma de desarrollo.
- **Aceptación:** `verify-f1/f3` pasan con el APK de release en la pistola; la CI no falla por un 429 aislado.

### A8 · FRP y pruebas de contrato
- **FRP:** el SDD §9.2 pide evaluar `setFactoryResetProtectionPolicy` (API 30+) para que un equipo borrado con `WIPE` no
  quede usable sin Intact. Entregable: una evaluación corta con recomendación; implementar solo si se decide.
- **Contrato:** una suite que, apuntando a cualquier URL, ejecute el flujo enrolar → token → latido → política → comando →
  ack → licencia → release contra `docs/agent-api.md`. Sirve para validar el servidor real (C1) sin mirar el código.
- **Aceptación:** la suite pasa contra el mock y falla con un mensaje claro si una ruta cambia.

### A9 · Contrato AIDL v1 (respuesta de Alexis, SCRUM-233)
Alexis respondió el 18-dic. Se acepta lo siguiente; los nombres de arriba son los suyos y los de abajo los del agente.

| Tema | Lo que propone | Decisión |
|---|---|---|
| Token (§5) | El agente es dueño del token y de su renovación; la app lo pide por AIDL. | **Se acepta.** Hoy ya es así. El agente no usa *refresh token*: renueva con reto–respuesta y firma de su llave, y esa llave nunca sale del Keystore. |
| Cabecera | `Authorization: Bearer`, no `X-Device-Token`. | **Se acepta.** Es la app quien la pone; se corrige el SDD (§8, A28). |
| `getDeviceToken` | Devolver `accessToken`, `expiresAt`, `deviceId`, `clientId`. | Hoy da `token` y `expiresAt`; `deviceId` y `tenantId` (= `clientId`) salen de `getDeviceIdentity`. Se agregan al callback para ahorrar una llamada. |
| `refreshToken(rejectedToken)` | Asíncrono; si el rechazado ya no es el vigente, devuelve el vigente sin ir al servidor. | **Nuevo.** |
| Errores tipados | `NOT_ENROLLED`, `REVOKED` (403), `NETWORK` (se conserva el token). | Hoy hay códigos en `ArgosAgentApi`; se revisan y se agrega `REVOKED`. |
| `getDeviceIdentity` | `hardwareId`, `deviceId`, `clientId`. | `hardwareId` = serial del equipo; `clientId` = `tenantId`. Se documenta la equivalencia. |
| Listener | `onTokenChanged`, `onEnrollmentLost`, `onMaintenanceStateChanged(active)`. | **Nuevos.** `onUpdatePending` es A2. |
| `getState` | Incluir `agentVersionCode`. | **Se acepta.** |
| Modo técnico (§4) | 7 toques en el número de versión de su app → `requestMaintenance()`; el agente valida el código sin red y con límite de intentos; si es válido avisa por el listener y la app abre su diagnóstico. | **Se acepta el flujo.** Cambios en el agente: `requestMaintenance()` abre **directo la pantalla del reto** (hoy hay un segundo gesto de 7 toques en el logo; sobra si ya hubo uno en su app); avisa antes si hay auditoría en curso (`setBusy`); y emite `onMaintenanceStateChanged`. |
| Código técnico | El agente lo recibe del servidor. | **No hace falta.** El código se calcula con HMAC a partir del reto que muestra la pistola y el secreto por equipo que el agente ya guarda; el técnico lo obtiene con la CLI o el panel de Intact y se valida sin red. Hay límite de intentos con espera creciente. |
| `setBusy` / `setSyncStatus` | La app los llama al empezar y terminar una auditoría y en cada cambio de la bandeja. Si no responde, asumir auditoría en curso. | **Se acepta.** Falta el "si no responde": un vigilante que trate `busy` como verdadero si pasan N minutos sin señal de la app (a decidir N). |

**Configuración administrada (§7):** no requiere cambios en el agente; `appConfig` es libre y se entrega tal cual. Se aceptan
`powerMinDbm`/`powerMaxDbm` (mandan), `defaultPowerDbm` (propone), `serverUrl` (con lista de dominios compilada en la app),
`soundEnabled`, `vibrationEnabled` y `sessionTimeoutMin`; se **quita `siteId`** (la sede la decide el backend). Hay que
actualizar los ejemplos de política y de `verify-f4.sh` y definirlo en la política de producción. El Wi-Fi sigue siendo del
agente (ya está en la política).

**Aceptación:** Alexis integra contra una versión del AAR con estos cambios y el `testclient` cubre cada llamada.

### A10 · Conectividad con el kiosco puesto
- **Problema (probado en la pistola):** con el equipo en KIOSCO el técnico no llega a Ajustes ni al Wi-Fi sin entrar antes a
  mantenimiento, y para eso hay que poder generar el código (CLI + reto). En pruebas con un solo equipo y sin red, esto
  bloquea el trabajo.
- **Opciones:** (a) desde la pantalla de aprovisionamiento/panel del agente, un acceso "Wi-Fi" que no exija red;
  (b) en mantenimiento, el panel ya tiene el botón de Wi-Fi: documentar el camino completo; (c) Wi-Fi de la estación en el
  QR de aprovisionamiento (A4) y en la política una vez enrolado.
- **Mientras tanto (desarrollo):** `adb shell cmd wifi connect-network "<red>" wpa2 "<clave>"` (se probó que `cmd wifi`
  responde en la pistola).
- **Decisión pendiente (Juan):** cuál de (a)–(c) vale para producción. Mi recomendación: (c) + (b); (a) abre una puerta más.

#### A10b · Ajustes básicos sin código de técnico (propuesta, 18-dic)
Pregunta de Juan: si un cliente cambia de red o quiere usar SIM, no puede necesitar un QR ni un técnico con código; pero
tampoco se deja la pistola abierta. Se separa en **tres niveles**:

| Nivel | Quién | Qué puede | Cómo |
|---|---|---|---|
| 1. Remoto | la empresa desde el servidor | red Wi-Fi nueva, APN de la SIM, brillo/volumen/tiempo de pantalla por defecto | política firmada (Wi-Fi ya existe en F4; APN con `addOverrideApn`, solo Device Owner) |
| 2. Ajustes básicos | cualquier operario, **sin código** | cambiar de Wi-Fi, ver el estado de la SIM/datos, brillo, volumen, ver batería | pantalla propia del agente, abierta desde la app Argos (un engranaje que llama a `openBasicSettings()`) y de forma automática cuando no hay red |
| 3. Mantenimiento | técnico con código | todo lo demás (Ajustes completos, otras apps) | reto y código como hoy |

La política decide qué trae el nivel 2 (`basicSettings: {wifi, mobileData, brightness, volume}`), de modo que un cliente
estricto puede dejarlo vacío. El nivel 1 no sirve por sí solo: si la red cambió, la pistola queda sin conexión y no recibe la
política; por eso el nivel 2 es necesario.

**Qué se verificó en la N78 (adb, 18-dic):**
- Existen `Settings.Panel` de Internet (`android.settings.panel.action.INTERNET_CONNECTIVITY`, Wi-Fi y datos móviles en un
  solo panel), de volumen, ajustes de pantalla y de red móvil. Son pantallas de `com.android.settings`.
- Hay ranura de SIM (`gsm.sim.state=ABSENT,ABSENT`); no hay SIM puesta, así que lo de datos móviles no se pudo probar de punta a punta.
- El brillo se puede leer; el agente **no** tiene `WRITE_SETTINGS` (modo `default`), así que no puede escribirlo directamente.

**Diseño y riesgos:**
- Wi-Fi: pantalla propia con SSID + clave (misma ruta `WifiManager` que F4, que sí funciona). Lista de redes visibles queda
  sujeta a probar `startScan` sin permiso de ubicación; si falla, se escribe el SSID a mano.
- Datos móviles/SIM: Android 11+ no deja a un Device Owner encender o apagar los datos por API; lo que sí puede es fijar el
  APN y bloquear roaming. Con SIM puesta, los datos suelen quedar activos solos. Para activar/desactivar se abre el panel
  de Internet de Ajustes **durante una ventana corta** con `com.android.settings` permitido en lock task (se cierra solo a
  los 5 minutos o al salir). Es la parte menos blindada: hay que medir en la N78 qué más alcanza el usuario desde el panel.
- Brillo y volumen: se usa el panel de volumen de Ajustes y, para brillo, la pantalla de pantalla de Ajustes en la misma
  ventana; alternativa si no queda bien: dar a la app `WRITE_SETTINGS` por appop con el provisioning y usar un control propio.
- Todo se audita (`BASIC_SETTINGS_OPENED`, red cambiada) y la ventana nunca permite Ajustes completos: las restricciones de
  usuario del Device Owner (restablecer de fábrica, depuración, usuarios nuevos) siguen puestas.

**Conclusión:** es viable. Wi-Fi y brillo/volumen son seguros de hacer; datos móviles es viable con la ventana corta pero
necesita probarse con una SIM real. Orden propuesto: (1) `openBasicSettings()` + pantalla Wi-Fi y estado; (2) panel de Internet
y volumen en ventana corta; (3) APN por política; (4) prueba con SIM.

### A11 · Certificado de la app Argos de desarrollo
- **Dato de Alexis:** certificado debug de su máquina `CC:A7:1B:4F:A8:70:07:0E:D9:E4:42:CA:13:89:AE:BF:00:AE:0F:96:EE:20:BA:3A:06:94:59:9A:36:14:56:2A`
  (el de la APK demo instalada en su celular). Una APK compilada en otro computador lleva otra huella. No hay certificado de
  release todavía.
- **Diseño:** agregarlo como `com.vault.argos.demo` en los `trustedCallers` de las compilaciones debug, sin tocar release.
  La marca alterna (`com.vault.argos.alterna[.demo]`) queda fuera: el kiosco filtra por paquete.
- **Aceptación:** prueba unitaria de `StaticTrustedCallers` con ese paquete y huella.

## 4. Bloque B · Equipo físico (pistola de pruebas y N78)

| ID | Prueba | Necesita | Aceptación |
|---|---|---|---|
| B1 | Escanear un QR real con la cámara | pistola | el QR de desbloqueo abre el mantenimiento |
| B2 | RFID y gatillo dentro del kiosco | N78 + C4 | lectura RFID dentro del kiosco sin salir de él |
| B3 | APK de release en el equipo | A7 | arranca, enrola y late |
| B4 | DuraSpeed durante horas | pistola o N78 + C4 | el agente sigue latiendo sin tocar la pantalla |
| B5 | Aprovisionamiento por QR desde fábrica | N78 + A4 + C6 | la N78 queda Device Owner, enrolada y en KIOSCO |
| B6 | Checklist de salida §12 | B2, B5 | ID visible, RFID OK, latido en el servidor |
| B7 | `WIPE` en un equipo desechable | decisión de Juan | borra y queda protegido (A8) |

**Lo que dijo Alexis sobre B2 (la lectura RFID de la app):**
- La app no trae SDK propio: carga el código de la app del fabricante **`com.pda.testuhfapi`** con `createPackageContext` y lo llama
  por reflexión (`com.pda.uhf.UHFEngine`, `DefaultConfigure`), abriendo `/dev/ttysWK0`. Por eso esa app debe seguir
  **instalada y habilitada** (ni oculta ni suspendida); no hace falta permitir abrirla, y si queda abierta se queda con el
  puerto serie y Argos pasa al lector simulado.
- El gatillo llega a la app por las teclas 292 y 131 (`dispatchKeyEvent`), sin servicio del sistema.
- **Por probar en la N78 con el kiosco puesto:** que `com.pda.testuhfapi` siga disponible, que ningún servicio del sistema se
  quede con esas teclas y qué servicio usa el lector de código de barras. El agente no oculta ni suspende paquetes; conviene
  además bloquear su desinstalación.
- Alexis probó en un moto g, no en la N78: el comportamiento real solo se ve en la pistola.

`WIPE` solo está probado en unitarias; no se prueba en la única pistola de desarrollo.

## 5. Bloque C · Terceros y producción

| ID | Pieza | Dueño | Ticket | Qué desbloquea |
|---|---|---|---|---|
| C1 | Servidor real con las rutas `/agent` | Juan | — | producción; validar con la suite de A8 |
| C2 | Llaves de producción en OCI Vault + 2 respaldos fuera de línea (§11) | Juan / Alexis | — | firma de APK, política y QR reales |
| C3 | Cláusulas de bloqueo por licencia y Ley 1581 | Juanda | SCRUM-234 | activar `lease.enforced` |
| C4 | Firmware con marca, DuraSpeed, paquetes RFID | Gringo / Rayoutek | SCRUM-235 | B2, B4 |
| C5 | Integración de la app Argos con el agente | Alexis | SCRUM-233 | H2. Respondió el 18-dic; ajusta su app a A9 |
| C6 | Dónde se aloja el APK del agente y los manifiestos | Juan | — | A4, B5 |

## 6. Decisiones abiertas

0. A9: confirmar con Alexis la lista de arriba (en especial el "si la app no responde" y que el código técnico no viene del servidor).
1. A6: aceptar el reloj (a) o permitir corregirlo en mantenimiento (b).
2. Cómo se publica el AAR: adjunto de un release de GitHub (recomendado, sin infraestructura) o GitHub Packages.
3. Si el piloto de las 20 pistolas usa el mock desplegado o espera el servidor real (C1).
4. B7: si hay un equipo desechable para probar `WIPE`.
5. Reunión de seguimiento: sigue sin crearse; faltan día, hora e invitados con correo.

## 7. Orden de ejecución

```
A2 · A3 · A5 · A9 · A11 · A1 ──► (aviso a Alexis) ──► H2 integración
A4 · A10 ──► B1 · B5 ──► B6           (con N78)
A7 ──► B3                              (con pistola)
A8 (contrato) ──► C1                   (servidor real)
C3 · C4 · C2 · C6                      (en paralelo, de terceros)
```

Cada bloque A sale en su propia rama y PR contra `main`, con CI verde y `verify-f1…f5` en la pistola antes de pedir la
revisión.
