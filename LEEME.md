# GeoMarcas

App nativa de Android para marcar puntos con GPS preciso, medir, grabar rutas y compartir todo con el equipo por Google Sheet.
Sin publicidad y sin servicios de pago.

## Precisión
Ningún celular da una ubicación exacta: a cielo abierto lo normal es un error de 3 a 5 m.
**Tomar punto GPS preciso** toma 30 lecturas (se cambia en Ajustes), bota las malas y los saltos, promedia y guarda el error estimado con el punto.

- Quédate quieto, a cielo abierto, con el celular alto y sin taparlo.
- Verde: 5 m o menos. Amarillo: hasta 10 m. Rojo: más de 10 m, mejor repetir.
- Los puntos puestos con la mira quedan marcados como «a mano», sin error medido.
- La altura es la del GPS (elipsoide), no la altura sobre el nivel del mar.

## Conectar el Google Sheet
1. Crea un Google Sheet nuevo y abre **Extensiones > Apps Script**.
2. Borra lo que haya, pega `google-sheet/Codigo.gs` y cambia `CAMBIA-ESTA-CLAVE` por una clave tuya.
3. **Implementar > Nueva implementación > Aplicación web**. Ejecutar como: **Yo**. Acceso: **Cualquier persona** (la opción que no pide cuenta de Google). Autoriza los permisos.
4. Copia la dirección que termina en `/exec`.
5. En la app: **Ajustes**, escribe tu nombre, pega la dirección y la clave, y toca **Probar y subir ahora**.

Con «Cualquier persona» la dirección es pública; lo que protege la hoja es la clave. No la publiques.

Si cambias el script: **Implementar > Gestionar implementaciones > Editar > Versión nueva**. Así la dirección no cambia.

### Los demás celulares
En **Ajustes > Configurar otro celular > Compartir** se manda un mensaje por WhatsApp. El inspector lo copia completo y toca **Pegar configuración**.

### Cómo se comporta
- Sin señal, los puntos se guardan en el celular y suben solos cuando vuelve internet.
- Con **Ver los puntos de todo el equipo**, cada celular trae lo de los demás y lo que edites en la hoja.
- Para asignar un punto desde la oficina, escribe una fila con título, latitud y longitud: el script le pone lo demás.
- Para borrar un punto desde la hoja, escribe `ELIMINADO` en `estado`. Si borras la fila, los celulares lo conservan.
- La hoja **Historial** guarda cada cambio. Para recuperar uno, párate en su fila y usa el menú **GeoMarcas > Restaurar**.
- Puedes agregar columnas y cambiarlas de orden. No cambies los nombres de las que crea la app.
- Las fotos no suben a la hoja: salen en el KMZ. Las tomadas desde la app llevan escrito el MT de la carpeta y el punto GPS; las de la galería no.

## Revisar una HT en vivo
1. El inspector crea una carpeta para la habilitación, por ejemplo `HT 5501`, y va guardando postes, transformador y tramos ahí. La app recuerda la última carpeta.
2. Cada punto sube al Google Sheet al guardarlo, si hay señal.
3. Quien revisa abre GeoMarcas con **Ver los puntos de todo el equipo** activado. Los puntos nuevos aparecen solos, cada 30 segundos, y arriba sale cuál llegó y de quién.
4. Si corriges un punto, el cambio le llega al inspector.

No se envía la ubicación del inspector: solo los puntos que él guarda.

## Carpetas: un recorrido por carpeta
Arriba del panel se ve la carpeta abierta. Al tocarla:

- **Guardar en carpeta:** le pone nombre al recorrido y ofrece empezar otro. Los puntos ya se guardan solos al tomarlos.
- **Crear nueva carpeta:** deja el mapa limpio para un recorrido nuevo. Lo anterior no se borra.
- **Abrir carpeta:** muestra un recorrido guardado, o todos juntos.

## Datos de cada punto
El formulario muestra los campos según el icono: un poste pide altura y equipos; un transformador, MT, kVA y fases; un usuario, medidor y NIC.

En **Equipos en el poste** se marcan todos los que tenga. Al marcar Transformador, el icono cambia y salen los datos del transformador en el mismo punto.

Los campos se cambian, quitan o agregan en Ajustes.

## Medir la línea
- **Tramo completo:** une todos los postes de la carpeta en el orden en que se tomaron. Crece sola con cada poste nuevo y se corrige si mueves o borras uno. Al guardar el segundo poste, la app ofrece crearla.
- **Tramo parcial:** tú tocas los postes que quieres unir. Úsalo cuando la red tenga derivaciones: el orden de toma no sirve si hay ramales. Se nombran solos: Tramo 1, Tramo 2…

En la línea se anotan fases (1, 2 o 3), material (ACSR, AAAC, AAC, ACAR, CU) y calibre; la lista de calibres cambia según el material. En el mapa se ven el nombre, el largo de cada tramo, el total y el conductor.
Si no se distingue el material desde el piso, elige **Sin verificar**: es mejor que un dato inventado.

Dos postes con ±4 m cada uno dan una distancia con ±5,7 m. Sirve para estimar un vano, no para reemplazar el decámetro o el medidor láser.

## Exportar
El archivo lleva en el nombre la carpeta, el MT y el inspector; la app los muestra antes de exportar para confirmarlos. El MT se guarda por carpeta: se escribe al crearla, al guardarla o en Ajustes.

**Lista > Exportar** saca todo, lo filtrado, una carpeta o lo elegido con toque largo.

- **KMZ**: Google Earth, con tus iconos y las fotos adentro.
- **KML**: Google Earth, Google My Maps, QGIS.
- **CSV para Excel en español**: punto y coma, y coma decimal.
- **CSV estándar**: coma, y punto decimal.

Todos se pueden volver a importar.

## Mapas
Calles y topográfico (OpenStreetMap), satélite (Esri): gratis, sin clave. Sus reglas no permiten descargar zonas completas, solo guardar lo que se va viendo.

### Trabajar sin señal
- **Lo que ves queda guardado** en el celular (hasta 1,5 GB) y se muestra aunque no haya señal.
- **Descargar Colombia** (botón de capas): mapa de calles de todo el país, de Mapsforge. Se baja una vez, mejor con WiFi, y se usa solo donde falte lo demás.
- **Satélite:** no se puede descargar por zonas. Antes de salir, abre el sitio en satélite, acércate y recórrelo; eso queda guardado.
- **Ver como si no hubiera señal** muestra solo lo guardado, para revisar antes de salir.
- También puedes agregar un archivo **MBTiles** de imágenes (se hace gratis en QGIS) o un **.map** de Mapsforge.

## Compilar
Para bajar el código completo: `git clone --recurse-submodules https://github.com/naspter2/geomarcas`

Cada cambio en `main` compila en GitHub (**Actions**) y recorre la app en un Android emulado con capturas. Con `[sin simular]` en el mensaje del commit, solo compila.
La llave de firma `app/geomarcas.jks` no está en el repositorio. Guárdala: sin ella no se puede actualizar la app sin desinstalarla.

## Licencias
Iconos: [Material Design Icons](https://pictogrammers.com), Apache 2.0.
Mapas descargados: [Mapsforge](https://github.com/mapsforge/mapsforge), LGPL v3. Datos: © colaboradores de OpenStreetMap, ODbL.
