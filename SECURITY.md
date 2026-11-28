# Seguridad / Security

- La app no incluye credenciales ni servidores por defecto: se empareja con **tu** gateway escaneando un QR de un solo uso.
- La clave del dispositivo (ECDSA) se genera y guarda en el **Android Keystore**; los tokens de acceso, cifrados con AES-GCM.
- La build `release` **solo admite TLS**; `http://` únicamente en `debug` para pruebas locales.
- Cada herramienta pasa por política (Permitir / Preguntar / Bloquear), permisos de Android y confirmación visible; todo queda en el registro de auditoría de la app.
- El control de pantalla (accesibilidad) está desactivado salvo que lo actives expresamente. Desactiva las herramientas que no uses.
- Usa la app contra un gateway en tu LAN o por VPN (ver [SECURITY.md del gateway](https://github.com/ftorres-10cero/hermes-pocket-gateway/blob/main/SECURITY.md)).

## Informar de una vulnerabilidad

No abras un issue público. Usa **GitHub › Security › Report a vulnerability** en este repositorio o el [formulario de contacto de 10.Cero](https://10cero.es/es/contacto/).

**English:** no bundled credentials; QR one-time pairing; device key in Android Keystore; release builds are TLS-only; every tool call goes through policy, Android permissions and visible confirmation. Report vulnerabilities privately via GitHub Security Advisories or the [10.Cero contact form](https://10cero.es/en/contact/).
