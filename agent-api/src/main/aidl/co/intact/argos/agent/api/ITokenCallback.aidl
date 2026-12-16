package co.intact.argos.agent.api;

/** Respuesta asíncrona de getDeviceToken (SDD §8.5). Códigos de error en ArgosAgentApi. */
oneway interface ITokenCallback {
    void onToken(String token, long expiresAt);
    void onError(int code, String message);
}
