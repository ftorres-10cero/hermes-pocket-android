# Cliente WebSocket

Estados: `DISCONNECTED`, `CONNECTING`, `CONNECTED`, `AUTHENTICATED`, `ACTIVE`.

Se usará reconexión con backoff progresivo y un ID estable de sesión. Cada mensaje tendrá un identificador único.