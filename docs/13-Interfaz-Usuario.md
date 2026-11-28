# Interfaz de Usuario
**Versión:** 0.1

## Pantalla principal
Una conversación similar a un cliente de mensajería, con texto y voz.

## Elementos
- historial;
- entrada de texto;
- botón de voz;
- indicador de conexión;
- indicador de grabación;
- acciones pendientes de confirmación;
- indicador de «escribiendo» (tres puntos animados) desde que se envía un mensaje hasta que empieza la respuesta.

## Historial
Desde el menú del chat se abre la lista de conversaciones pasadas (título, fecha y número de mensajes); cada una se puede leer o borrar. Ver doc 12.

## Peticiones del agente en cualquier vista
Las confirmaciones y peticiones de permiso se muestran en la vista en la que esté el usuario: en el chat encima de la entrada de texto, en la charla de voz encima de los controles y en ajustes superpuestas abajo. Con la app en segundo plano llegan como notificación.

## Herramientas
El usuario podrá consultar qué capacidades tiene habilitadas el agente.

## Transparencia
Cuando el agente utilice una capacidad sensible, la interfaz podrá mostrar:
> Hermes solicita tu ubicación.

Para acciones que requieran autorización, se ofrecerán botones claros de permitir o cancelar.

## Configuración
Servidor, cuenta/dispositivo, permisos, herramientas, voz, privacidad y registros.

## Charla de voz fuera de su pantalla
La charla de voz sigue activa al cambiar de pestaña o de app hasta que el usuario la para:
- dentro de la app, una píldora flotante indica el estado («Te escucho», «pensando», «hablando»); tocarla vuelve a la charla y su botón rojo la para;
- fuera de la app, una notificación fija con «Parar» y, si el usuario concede «Mostrar sobre otras apps», una burbuja flotante arrastrable con el mismo estado y los mismos dos controles.

## Idiomas
La interfaz está en español, francés e inglés (Ajustes › Idioma y voz; por defecto, el del sistema). En Android 13+ usa el idioma por aplicación del sistema. El reconocimiento de voz y la lectura en voz alta siguen el idioma elegido. Las descripciones de herramientas y los errores que recibe el agente siguen en español.

## Enlaces
Las direcciones `http(s)://`, `www.` y los enlaces Markdown `[texto](url)` de los mensajes se muestran subrayados y se abren en el navegador. Otros esquemas (`intent:`, `file:`…) no se convierten en enlace.

## «Permitir siempre»
Las confirmaciones de riesgo bajo o medio ofrecen «Permitir siempre» (en la tarjeta y en la notificación): la acción se ejecuta y la herramienta y la app objetivo pasan a «Permitir» en Ajustes, donde se puede deshacer. En riesgo alto no se ofrece.
