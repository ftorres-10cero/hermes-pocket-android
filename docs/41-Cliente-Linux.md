# Cliente Linux (Compose Desktop)
**Versión:** 0.1
**Estado:** Plan (2026-10-05). Sin implementar.

Cliente de escritorio para Linux que hace lo mismo que la app Android salvo el acceso a otras aplicaciones y la ubicación. Reutiliza el código Kotlin del repo `agente-ia-android` mediante Kotlin Multiplatform; la app Android sigue compilando igual.

## 1. Alcance

**Incluye:** chat con streaming, voz, emparejamiento, avisos y confirmaciones, permisos de Hermes, y las herramientas `device.battery`, `device.network`, `camera.capture` y `audio.record`.

**Excluye:** `app.open`, `maps.open`, `spotify.*`, `screen.read`, `screen.act` y `device.location`.

## 2. Compatibilidad con el Gateway

No hace falta cambiar el Gateway:

- Cada sesión pertenece al dispositivo que la crea (`registry.owner`), así que el PC tiene sus propias conversaciones.
- Los avisos van por dispositivo (`push.notify([device_id], …)`) por el stream del propio Gateway (`/api/v1/notifications/stream`), sin servicios de Google.
- El emparejamiento (doc 39 §1: clave P-256, reto firmado) no depende de la plataforma.
- El catálogo de herramientas lo anuncia cada cliente tras `session.state=ready`; el PC solo anuncia las suyas.

## 3. Estructura

Mismo repo `agente-ia-android`, con Gradle multiplataforma:

```
core:model, core:tools, core:network   → KMP (commonMain/jvmMain); hoy ya son JVM puros
core:agent      (nuevo) AgentCoordinator + CredentialProvider (no importan nada de Android: se mueven tal cual)
core:common     → KMP: DataStore (ya multiplataforma); idioma y región por plataforma
core:security   → KMP: interfaz SecretStore/DeviceSigner; androidMain = Keystore, desktopMain = Secret Service
feature-chat, feature-settings → KMP + Compose Multiplatform (UI común; selectores de archivo y permisos en androidMain)
feature-voice   → interfaz VoiceEngine común; Android y Linux por separado
desktop-app     (nuevo) AppContainer de escritorio, ventana, icono en la bandeja, notificaciones
tool-linux      (nuevo) battery, network, camera, audio
```

## 4. Fases

### F0. Preparar la build (1–2 días)
- Añadir el plugin `org.jetbrains.compose` 1.7.x (compatible con Kotlin 2.1.0) y `kotlin-multiplatform`.
- Pasar `core:model`, `core:tools` y `core:network` a KMP sin tocar el código, solo moviendo carpetas.
- Comprobación: `./gradlew test assembleDebug` sigue en verde y el APK se comporta igual.

### F1. Lógica compartida (2–3 días)
- Mover `AgentCoordinator` y `CredentialProvider` a `core:agent`.
- Llevar la parte común de `PushManager` a `NotificationListener` (ya en `core:network`).
- `core:security` de escritorio:
  - clave P-256 generada con JCA;
  - PKCS#8 guardado en el Secret Service (GNOME Keyring o KWallet) por D-Bus;
  - si no hay keyring, fichero `0600` con un aviso en Ajustes.
- Comprobación: tests JVM del coordinador sin Android y `scripts/gateway-e2e/run.sh` contra el núcleo de escritorio.

### F2. MVP de escritorio (4–6 días)
- `desktop-app` con la ventana de chat y ajustes reutilizando `feature-chat` y `feature-settings`.
- Emparejamiento:
  - un campo donde pegar el enlace `agentia://pair?...` (`PairingInvite.parse` ya existe);
  - un manejador `x-scheme-handler/agentia` en el `.desktop` para abrirlo con un clic desde `/admin`, que sigue siendo solo LAN.
- Avisos con el stream del Gateway y notificaciones D-Bus con acciones (Permitir/Cancelar, opciones de permisos de Hermes).
- Ventana cerrada = segundo plano (equivalente a `isForeground=false`). La app sigue en la bandeja.
- `device.battery` desde `/sys/class/power_supply`. Si el PC no tiene batería, la herramienta no se registra.
- `device.network` con `nmcli -t`.
- Comprobación: emparejar el PC desde `/admin`, conversar y aprobar un permiso con la ventana cerrada.

### F3. Cámara y audio (3–4 días)
- `camera.capture` con `ffmpeg -f v4l2`:
  - el argumento `lens` no se anuncia en el catálogo de Linux;
  - los ficheros van a `~/Imágenes/AgenteIA` (directorio XDG) y se devuelven como `uri` con `file://`;
  - el agente solo recibe metadatos, como en Android.
- `audio.record` con `ffmpeg -f pulse` (PipeWire), que deja los ficheros en `~/Música/AgenteIA` y conserva `start`/`stop`/`status`.
- Se mantienen las mismas políticas y la confirmación (Preguntar).

### F4. Voz (4–5 días)
- Pulsar para hablar: graba con `javax.sound` y transcribe con `whisper.cpp` (modelo `small` en español) como proceso aparte.
- Lectura de respuestas con Piper (voz española) y, si falta, `spd-say`.
- Mantener la interrupción y «continúa» de `VoiceChatController` detrás de la interfaz `VoiceEngine`.

### F5. Empaquetado reproducible (2 días)
- `jpackage` → `.deb`.
- Script versionado `scripts/linux/instalar.sh` que:
  - instala ffmpeg, whisper.cpp, Piper y los modelos;
  - registra el `.desktop` y el esquema `agentia://`.
- Sin rutas fijas: todo sale de la configuración y de las variables XDG.

**Total estimado: 3–4 semanas.**

## 5. Riesgos y decisiones

- **Clave del PC:** el keyring protege peor que el StrongBox del móvil. Si se pierde el PC, se revoca el dispositivo desde `/admin`.
- **Bandeja en GNOME:** el `Tray` de Compose necesita la extensión AppIndicator. Sin ella, la app funciona y los avisos llegan por notificación.
- **Acceso al agente:** el PC se empareja como un dispositivo más. La regla de red no cambia: `/admin` sigue siendo solo LAN y la API exige un dispositivo emparejado.
- **Doc 39:** añadir que el catálogo depende de la plataforma (solo texto; el protocolo no cambia).
