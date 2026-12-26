// Codigo.gs detrás de un servidor local que responde como Google (con redirección): node pruebas/servidor.js
const fs = require('fs'), http = require('http'), { hojas, cargar } = require('./hoja');
const ctx = cargar('s3'), salidas = new Map();
ctx.Utilities.formatDate = d => new Date(d.getTime()).toISOString().slice(0, 19).replace('T', ' ');
http.createServer((q, s) => {
  if (q.url === '/estado') return s.end(JSON.stringify(hojas.Puntos ? hojas.Puntos.d : []));
  if (q.url === '/colombia.map') { s.setHeader('Content-Length', fs.statSync('monaco.map').size); return fs.createReadStream('monaco.map').pipe(s); }
  if (q.url.startsWith('/salida/')) return s.end(salidas.get(q.url));
  let b = ''; q.on('data', x => b += x).on('end', () => {
    const u = '/salida/' + salidas.size; salidas.set(u, ctx.doPost({ postData: { contents: b } }).t);
    s.writeHead(302, { Location: u }).end();
  });
}).listen(8080, () => console.log('hoja simulada en 8080'));
