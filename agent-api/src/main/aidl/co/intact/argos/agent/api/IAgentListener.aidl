package co.intact.argos.agent.api;

import co.intact.argos.agent.api.AgentState;

/** Avisos del agente a la app Argos (SDD §7 y §9.5). */
oneway interface IAgentListener {
    void onStateChanged(in AgentState state);
    void onLeaseWarning(long leaseExpiresAt);
    void onUpdatePending(String packageName, long versionCode);

    // Contrato v2.
    /** El modo mantenimiento empezó (active=true) o terminó. */
    void onMaintenanceStateChanged(boolean active);
    /** El servidor no reconoce al equipo: la app debe dejar de usar el token y esperar un nuevo enrolamiento. */
    void onEnrollmentLost();
}
