# Contrato del agente (SDD §10) · cuerpos de F3

Para agregar a `argos-api.yaml`, tag `agent`. JSON; tiempos en ms epoch. La implementación de referencia es
`mock-server/`, y las clases están en `protocol/.../AgentApiMessages.kt`. Errores: `{"error":"código"}`.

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
(`ts`, `type`, `actor`, `detail`, `result`; máximo 200). Respuesta: `{"serverTime","policyVersion"}`.
F4 agrega la licencia y los comandos firmados.

## `POST /admin/v1/devices/{id}/unlock-token`
`{"challenge":"XXXX-NNNNNN","durationMinutes"}` → `{"token","code"}` (`code` solo para 15 o 30 min).
