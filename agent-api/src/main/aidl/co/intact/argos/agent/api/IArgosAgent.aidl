package co.intact.argos.agent.api;

import co.intact.argos.agent.api.AgentState;
import co.intact.argos.agent.api.DeviceIdentity;
import co.intact.argos.agent.api.IAgentListener;
import co.intact.argos.agent.api.ITokenCallback;

/**
 * Interfaz del agente para la app Argos (SDD §9.5).
 * Cada llamada verifica el certificado del llamador contra trustedCallers; si no coincide,
 * el agente lanza SecurityException y registra el evento de auditoría.
 * Solo se agregan métodos al final y se sube ArgosAgentApi.API_VERSION.
 */
interface IArgosAgent {
    int getApiVersion();
    DeviceIdentity getDeviceIdentity();
    AgentState getState();
    void getDeviceToken(ITokenCallback cb);
    void setBusy(boolean busy, String reason);
    void setSyncStatus(int unsyncedCount, long lastSyncAt);
    void requestMaintenance();
    void registerListener(IAgentListener l);
    void unregisterListener(IAgentListener l);

    // Contrato v2 (SCRUM-233).
    /**
     * Cambia el token que el servidor rechazó (401) por uno nuevo. Si otro llamador ya lo renovó,
     * entrega el vigente sin pedir otro.
     */
    void refreshToken(String rejectedToken, ITokenCallback cb);
}
