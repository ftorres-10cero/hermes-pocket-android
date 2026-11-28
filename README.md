# Hermes Pocket · Android

**Hermes Pocket** lleva tu agente al bolsillo. **App Android para hablar con tu [Hermes Agent](https://github.com/NousResearch/hermes-agent) local desde cualquier sitio: texto, voz, herramientas del móvil y aprobaciones con un toque.**
Software libre (Apache-2.0) desarrollado por [10.Cero](https://10cero.es/es/).

Es el cliente de un proyecto de dos piezas:

| Repositorio | Qué es |
|---|---|
| **hermes-pocket-android** (este) | App Android (Kotlin + Jetpack Compose) |
| [hermes-pocket-gateway](https://github.com/ftorres-10cero/hermes-pocket-gateway) | Gateway + servidor MCP que conecta la app con Hermes |

📖 **Artículo con la historia del proyecto:** [Hermes Agent en el bolsillo: app Android conectada a nuestro servidor local](https://www.ftorres.es/ia/hermes-agent-app-android-servidor-local/)
🛠️ **Cómo montarlo con tu Hermes:** [guía de integración](https://github.com/ftorres-10cero/hermes-pocket-gateway/blob/main/docs/INTEGRACION-HERMES.md)

## Funciones

- **Chat** con respuestas en streaming, varios agentes con avatar, selección de modelo e historial local.
- **Charla de voz** manos libres (reconocimiento en el dispositivo y lectura de respuestas) que sigue en segundo plano, con burbuja flotante y «continúa» para reanudar.
- **Herramientas para el agente**: ubicación, batería, red, abrir apps y mapas, cámara, grabar audio, Spotify y, con interruptor explícito, leer y manejar la pantalla mediante accesibilidad.
- **Permisos por herramienta y por app** (Permitir / Preguntar / Bloquear), confirmación visible o por notificación y registro de auditoría.
- **Aprobaciones del servidor**: las acciones delicadas que pide el agente en el servidor llegan al chat para autorizarlas.
- **Emparejamiento por QR**: el móvil genera su clave ECDSA en el Android Keystore.
- Conexión **WebSocket** con reconexión, reenvío idempotente (nada se ejecuta dos veces) y protocolo versionado ([docs/39-Protocolo-Cliente-v1.md](docs/39-Protocolo-Cliente-v1.md)).

## Compilar

Requiere JDK 17 y Android SDK 35.

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew test lintDebug
```

La build `debug` (`es.agentesia.cliente.debug`) admite `http://` para probar contra un gateway local; la `release` **solo TLS**.

Pruebas contra el gateway real con Hermes simulado: `GATEWAY_REPO=../hermes-pocket-gateway scripts/gateway-e2e/run.sh`.

## Módulos

| Módulo | Contenido |
|---|---|
| `app` | DI manual (`AppContainer`), `AgentCoordinator`, servicios de voz y notificaciones |
| `core:model` | Mensajes del protocolo y contrato de herramientas (JVM) |
| `core:tools` | `ToolExecutor`: validar → política → permisos → confirmación → ejecutar; auditoría (JVM) |
| `core:network` | WebSocket, REST, emparejamiento y backoff (JVM) |
| `core:common` / `core:security` | Ajustes (DataStore) y `SecretStore` (Keystore AES-GCM) |
| `feature-chat` / `feature-voice` / `feature-settings` | Interfaz |
| `tool-*` | Herramientas del dispositivo |

## Seguridad

Ver [SECURITY.md](SECURITY.md). Úsala con un gateway en tu LAN o por VPN.

## Créditos: Hermes Agent

Este proyecto se apoya en **[Hermes Agent](https://github.com/NousResearch/hermes-agent)**, el agente de IA de código abierto (licencia MIT) de **[Nous Research](https://nousresearch.com)**: memoria persistente, habilidades (*skills*), varios perfiles, programación de tareas y cliente MCP. Nuestro código no incluye ni modifica Hermes; se conecta a su API.

- Repositorio: [github.com/NousResearch/hermes-agent](https://github.com/NousResearch/hermes-agent)
- Documentación: [hermes-agent.nousresearch.com/docs](https://hermes-agent.nousresearch.com/docs)
- Estándar abierto de habilidades: [agentskills.io](https://agentskills.io)
- Model Context Protocol: [modelcontextprotocol.io](https://modelcontextprotocol.io)
- Qué es Hermes Agent y cómo instalarlo (en español): [artículo en ftorres.es](https://www.ftorres.es/ia/hermes-agent-que-es-como-instalarlo-y-utilizarlo/)

Proyecto independiente: no está afiliado a Nous Research ni respaldado por ella.

## Licencia

[Apache License 2.0](LICENSE). © 2026 [10.Cero](https://10cero.es/es/).

## ¿Necesitas una app a medida?

En **10.Cero** desarrollamos [apps móviles](https://10cero.es/es/app-movil-prestashop/), [aplicaciones web a medida](https://10cero.es/es/aplicaciones-web-a-medida/) e [integraciones con asistentes de IA](https://10cero.es/es/desarrollo-prestashop/tienda-prestashop-asistentes-ia-bots/). [Contacta con nosotros](https://10cero.es/es/contacto/).

---

## English

**Hermes Pocket** puts your agent in your pocket. **Android app to talk to your local [Hermes Agent](https://github.com/NousResearch/hermes-agent) from anywhere: text, voice, phone tools and one-tap approvals.** Free software (Apache-2.0) by [10.Cero](https://10cero.es/en/).

Client half of a two-part project; the server lives in [hermes-pocket-gateway](https://github.com/ftorres-10cero/hermes-pocket-gateway) ([setup guide](https://github.com/ftorres-10cero/hermes-pocket-gateway/blob/main/docs/INTEGRACION-HERMES.md)). Streaming chat, hands-free voice, device tools for the agent (location, camera, apps, accessibility-based screen control) behind per-tool and per-app policies with visible confirmation and audit log, QR pairing with a Keystore-backed ECDSA key, and an idempotent, reconnecting WebSocket protocol. Build with JDK 17 + Android SDK 35 (`./gradlew assembleDebug`).

Need a custom app? 10.Cero builds [mobile apps](https://10cero.es/en/prestashop-mobile-app/), [custom web applications](https://10cero.es/en/custom-web-applications/) and [AI assistant integrations](https://10cero.es/en/prestashop-development/prestashop-store-ai-assistants-bots/). [Get in touch](https://10cero.es/en/contact/).
Built on **[Hermes Agent](https://github.com/NousResearch/hermes-agent)** by [Nous Research](https://nousresearch.com) (MIT; [docs](https://hermes-agent.nousresearch.com/docs)). This code does not bundle or modify Hermes; it talks to its API. Independent project, not affiliated with or endorsed by Nous Research.

# hermes-pocket-android

**Hermes Pocket** lleva tu agente al bolsillo. **App Android para hablar con tu [Hermes Agent](https://github.com/NousResearch/hermes-agent) local desde cualquier sitio: texto, voz, herramientas del móvil y aprobaciones con un toque.**
Software libre (Apache-2.0) desarrollado por [10.Cero](https://10cero.es/es/).

Es el cliente de un proyecto de dos piezas:

| Repositorio | Qué es |
|---|---|
| **hermes-pocket-android** (este) | App Android (Kotlin + Jetpack Compose) |
| [hermes-pocket-gateway](https://github.com/ftorres-10cero/hermes-pocket-gateway) | Gateway + servidor MCP que conecta la app con Hermes |

📖 **Artículo con la historia del proyecto:** [Hermes Agent en el bolsillo: app Android conectada a nuestro servidor local](https://www.ftorres.es/ia/hermes-agent-app-android-servidor-local/)
🛠️ **Cómo montarlo con tu Hermes:** [guía de integración](https://github.com/ftorres-10cero/hermes-pocket-gateway/blob/main/docs/INTEGRACION-HERMES.md)

## Funciones

- **Chat** con respuestas en streaming, varios agentes con avatar, selección de modelo e historial local.
- **Charla de voz** manos libres (reconocimiento en el dispositivo y lectura de respuestas) que sigue en segundo plano, con burbuja flotante y «continúa» para reanudar.
- **Herramientas para el agente**: ubicación, batería, red, abrir apps y mapas, cámara, grabar audio, Spotify y, con interruptor explícito, leer y manejar la pantalla mediante accesibilidad.
- **Permisos por herramienta y por app** (Permitir / Preguntar / Bloquear), confirmación visible o por notificación y registro de auditoría.
- **Aprobaciones del servidor**: las acciones delicadas que pide el agente en el servidor llegan al chat para autorizarlas.
- **Emparejamiento por QR**: el móvil genera su clave ECDSA en el Android Keystore.
- Conexión **WebSocket** con reconexión, reenvío idempotente (nada se ejecuta dos veces) y protocolo versionado ([docs/39-Protocolo-Cliente-v1.md](docs/39-Protocolo-Cliente-v1.md)).

## Compilar

Requiere JDK 17 y Android SDK 35.

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew test lintDebug
```

La build `debug` (`es.agentesia.cliente.debug`) admite `http://` para probar contra un gateway local; la `release` **solo TLS**.

Pruebas contra el gateway real con Hermes simulado: `GATEWAY_REPO=../hermes-pocket-gateway scripts/gateway-e2e/run.sh`.

## Módulos

| Módulo | Contenido |
|---|---|
| `app` | DI manual (`AppContainer`), `AgentCoordinator`, servicios de voz y notificaciones |
| `core:model` | Mensajes del protocolo y contrato de herramientas (JVM) |
| `core:tools` | `ToolExecutor`: validar → política → permisos → confirmación → ejecutar; auditoría (JVM) |
| `core:network` | WebSocket, REST, emparejamiento y backoff (JVM) |
| `core:common` / `core:security` | Ajustes (DataStore) y `SecretStore` (Keystore AES-GCM) |
| `feature-chat` / `feature-voice` / `feature-settings` | Interfaz |
| `tool-*` | Herramientas del dispositivo |

## Seguridad

Ver [SECURITY.md](SECURITY.md). Úsala con un gateway en tu LAN o por VPN.

## Créditos: Hermes Agent

Este proyecto se apoya en **[Hermes Agent](https://github.com/NousResearch/hermes-agent)**, el agente de IA de código abierto (licencia MIT) de **[Nous Research](https://nousresearch.com)**: memoria persistente, habilidades (*skills*), varios perfiles, programación de tareas y cliente MCP. Nuestro código no incluye ni modifica Hermes; se conecta a su API.

- Repositorio: [github.com/NousResearch/hermes-agent](https://github.com/NousResearch/hermes-agent)
- Documentación: [hermes-agent.nousresearch.com/docs](https://hermes-agent.nousresearch.com/docs)
- Estándar abierto de habilidades: [agentskills.io](https://agentskills.io)
- Model Context Protocol: [modelcontextprotocol.io](https://modelcontextprotocol.io)
- Qué es Hermes Agent y cómo instalarlo (en español): [artículo en ftorres.es](https://www.ftorres.es/ia/hermes-agent-que-es-como-instalarlo-y-utilizarlo/)

Proyecto independiente: no está afiliado a Nous Research ni respaldado por ella.

## Licencia

[Apache License 2.0](LICENSE). © 2026 [10.Cero](https://10cero.es/es/).

## ¿Necesitas una app a medida?

En **10.Cero** desarrollamos [apps móviles](https://10cero.es/es/app-movil-prestashop/), [aplicaciones web a medida](https://10cero.es/es/aplicaciones-web-a-medida/) e [integraciones con asistentes de IA](https://10cero.es/es/desarrollo-prestashop/tienda-prestashop-asistentes-ia-bots/). [Contacta con nosotros](https://10cero.es/es/contacto/).

---

## English

**Hermes Pocket** puts your agent in your pocket. **Android app to talk to your local [Hermes Agent](https://github.com/NousResearch/hermes-agent) from anywhere: text, voice, phone tools and one-tap approvals.** Free software (Apache-2.0) by [10.Cero](https://10cero.es/en/).

Client half of a two-part project; the server lives in [hermes-pocket-gateway](https://github.com/ftorres-10cero/hermes-pocket-gateway) ([setup guide](https://github.com/ftorres-10cero/hermes-pocket-gateway/blob/main/docs/INTEGRACION-HERMES.md)). Streaming chat, hands-free voice, device tools for the agent (location, camera, apps, accessibility-based screen control) behind per-tool and per-app policies with visible confirmation and audit log, QR pairing with a Keystore-backed ECDSA key, and an idempotent, reconnecting WebSocket protocol. Build with JDK 17 + Android SDK 35 (`./gradlew assembleDebug`).

Need a custom app? 10.Cero builds [mobile apps](https://10cero.es/en/prestashop-mobile-app/), [custom web applications](https://10cero.es/en/custom-web-applications/) and [AI assistant integrations](https://10cero.es/en/prestashop-development/prestashop-store-ai-assistants-bots/). [Get in touch](https://10cero.es/en/contact/).
