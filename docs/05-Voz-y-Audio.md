# Voz y Audio
**Versión:** 0.2

## Objetivo
Permitir conversación natural mediante voz y texto, con posibilidad de streaming.

## Flujo
```mermaid
sequenceDiagram
    participant U as Usuario
    participant A as Android
    participant S as Backend
    participant H as Hermes
    participant M as Modelo
    U->>A: Habla
    A->>S: Audio
    S->>H: Petición
    H->>M: Consulta
    M-->>H: Respuesta
    H-->>S: Respuesta
    S-->>A: Texto/audio
    A-->>U: Reproducción
```

## Procesamiento
Se contemplan transcripción en servidor, transcripción local y modalidad híbrida.

## Mensajes
El cliente podrá enviar audio comprimido o PCM, junto con metadatos mínimos como formato y duración.

## Respuesta
El backend podrá devolver texto, texto + audio o audio progresivo.

## Privacidad
Debe existir un indicador claro durante la grabación. Los archivos temporales se eliminarán al finalizar el procesamiento, salvo decisión del usuario.

## Conversación continua
El modo manos libres deberá tener indicador visible, control de activación, parada inmediata y límites de consumo.

## Independencia
La capa de voz será independiente de Hermes para poder cambiar de proveedor STT/TTS.
