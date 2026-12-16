# Contrato AIDL (viaja por Binder). agent-api ya publica su regla; se repite por claridad.
-keep class co.intact.argos.agent.api.** { *; }

# BouncyCastle: solo se usa la API ligera de Ed25519; el resto puede eliminarse.
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.math.ec.rfc8032.** { *; }

# kotlinx.serialization: serializadores generados de la política y el token.
-keepclassmembers class co.intact.argos.protocol.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class co.intact.argos.protocol.**$$serializer { *; }

# La auditoría escribe el nombre del evento de la máquina de estados.
-keepnames class co.intact.argos.agent.state.AgentEvent
-keepnames class co.intact.argos.agent.state.AgentEvent$*
