/**
 * GeoMarcas: recibe los puntos de la app y los guarda en este Google Sheet.
 * Pasos de instalación: LEEME.md, sección "Conectar el Google Sheet".
 */
const CLAVE = 'CAMBIA-ESTA-CLAVE'; // La misma que se escribe en Ajustes de la app.

const HOJA = 'Puntos';
const HISTORIAL = 'Historial';
const ZONA = 'America/Bogota';
const COLUMNAS = ['id', 'tipo', 'titulo', 'descripcion', 'carpeta', 'latitud', 'longitud', 'error_m', 'lecturas', 'altitud_m', 'radio_m',
  'distancia_m', 'area_m2', 'coordenadas', 'color', 'icono', 'fotos', 'creado', 'modificado', 'usuario', 'estado', 'enlace', 'version'];
const NUMEROS = { latitud: '0.0000000', longitud: '0.0000000', error_m: '0.0', lecturas: '0', altitud_m: '0.0', radio_m: '0.00',
  distancia_m: '0.00', area_m2: '0.00', fotos: '0', version: '0' };
const POR_ENVIO = 500;

function doGet() {
  return ContentService.createTextOutput('GeoMarcas está funcionando. Pega esta dirección en Ajustes de la app.');
}

function doPost(e) {
  const candado = LockService.getScriptLock();
  try {
    const d = JSON.parse(e.postData.contents);
    if (CLAVE === 'CAMBIA-ESTA-CLAVE') return responder_({ ok: false, error: 'Cambia la CLAVE dentro del script y publica una versión nueva' });
    if (d.clave !== CLAVE) return responder_({ ok: false, error: 'La clave no coincide con la del script' });
    let hoja = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(HOJA);
    // Leer no espera turno; escribir sí, para que dos inspectores no se pisen las filas.
    if (!hoja || (d.puntos || []).length) {
      if (!candado.tryLock(25000)) return responder_({ ok: false, reintentar: true, error: 'La hoja está ocupada; se reintenta solo' });
      hoja = hoja_(d.campos || []);
      guardar_(hoja, d.puntos || []);
      SpreadsheetApp.flush();
    }
    const r = { ok: true };
    if (typeof d.desde === 'number') Object.assign(r, leer_(hoja, d.desde));
    return responder_(r);
  } catch (err) {
    return responder_({ ok: false, reintentar: true, error: 'Error en el script: ' + (err.message || err) });
  } finally {
    candado.releaseLock();
  }
}

function responder_(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}

/** Devuelve la hoja de puntos con todas las columnas; crea lo que falte y respeta el orden y las columnas extra que tenga. */
function hoja_(campos) {
  const libro = SpreadsheetApp.getActiveSpreadsheet();
  const hoja = libro.getSheetByName(HOJA) || libro.insertSheet(HOJA);
  const actuales = encabezado_(hoja);
  const faltan = COLUMNAS.concat(campos.map(String)).filter((c, i, t) => c && actuales.indexOf(c) < 0 && t.indexOf(c) === i);
  if (faltan.length) {
    const desde = actuales.length + 1;
    const sobran = desde + faltan.length - 1 - hoja.getMaxColumns();
    if (sobran > 0) hoja.insertColumnsAfter(hoja.getMaxColumns(), sobran);
    // Como texto: así el Sheet no convierte un NIC en número ni una coordenada en fecha.
    faltan.forEach((c, i) => hoja.getRange(2, desde + i, hoja.getMaxRows() - 1, 1).setNumberFormat(NUMEROS[c] || '@'));
    hoja.getRange(1, desde, 1, faltan.length).setNumberFormat('@').setValues([faltan]).setFontWeight('bold');
    hoja.setFrozenRows(1);
  }
  return hoja;
}

function encabezado_(hoja) {
  const n = hoja.getLastColumn();
  return n ? hoja.getRange(1, 1, 1, n).getDisplayValues()[0].map(c => c.trim()) : [];
}

function columna_(hoja, cab, nombre) {
  const n = hoja.getLastRow() - 1;
  return n > 0 ? hoja.getRange(2, cab.indexOf(nombre) + 1, n, 1).getValues().map(f => f[0]) : [];
}

function siguienteVersion_(hoja, cab) {
  return columna_(hoja, cab, 'version').reduce((m, v) => Math.max(m, Number(v) || 0), Date.now() - 1) + 1;
}

function celda_(columna, v) {
  if (v === null || v === undefined || v === '') return '';
  if (NUMEROS[columna]) return Number(v);
  const s = String(v);
  return /^[=+\-@']/.test(s) ? "'" + s : s; // un texto que empieza por = se ejecutaría como fórmula
}

function guardar_(hoja, puntos) {
  if (!puntos.length) return;
  const cab = encabezado_(hoja);
  const filaDe = new Map(columna_(hoja, cab, 'id').map((id, i) => [String(id), i + 2]));
  const fechas = columna_(hoja, cab, 'modificado').map(String);
  let version = siguienteVersion_(hoja, cab);
  const nuevos = [], historial = [];

  puntos.forEach(p => {
    if (!p.id) return;
    const fila = filaDe.get(String(p.id));
    // Si en la hoja ya hay algo más nuevo, gana la hoja.
    if (typeof fila === 'number' && fechas[fila - 2] > String(p.modificado)) return;
    const q = Object.assign({}, p, { version: version++ });
    if (typeof fila === 'number') escribirFila_(hoja, cab, fila, q);
    else if (fila) Object.assign(fila.punto, q); // el mismo punto dos veces en un envío
    else { const n = { punto: q }; nuevos.push(n); filaDe.set(String(p.id), n); }
    historial.push([Utilities.formatDate(new Date(), ZONA, 'yyyy-MM-dd HH:mm:ss'), p.estado === 'ELIMINADO' ? 'Borrado' : fila ? 'Cambio' : 'Nuevo',
      celda_('', p.usuario), celda_('', p.titulo), String(p.id), JSON.stringify(p)]);
  });

  if (nuevos.length) {
    const primera = hoja.getLastRow() + 1;
    const faltan = primera + nuevos.length - 1 - hoja.getMaxRows();
    if (faltan > 0) hoja.insertRowsAfter(hoja.getMaxRows(), faltan);
    hoja.getRange(primera, 1, nuevos.length, cab.length).setValues(nuevos.map(n => cab.map(c => celda_(c, n.punto[c]))));
  }
  if (historial.length) {
    const libro = SpreadsheetApp.getActiveSpreadsheet();
    let h = libro.getSheetByName(HISTORIAL);
    if (!h) { h = libro.insertSheet(HISTORIAL); h.appendRow(['fecha', 'accion', 'usuario', 'titulo', 'id', 'datos']); h.setFrozenRows(1); }
    const primera = h.getLastRow() + 1;
    const faltan = primera + historial.length - 1 - h.getMaxRows();
    if (faltan > 0) h.insertRowsAfter(h.getMaxRows(), faltan);
    h.getRange(primera, 1, historial.length, 6).setNumberFormat('@').setValues(historial);
  }
}

/** Escribe solo las columnas que trae el punto: las que agregues tú a mano no se tocan. */
function escribirFila_(hoja, cab, fila, p) {
  let i = 0;
  while (i < cab.length) {
    if (!(cab[i] in p)) { i++; continue; }
    let j = i;
    while (j < cab.length && cab[j] in p) j++;
    hoja.getRange(fila, i + 1, 1, j - i).setValues([cab.slice(i, j).map(c => celda_(c, p[c]))]);
    i = j;
  }
}

/** Filas cambiadas después de la versión [desde], de la más vieja a la más nueva. */
function leer_(hoja, desde) {
  const cab = encabezado_(hoja), n = hoja.getLastRow() - 1;
  if (n < 1) return { puntos: [], cursor: desde, mas: false };
  const rango = hoja.getRange(2, 1, n, cab.length);
  const valores = rango.getValues(), v = cab.indexOf('version');
  const filas = valores.map((f, i) => [Number(f[v]) || 0, i]).filter(x => x[0] > desde).sort((a, b) => a[0] - b[0]);
  const envio = filas.slice(0, POR_ENVIO);
  const textos = envio.length ? rango.getDisplayValues() : [];
  const puntos = envio.map(x => {
    const p = {};
    cab.forEach((c, k) => {
      const dato = NUMEROS[c] ? valores[x[1]][k] : textos[x[1]][k];
      if (c && c !== 'version' && dato !== '') p[c] = dato;
    });
    return p;
  });
  return { puntos: puntos, cursor: envio.length ? envio[envio.length - 1][0] : desde, mas: filas.length > envio.length };
}

/** Si editas la hoja a mano, el cambio queda marcado como nuevo y les llega a los celulares del equipo. */
function onEdit(e) {
  const hoja = e.range.getSheet();
  if (hoja.getName() !== HOJA) return;
  const cab = encabezado_(hoja), ahora = Utilities.formatDate(new Date(), ZONA, 'yyyy-MM-dd HH:mm:ss');
  let version = siguienteVersion_(hoja, cab);
  for (let f = Math.max(2, e.range.getRow()); f <= e.range.getLastRow(); f++) {
    const dato = c => hoja.getRange(f, cab.indexOf(c) + 1);
    if (dato('latitud').getValue() === '' || dato('longitud').getValue() === '') continue; // fila sin terminar
    if (dato('id').getValue() === '') {
      dato('id').setValue(Utilities.getUuid());
      if (dato('tipo').getValue() === '') dato('tipo').setValue('punto');
      dato('creado').setValue(ahora);
      dato('estado').setValue('ACTIVO');
    }
    dato('modificado').setValue(ahora);
    dato('version').setValue(version++);
  }
}

function onOpen() {
  SpreadsheetApp.getUi().createMenu('GeoMarcas').addItem('Restaurar la versión seleccionada del Historial', 'restaurar').addToUi();
}

function restaurar() {
  const ui = SpreadsheetApp.getUi(), h = SpreadsheetApp.getActiveSheet(), fila = h.getActiveRange().getRow();
  if (h.getName() !== HISTORIAL || fila < 2) return ui.alert('Abre la hoja Historial y párate en la fila que quieres recuperar.');
  const p = JSON.parse(h.getRange(fila, 6).getValue());
  p.modificado = Utilities.formatDate(new Date(), ZONA, 'yyyy-MM-dd HH:mm:ss');
  p.estado = 'ACTIVO';
  guardar_(hoja_([]), [p]);
  ui.alert('Restaurado: ' + (p.titulo || p.id));
}
