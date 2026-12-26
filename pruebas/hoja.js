// Google Sheet simulado para ejecutar Codigo.gs fuera de Google.
const assert = require('assert'), fs = require('fs'), vm = require('vm'), path = require('path');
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
const hojas = {}; const estado = { bloqueada: false, reloj: null, activo: null };
const nuevo = () => vm.createContext({
  JSON, Object, Math, Number, String, Map, Date: class extends Date { static now() { return estado.reloj ?? Date.now(); } },
  SpreadsheetApp: { getActiveSpreadsheet: () => ({ getSheetByName: n => hojas[n], insertSheet: n => hojas[n] = new Hoja(n) }), getActiveSheet: () => estado.activo.h, flush() {}, getUi: () => ({ alert() {} }) },
  LockService: { getScriptLock: () => ({ tryLock: () => !estado.bloqueada, releaseLock() {} }) },
  ContentService: { MimeType: {}, createTextOutput: t => ({ t, setMimeType() { return this; } }) },
  Utilities: { formatDate: () => '2027-01-01 08:00:00', getUuid: () => 'uuid-1' },
});
const codigo = fs.readFileSync(path.join(__dirname, '../google-sheet/Codigo.gs'), 'utf8');
/** Carga el script; con clave, como si ya la hubieran cambiado. */
function cargar(clave) {
  const ctx = nuevo();
  vm.runInContext(clave ? codigo.replace("'CAMBIA-ESTA-CLAVE';", `'${clave}';`) : codigo, ctx);
  return ctx;
}
module.exports = { hojas, estado, cargar };
