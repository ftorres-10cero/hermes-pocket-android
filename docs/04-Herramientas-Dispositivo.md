# Herramientas del Dispositivo
**Versión:** 0.2

## Concepto
Una herramienta es una capacidad explícita que Android ofrece al agente. Cada una define nombre, versión, parámetros, permisos y política de ejecución.

## Herramientas iniciales
### `device.location`
Obtiene la posición actual y permite distinguir entre precisión aproximada y precisa.

### `device.battery`
Devuelve porcentaje, estado de carga y conexión a corriente.

### `device.network`
Proporciona información limitada sobre conectividad, sin credenciales.

### `app.open`
Solicita abrir una aplicación mediante un Intent permitido.

### `maps.open`
Abre una aplicación de mapas con una búsqueda o destino.

## Futuras
Calendario, notificaciones, cámara, contactos, sensores, compartir contenido y automatizaciones.

## Niveles de riesgo
- **Bajo:** batería y red.
- **Medio:** ubicación y apertura de aplicaciones.
- **Alto:** contactos, cámara, mensajes y acciones con efectos externos.

Las herramientas de alto riesgo podrán requerir confirmación.

## Contrato
```json
{
  "name": "device.location",
  "version": "1",
  "requires_confirmation": false
}
```

Android mantiene la autoridad final.

## Privacidad
La ubicación se proporcionará preferentemente bajo demanda. El usuario podrá desactivar completamente la herramienta.

## Auditoría
Se podrán registrar fecha, herramienta, autorización y resultado, evitando almacenar datos sensibles innecesarios.
