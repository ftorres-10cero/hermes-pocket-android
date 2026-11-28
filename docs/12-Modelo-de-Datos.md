# Modelo de Datos
**Versión:** 0.1

## Entidades

### Device
Representa una instalación Android autorizada.

Campos conceptuales:
- `id`;
- `name`;
- `created_at`;
- `last_seen`;
- `status`.

### Session
Conversación entre usuario, cliente y agente.

- `id`;
- `device_id`;
- `agent`;
- `created_at`;
- `updated_at`.

### Message
Mensaje de una sesión.

- `id`;
- `session_id`;
- `role`;
- `content`;
- `created_at`.

### ToolExecution
Registro de una herramienta.

- `id`;
- `session_id`;
- `tool`;
- `status`;
- `created_at`.

## Privacidad
No se conservarán datos de ubicación, audio u otros datos sensibles más tiempo del necesario.

### Historial de conversaciones en el teléfono
El cliente guarda una copia de cada conversación para consultarla después (menú «Historial» del chat):
- un JSON por conversación en el almacenamiento privado de la app (`files/conversaciones/`), con id local, fecha de inicio y de última actualización, título (primera pregunta) y los mensajes del usuario y las respuestas finales del agente; no guarda avisos, uso de herramientas, audio ni resultados de herramientas;
- solo se guarda si el usuario llegó a escribir o decir algo; se conservan las 200 más recientes;
- queda fuera de copias de seguridad y de la transferencia entre dispositivos (`allowBackup=false` y `dataExtractionRules`);
- el usuario puede borrar una conversación o todo el historial (salvo la conversación en curso).

Es de solo lectura: continuar una conversación pasada requeriría que el gateway conservara su sesión.
