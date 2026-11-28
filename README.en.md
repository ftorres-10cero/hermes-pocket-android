# Hermes Pocket · Android

[Español](README.md) · **English**

**Hermes Pocket** puts your agent in your pocket. **Android app to talk to your local [Hermes Agent](https://github.com/NousResearch/hermes-agent) from anywhere: text, voice, phone tools and one-tap approvals.**
Free software (Apache-2.0) built by [10.Cero](https://10cero.es/en/custom-web-applications/).

This is the client half of a two-part project:

| Repository | What it is |
|---|---|
| **hermes-pocket-android** (this one) | Android app (Kotlin + Jetpack Compose) |
| [hermes-pocket-gateway](https://github.com/ftorres-10cero/hermes-pocket-gateway) | Gateway + MCP server connecting the app to Hermes |

📖 **The story behind the project (Spanish):** [Hermes Agent desde el móvil](https://www.ftorres.es/ia/hermes-agent-app-android-servidor-local/)
🛠️ **Setting it up with your Hermes:** [integration guide](https://github.com/ftorres-10cero/hermes-pocket-gateway/blob/main/docs/HERMES-INTEGRATION.md)

## Features

- **Chat** with streaming replies, multiple agents with avatars, model selection and local history.
- **Hands-free voice** (on-device recognition and spoken replies) that keeps running in the background, with a floating bubble and «continue» to resume.
- **Tools for the agent**: location, battery, network, opening apps and maps, camera, audio recording, Spotify and, behind an explicit switch, reading and controlling the screen through accessibility.
- **Per-tool and per-app permissions** (Allow / Ask / Block), visible or notification-based confirmation, and an audit log.
- **Server approvals**: sensitive actions the agent requests on the server show up in the chat for you to authorise.
- **QR pairing**: the phone generates its ECDSA key in the Android Keystore.
- **WebSocket** connection with reconnection, idempotent resend (nothing runs twice) and a versioned protocol ([docs/39-Protocolo-Cliente-v1.md](docs/39-Protocolo-Cliente-v1.md), Spanish).

## Building

Requires JDK 17 and Android SDK 35.

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew test lintDebug
```

The `debug` build (`es.agentesia.cliente.debug`) allows `http://` for testing against a local gateway; the `release` build is **TLS only**.

Tests against the real gateway with a simulated Hermes: `GATEWAY_REPO=../hermes-pocket-gateway scripts/gateway-e2e/run.sh`.

## Modules

| Module | Contents |
|---|---|
| `app` | Manual DI (`AppContainer`), `AgentCoordinator`, voice and notification services |
| `core:model` | Protocol messages and tool contract (JVM) |
| `core:tools` | `ToolExecutor`: validate → policy → permissions → confirmation → execute; audit (JVM) |
| `core:network` | WebSocket, REST, pairing and backoff (JVM) |
| `core:common` / `core:security` | Settings (DataStore) and `SecretStore` (Keystore AES-GCM) |
| `feature-chat` / `feature-voice` / `feature-settings` | UI |
| `tool-*` | Device tools |

The app's UI and code comments are in Spanish; design docs too ([English index](docs/README.en.md)).

## Security

See [SECURITY.md](SECURITY.md). Use it with a gateway on your LAN or over a VPN.

## Credits: Hermes Agent

Built on **[Hermes Agent](https://github.com/NousResearch/hermes-agent)** by [Nous Research](https://nousresearch.com) (MIT licence; [docs](https://hermes-agent.nousresearch.com/docs)). This code does not bundle or modify Hermes; it talks to it through the gateway. Independent project, not affiliated with or endorsed by Nous Research.

## Licence

[Apache License 2.0](LICENSE). © 2026 [10.Cero](https://10cero.es/en/custom-web-applications/).

## Need a custom app?

At **10.Cero** we build [mobile apps](https://10cero.es/en/prestashop-mobile-app/), [custom web applications](https://10cero.es/en/custom-web-applications/) and [AI assistant integrations](https://10cero.es/en/prestashop-development/prestashop-store-ai-assistants-bots/). [Get in touch](https://10cero.es/en/contact/).
