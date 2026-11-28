# Implementación de Voz

```text
Micrófono → Android → Gateway → STT/Hermes → Modelo → TTS → Android → Altavoz
```

La capa `VoiceManager` abstraerá grabación, envío, recepción y reproducción. El primer modo será pulsar para hablar.

## Interrumpir y reanudar la lectura
- En el chat, mientras se lee una respuesta aparece «Leyendo la respuesta · Parar»; tras parar, «Lectura interrumpida · Reanudar».
- En la charla de voz, tocar el orbe mientras habla el agente corta la lectura y vuelve a escuchar. Se reanuda con el botón «Reanudar respuesta» o diciendo «continúa», «sigue (leyendo)» o «reanuda»; cualquier otra frase se envía como pregunta nueva y descarta lo pendiente.
- La reanudación empieza en la frase en la que se cortó (posición que informa `UtteranceProgressListener.onRangeStart`).

## Charla de voz en segundo plano
El bucle de la charla vive en `VoiceChatController` (ámbito de la app, no de la pantalla). Mientras está activa, `VoiceChatService` es un servicio en primer plano de tipo `microphone` (Android no deja usar el micrófono en segundo plano sin él) y mantiene la conexión con el gateway.

## Aviso sonoro de respuesta terminada
Al completarse cada respuesta suena un ping breve y suave (`ReplyChime`: tono sintetizado de 0,3 s, ~-18 dBFS, con el volumen de sonidos del sistema). No suena con el teléfono en silencio o vibración y se desactiva en Ajustes → Voz → «Sonido al terminar la respuesta» (activo de fábrica).
