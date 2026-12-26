// Prueba Codigo.gs con una hoja simulada: node pruebas/codigo.test.js
const fs = require('fs'), vm = require('vm'), assert = require('assert'), path = require('path');
class Rango {
  constructor(h, f, c, n = 1, m = 1) { Object.assign(this, { h, f, c, n, m }); assert(f >= 1 && c >= 1 && n >= 1 && m >= 1, `rango ${f},${c},${n},${m}`); assert(f + n - 1 <= h.maxF && c + m - 1 <= h.maxC, 'fuera de la hoja'); }
  getValues() { return Array.from({ length: this.n }, (_, i) => Array.from({ length: this.m }, (_, j) => this.h.d[this.f + i - 1]?.[this.c + j - 1] ?? '')); }
  getValue() { return this.getValues()[0][0]; }
  getDisplayValues() { return this.getValues().map(r => r.map(v => typeof v === 'number' ? String(v).replace('.', ',') : String(v))); }
  setValues(v) {
    assert.equal(v.length, this.n); this.h.escrituras++;
    v.forEach((r, i) => { assert.equal(r.length, this.m); r.forEach((x, j) => { (this.h.d[this.f + i - 1] ??= [])[this.c + j - 1] = typeof x === 'string' && x.startsWith("'") ? x.slice(1) : (assert(!(typeof x === 'string' && x.startsWith('=')), 'fórmula: ' + x), x); }); });
    return this;
  }
  setValue(v) { return this.setValues([[v]]); }
  setNumberFormat() { return this; } setFontWeight() { return this; }
  getSheet() { return this.h; } getRow() { return this.f; } getLastRow() { return this.f + this.n - 1; }
}
class Hoja {
  constructor(n) { this.n = n; this.d = []; this.maxF = 5; this.maxC = 10; this.escrituras = 0; }
  getName() { return this.n; } getRange(...a) { return new Rango(this, ...a); }
  getLastRow() { let r = 0; this.d.forEach((f, i) => { if (f?.some(x => x !== '' && x !== undefined)) r = i + 1; }); return r; }
  getLastColumn() { return Math.max(0, ...this.d.map(f => f ? f.length : 0)); }
  getMaxRows() { return this.maxF; } getMaxColumns() { return this.maxC; }
  insertRowsAfter(_, n) { this.maxF += n; } insertColumnsAfter(_, n) { this.maxC += n; } setFrozenRows() {} appendRow(r) { this.d.push(r); }
}
const hojas = {}; let bloqueada = false, reloj = 1.8e12, activo;
const nuevo = () => vm.createContext({
  JSON, Object, Math, Number, String, Map, Date: class extends Date { static now() { return reloj; } },
  SpreadsheetApp: { getActiveSpreadsheet: () => ({ getSheetByName: n => hojas[n], insertSheet: n => hojas[n] = new Hoja(n) }), getActiveSheet: () => activo.h, getUi: () => ({ alert() {} }) },
  LockService: { getScriptLock: () => ({ tryLock: () => !bloqueada, releaseLock() {} }) },
  ContentService: { MimeType: {}, createTextOutput: t => ({ t, setMimeType() { return this; } }) },
  Utilities: { formatDate: () => '2027-01-01 08:00:00', getUuid: () => 'uuid-1' },
});
const codigo = fs.readFileSync(path.join(__dirname, '../google-sheet/Codigo.gs'), 'utf8');
let ctx = nuevo();
const pedir = d => JSON.parse(ctx.doPost({ postData: { contents: JSON.stringify(d) } }).t);
vm.runInContext(codigo, ctx);
assert.match(pedir({ clave: 'CAMBIA-ESTA-CLAVE' }).error, /Cambia la CLAVE/);
ctx = nuevo(); vm.runInContext(codigo.replace("'CAMBIA-ESTA-CLAVE';", "'s3';"), ctx);
assert.match(pedir({ clave: 'x', puntos: [{ id: 1 }] }).error, /clave no coincide/); assert(!hojas.Puntos);
bloqueada = true; assert.equal(pedir({ clave: 's3' }).reintentar, true); bloqueada = false;

const punto = (id, mas = {}) => ({ id, tipo: 'punto', titulo: 'T' + id, latitud: 10.4631, longitud: -73.2532, error_m: null, modificado: '2026-12-26 10:00:00', usuario: 'Ana', estado: 'ACTIVO', NIC: '00123', ...mas });
const fila = id => { const h = hojas.Puntos, c = h.d[0]; const f = h.d.slice(1).find(r => r[c.indexOf('id')] === id); return f && Object.fromEntries(c.map((k, i) => [k, f[i]])); };
assert.deepEqual(pedir({ clave: 's3', campos: ['NIC'], puntos: [] }), { ok: true });
assert.equal(hojas.Puntos.d[0].length, 24);
// Alta de 30 (más filas de las que tiene la hoja), con texto peligroso
assert(pedir({ clave: 's3', campos: ['NIC'], puntos: Array.from({ length: 30 }, (_, i) => punto('p' + i, i ? {} : { titulo: '=IMPORTXML("x")' })) }).ok);
assert.equal(fila('p0').titulo, '=IMPORTXML("x")'); assert.equal(fila('p1').NIC, '00123'); assert.equal(fila('p1').latitud, 10.4631); assert.equal(fila('p1').error_m, '');
// Columna manual en medio, y se mueve el orden
const h = hojas.Puntos; h.maxC++; h.d.forEach((r, i) => r.splice(3, 0, i ? 'revisado ' + i : 'Revisado'));
assert(pedir({ clave: 's3', campos: ['NIC', 'Estado poste'], puntos: [punto('p1', { titulo: 'Nuevo', modificado: '2026-12-26 11:00:00' }), punto('p2', { titulo: 'viejo', modificado: '2026-12-25 11:00:00' }), punto('p99'), punto('p99', { titulo: 'repetido' })] }).ok);
assert.equal(fila('p1').titulo, 'Nuevo'); assert.equal(fila('p1').Revisado, 'revisado 2'); assert.equal(fila('p2').titulo, 'Tp2'); assert.equal(fila('p99').titulo, 'repetido');
assert.equal(h.d.filter(r => r.includes('p99')).length, 1); assert(h.d[0].includes('Estado poste'));
// Lectura del equipo
let r = pedir({ clave: 's3', puntos: [], desde: 0 });
assert.equal(r.puntos.length, 31); assert.equal(r.mas, false); assert.equal(r.puntos.find(p => p.id === 'p3').latitud, 10.4631); assert.equal(r.puntos.find(p => p.id === 'p1').Revisado, 'revisado 2');
assert(!('version' in r.puntos[0]));
let cursor = r.cursor; assert.equal(pedir({ clave: 's3', puntos: [], desde: cursor }).puntos.length, 0);
// Edición a mano y punto creado en la hoja
const c = h.d[0]; h.d[5][c.indexOf('titulo')] = 'corregido'; ctx.onEdit({ range: h.getRange(6, 4) });
h.maxF += 5; h.d.push(c.map(k => k === 'latitud' ? 10.5 : k === 'longitud' ? -73.3 : k === 'titulo' ? 'Ir aquí' : '')); ctx.onEdit({ range: h.getRange(h.d.length, 5) });
r = pedir({ clave: 's3', puntos: [], desde: cursor });
assert.deepEqual(r.puntos.map(p => p.titulo), ['corregido', 'Ir aquí']); assert.equal(r.puntos[1].id, 'uuid-1'); assert.equal(r.puntos[1].modificado, '2027-01-01 08:00:00'); cursor = r.cursor;
// Borrado y restauración desde el historial
pedir({ clave: 's3', puntos: [punto('p7', { estado: 'ELIMINADO', modificado: '2026-12-27 10:00:00' })] }); assert.equal(fila('p7').estado, 'ELIMINADO');
const H = hojas.Historial, n = H.d.findIndex(x => x[4] === 'p7'); activo = { h: H }; H.getActiveRange = () => H.getRange(n + 1, 1); ctx.restaurar();
assert.equal(fila('p7').estado, 'ACTIVO'); assert.equal(pedir({ clave: 's3', puntos: [], desde: cursor }).puntos[0].id, 'p7');
// Paginación
pedir({ clave: 's3', puntos: Array.from({ length: 1100 }, (_, i) => punto('q' + i)) });
let total = 0, vueltas = 0; cursor = 0; do { r = pedir({ clave: 's3', puntos: [], desde: cursor }); total += r.puntos.length; cursor = r.cursor; vueltas++; } while (r.mas);
assert.equal(total, 1132); assert.equal(vueltas, 3);
console.log('OK: script del Google Sheet');
