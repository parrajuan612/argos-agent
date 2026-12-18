# Contrato del agente (SDD §10) · cuerpos de F3 y F4

Para agregar a `argos-api.yaml`, tag `agent`. JSON; tiempos en ms epoch. La implementación de referencia es
`mock-server/`, y las clases están en `protocol/.../AgentApiMessages.kt` y `Management.kt`. Errores: `{"error":"código"}`.

## `POST /admin/v1/enrollment-tokens`
Petición `{"tenantId"}` → `{"enrollmentToken","expiresAt"}`. Un solo uso, 24 h.

## `POST /agent/v1/enroll`
Petición:

| Campo | Contenido |
|---|---|
| `enrollmentToken` | El del QR |
| `publicKey` | EC P-256 del equipo, SubjectPublicKeyInfo en base64 |
| `encryptionKey` | RSA 2048 del equipo, igual formato. Solo para cifrar el secreto |
| `attestation` | Certificados DER en base64; vacío si no hay. El reto es SHA-256 del token |
| `serial`, `model` | Informativos |

Respuesta: `deviceId`, `tenantId`, `serverKey` (Ed25519 cruda, base64url), `encryptedSecret`
(RSA-OAEP, SHA-256 con MGF1-SHA1, base64), `serverTime`.

Repetir la petición con el mismo token y la misma `publicKey` devuelve el mismo equipo (por si se perdió la
respuesta). Con otra llave: 403.

## `POST /agent/v1/auth/challenge`
`{"deviceId"}` → `{"nonce"}`. Un solo uso, 2 min.

## `POST /agent/v1/auth/token`
`{"deviceId","nonce","signature"}`: ECDSA-SHA256 (DER, base64) sobre `ARGOS-AUTH:<deviceId>:<nonce>`.
→ `{"token","expiresAt","serverTime"}`.

`token` es un JWT `alg=EdDSA` firmado con la llave del servidor: `{"sub": deviceId, "tenant", "iat", "exp"}`
(segundos), 15 min. La app Argos lo envía como `X-Device-Token` (A28); el backend verifica firma y `exp`.

## `POST /agent/v1/heartbeat`
`Authorization: Bearer <token>`. Petición: `state`, `agentVersion`, `appVersion`, `policyVersion`,
`batteryPct`, `freeStorageBytes`, `wifiRssi` (null sin Wi-Fi), `unsyncedCount`, `lastSyncAt`, `events[]`
(`ts`, `type`, `actor`, `detail`, `result`; máximo 200). Respuesta:
`{"serverTime","policyVersion","license","commands":[...]}`: `license` y cada comando son documentos firmados.

## `POST /admin/v1/devices/{id}/unlock-token`
`{"challenge":"XXXX-NNNNNN","durationMinutes"}` → `{"token","code"}` (`code` solo para 15 o 30 min).

## Documentos firmados (F4)

Política, licencia y comandos van como JWS compacto `cabecera.cuerpo.firma` (base64url), firmado con la Ed25519
del servidor, la misma que el agente fija al enrolar. La cabecera es `{"alg":"EdDSA","typ":...}` y el `typ` se
exige al verificar, para que un documento no se pueda presentar como otro.

| `typ` | Contenido |
|---|---|
| `argos-policy` | La política de §9.1 |
| `argos-license` | `{"deviceId","tenantId","issuedAt","expiresAt"}` |
| `argos-command` | `{"id","deviceId","type","issuedAt","expiresAt","durationMinutes","message","force"}` |

El agente rechaza un documento de otro equipo o cliente, un comando vencido o con un `id` ya ejecutado, y una
política con `version` menor o igual a la que tiene.

## `GET /agent/v1/policy`
Con token de equipo. → `{"policy": "<argos-policy>"}`; 404 `sin_politica` si el cliente no tiene ninguna.

## `POST /agent/v1/commands/{id}/ack`
Con token de equipo. `{"status":"DONE"|"REFUSED"|"FAILED","detail"}`. Un comando se sigue entregando en cada
latido hasta que se confirma o vence (24 h).

## `POST /agent/v1/events`
Con token de equipo. `{"events":[...]}`, para la auditoría que no cupo en el latido. → 204.

## `POST /admin/v1/devices/{id}/commands`
`{"type","durationMinutes","message","force","confirm"}` → `{"id","expiresAt"}`. Tipos: los de §9.2.
`START_MAINTENANCE` exige `durationMinutes` de 1 a 30; `WIPE` exige `confirm` igual al ID del equipo.

## `PUT /admin/v1/tenants/{id}/policy`
La política en JSON; el servidor pone `version` (la anterior + 1) y `tenantId`, y la firma. → `{"version"}`.
Rechaza (400) un `homePackage` fuera de `allowedPackages`, mantenimiento fuera de 1–30 min, latido de menos de
15 min o licencia de menos de un día.

En el mock, `LEASE_SECONDS=120` acorta la licencia para probar el bloqueo sin esperar días.

## Contraseñas Wi-Fi

La política (igual para todo el cliente) lleva `wifi: [{ssid, security: OPEN|WPA2, passwordRef}]` y nunca la contraseña.
El equipo la pide aparte con `GET /agent/v1/wifi-secrets` (token del equipo) y recibe `{secrets}`: un documento firmado
(`typ: argos-wifi`) con `{deviceId, tenantId, secrets: {passwordRef → contraseña cifrada}}`. Cada contraseña va cifrada
con la llave pública del equipo (RSA-OAEP, como el secreto de desbloqueo) y solo se incluyen las que la política pide.
El agente descarta el documento si la firma, el equipo o el cliente no coinciden, y reintenta en el siguiente latido
si falla algo.

Admin (mock): `PUT /admin/v1/tenants/{id}/wifi-secrets/{ref}` con `{password}`; CLI: `argos-cli wifi set-secret`.

## Actualización remota (F5)

`GET /agent/v1/releases?channel=` (token del equipo) devuelve `{releases: [documento firmado]}`, uno por paquete, de tipo
`argos-release`: `{channel, packageName, versionCode, versionName, url, sha256, signingCertSha256, minAgentVersion, rollout}`.
`url` es absoluta (https) o relativa al servidor. En el mock el APK se baja por `GET /agent/v1/apk/{sha256}`.

El agente instala solo si cumple todo: firma del manifiesto; canal de la política; paquete del agente o permitido en el
kiosco; `versionCode` mayor al instalado; agente suficiente (`minAgentVersion`); grupo de despliegue (`rollout`, estable por
equipo); ventana horaria `updates.window` en `updates.timezone` (o `CHECK_UPDATE`); app no ocupada; batería y red no medida.
Después de bajar el archivo verifica su `sha256` y que el propio APK tenga el paquete, la versión y el certificado del
manifiesto. Falla → reintento con espera creciente, máximo 3 por versión; un APK que no coincide no se reintenta.

Admin (mock): `PUT /admin/v1/releases/{channel}?package=&versionCode=&versionName=&certSha256=&minAgentVersion=&rollout=`
con el APK en el cuerpo; CLI: `argos-cli release publish`.
