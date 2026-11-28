# Cliente Android
**Versión:** 0.2

## Responsabilidad
La aplicación Android es el extremo de confianza del dispositivo. Proporciona la interfaz de conversación y expone capacidades del teléfono mediante herramientas controladas.

## Módulos
- `ui`: conversación, ajustes y confirmaciones.
- `voice`: grabación y reproducción.
- `device`: batería y conectividad.
- `location`: ubicación.
- `tools`: registro y ejecución de herramientas.
- `transport`: HTTPS/WebSocket.
- `auth`: identidad del dispositivo.
- `security`: políticas y consentimiento.

## Tecnología
Se propone Kotlin + Jetpack, separando presentación, dominio e integraciones Android.

## Ciclo de una petición
1. El usuario escribe o habla.
2. Android crea el mensaje.
3. El cliente lo envía al backend.
4. Hermes procesa la petición.
5. Hermes responde o solicita una herramienta.
6. Android valida la solicitud.
7. Ejecuta la herramienta si está autorizada.
8. Devuelve el resultado.
9. El agente genera la respuesta final.

## Segundo plano
Las funciones prolongadas respetarán las restricciones de Android sobre servicios, permisos y notificaciones. El micrófono no permanecerá activo sin indicación clara.

## Configuración
Servidor, identidad, herramientas, permisos, modo de voz y nivel de confirmación.

## Principio
Hermes será un adaptador; el cliente deberá poder trabajar posteriormente con otros agentes.
