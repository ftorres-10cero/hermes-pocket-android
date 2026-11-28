# Seguridad / Security

[Español](#seguridad--security) · [English](#english)

- La app no incluye credenciales ni servidores por defecto: se empareja con **tu** gateway escaneando un QR de un solo uso.
- La clave del dispositivo (ECDSA) se genera y guarda en el **Android Keystore**; los tokens de acceso, cifrados con AES-GCM.
- La build `release` **solo admite TLS**; `http://` únicamente en `debug` para pruebas locales.
- Cada herramienta pasa por política (Permitir / Preguntar / Bloquear), permisos de Android y confirmación visible; todo queda en el registro de auditoría de la app.
- El control de pantalla (accesibilidad) está desactivado salvo que lo actives expresamente. Desactiva las herramientas que no uses.
- Usa la app contra un gateway en tu LAN o por VPN (ver [SECURITY.md del gateway](https://github.com/ftorres-10cero/hermes-pocket-gateway/blob/main/SECURITY.md)).

## Informar de una vulnerabilidad

No abras un issue público. Usa **GitHub › Security › Report a vulnerability** en este repositorio o el [formulario de contacto de 10.Cero](https://10cero.es/es/contacto/).

## English

- The app ships with no credentials or default servers: it pairs with **your** gateway by scanning a one-time QR code.
- The device key (ECDSA) is generated and stored in the **Android Keystore**; access tokens are encrypted with AES-GCM.
- The `release` build **accepts TLS only**; `http://` is allowed only in `debug` for local testing.
- Every tool call goes through policy (Allow / Ask / Block), Android permissions and visible confirmation; everything is recorded in the app's audit log.
- Screen control (accessibility) stays off unless you explicitly enable it. Disable the tools you don't use.
- Use the app with a gateway on your LAN or over a VPN (see the [gateway's SECURITY.md](https://github.com/ftorres-10cero/hermes-pocket-gateway/blob/main/SECURITY.md)).

### Reporting a vulnerability

Don't open a public issue. Use **GitHub › Security › Report a vulnerability** in this repository, or the [10.Cero contact form](https://10cero.es/en/contact/).
