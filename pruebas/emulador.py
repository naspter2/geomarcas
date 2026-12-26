"""Recorre la app en un Android emulado con GPS simulado, toma capturas y falla si algo se cierra o no aparece."""
import atexit, io, json, os, re, subprocess, sys, threading, time, urllib.request, zipfile, xml.etree.ElementTree as ET

PKG = 'co.juan.poveda'
os.makedirs('capturas', exist_ok=True)
pos = [10.46310, -73.25320]
moving = [0.0]


def adb(*a, check=False, binary=False):
    r = subprocess.run(['adb', *a], capture_output=True, timeout=120)
    if check and r.returncode: raise SystemExit(f'adb {a}: {r.stderr.decode()}')
    return r.stdout if binary else r.stdout.decode(errors='replace')


def sh(cmd): return adb('shell', cmd)


def gps():
    i = 0
    while True:
        i += 1
        pos[0] += moving[0]
        j = ((i * 7) % 5 - 2) * 4e-6
        try: r = adb('emu', 'geo', 'fix', f'{pos[1] + j:.6f}', f'{pos[0] - j:.6f}', '169', '12')
        except subprocess.TimeoutExpired: r = 'sin respuesta'
        if 'OK' not in r: print('gps', r.strip(), flush=True)
        time.sleep(0.8)


def nodes():
    for _ in range(4):
        sh('uiautomator dump /sdcard/ui.xml')
        x = adb('exec-out', 'cat', '/sdcard/ui.xml')
        try: return list(ET.fromstring(x[x.index('<?xml'):]).iter('node'))
        except (ValueError, ET.ParseError): time.sleep(1)
    return []


def center(n):
    a = list(map(int, re.findall(r'\d+', n.get('bounds'))))
    return (a[0] + a[2]) // 2, (a[1] + a[3]) // 2


def find(s, wait=12, exact=False):
    end = time.time() + wait
    while True:
        for n in nodes():
            for v in (n.get('text'), n.get('content-desc')):
                if v and (v.lower() == s.lower() if exact else s.lower() in v.lower()): return n
        if time.time() > end: return None
        time.sleep(0.7)


def need(s, **k):
    n = find(s, **k)
    if n is None:
        shot('ERROR')
        print('En pantalla:', [n.get('text') or n.get('content-desc') for n in nodes() if n.get('text') or n.get('content-desc')])
        crash()
        raise SystemExit(f'No apareció: {s}')
    return n


def tap(s, last=False, **k):
    n = need(s, **k)
    if last: n = [m for m in nodes() if (m.get('text') or '').lower() == s.lower()][-1]
    x, y = center(n); sh(f'input tap {x} {y}'); time.sleep(1.2)


def write(hint, text):
    tap(hint); sh(f"input text '{text.replace(' ', '%s')}'"); sh('input keyevent 111'); time.sleep(0.8)


def shot(name):
    open(f'capturas/{name}.png', 'wb').write(adb('exec-out', 'screencap', '-p', binary=True)); print('captura', name, flush=True)


def crash():
    log = adb('logcat', '-d', '-s', 'AndroidRuntime:E')
    if PKG in log: print(log); raise SystemExit('La app se cerró')


def swipe(x1, y1, x2, y2, ms=400): sh(f'input swipe {x1} {y1} {x2} {y2} {ms}'); time.sleep(1)


def scroll(s, up=False, **k):
    """Baja (o sube) por la pantalla hasta que aparezca el texto."""
    for _ in range(9):
        n = find(s, wait=0, **k)
        if n is not None and 260 < center(n)[1] < 2050: return n
        swipe(540, 900 if up else 1500, 540, 1500 if up else 900)
    return need(s, wait=1, **k)


def sheet():
    """Lo que hay en la hoja simulada, por id."""
    d = json.load(urllib.request.urlopen('http://localhost:8080/estado'))
    return {r[0]: dict(zip(d[0], r)) for r in d[1:]} if d else {}


def inspector(**punto):
    """Otro celular del equipo guarda un punto."""
    p = dict(id='remoto-1', tipo='punto', latitud=pos[0] + 2e-4, longitud=pos[1], usuario='Ana', estado='ACTIVO', carpeta='HT 5501', icono='poste-transformador',
             error_m=4.2, modificado=time.strftime('%Y-%m-%d %H:%M:%S', time.gmtime()), creado='2026-12-26 08:00:00', **punto)
    r = json.load(urllib.request.urlopen('http://localhost:8080/exec', json.dumps({'clave': 's3', 'puntos': [p]}).encode()))
    assert r['ok'], r


server = subprocess.Popen(['node', os.path.join(os.path.dirname(os.path.abspath(__file__)), 'servidor.js')])
atexit.register(server.kill)  # si queda abierto, GitHub espera hasta el límite de tiempo
def pick(field, option, name=None):
    x, y = center(scroll(field, exact=True)); sh(f'input tap {x} {y + 110}'); time.sleep(1)
    if name: shot(name)
    tap(option)


adb('wait-for-device')
sh('settings put system screen_off_timeout 1800000')
adb('install', '-r', '-g', sys.argv[1], check=True)
adb('logcat', '-c')
threading.Thread(target=gps, daemon=True).start()
sh(f'am start -W -n {PKG}/co.diro.geomarcas.MainActivity')
need('Tomar punto GPS preciso', wait=40)
need('GPS ±', wait=60); time.sleep(12); shot('01-mapa')

# Punto preciso
tap('Tomar punto GPS preciso'); time.sleep(8); shot('02-midiendo')
need('Listo. Ya puedes', wait=90); shot('03-medido')
tap('Usar este punto')
write('Ej.: Poste 14', 'Poste 14'); write('Notas del sitio', 'Transformador en la esquina'); write('Sin carpeta', 'Zona Norte/Postes'); shot('04-formulario')
scroll('Buscar entre'); shot('05-iconos')
scroll('Nivel de tensión')
if find('Capacidad kVA', wait=0): raise SystemExit('Un poste sin transformador no debe pedir kVA')
x, y = center(scroll('Equipos en el poste', up=True, exact=True)); sh(f'input tap {x} {y + 110}'); need('Pararrayos'); tap('Transformador', exact=True); tap('Pararrayos', exact=True); shot('05b-equipos'); tap('Listo', exact=True)
scroll('Capacidad kVA'); shot('05c-datos-transformador'); scroll('Icono Poste con transformador, elegido', up=True); scroll('Buscar entre')
tap('Buscar entre'); need('Elige un icono'); write('Buscar: poste', 'poste'); shot('06-buscar-icono'); tap('Poste con transformador')
tap('Guardar', exact=True); need('Error estimado'); need('Poste con transformador', exact=True); time.sleep(3); shot('07-punto')
tap('Cerrar', exact=True)

# Segundo poste a 44 m, y medida de marcador a marcador
pos[0] += 4e-4; time.sleep(5)
tap('Tomar punto GPS preciso'); need('Listo. Ya puedes', wait=90); tap('Usar este punto')
write('Ej.: Poste 14', 'Poste 15'); tap('Guardar', exact=True); need('¿Unir los postes'); shot('07a-ofrece-linea'); tap('Ahora no'); need('Medir desde aquí'); time.sleep(2); shot('07b-segundo')
if find('Equipos en el poste', wait=0): raise SystemExit('El segundo poste heredó el transformador del primero')
tap('Medir desde aquí'); need('Desde Poste 15')
x, y = center(need('Mapa', exact=True)); d = 2.625
px = 44.24 / (40075016.686 * 0.98337 / (256 * d * 0.6 * 2 ** 18))
sh(f'input tap {x} {int(y + px - 20 * d)}'); n = need('Poste 15 → Poste 14'); print('Medida:', n.get('text')); shot('07c-entre-postes')
m = float(re.search(r': ([\d,]+) m ±', n.get('text')).group(1).replace(',', '.'))
if abs(m - 44.2) > 2: raise SystemExit(f'La distancia entre postes salió {m}, se esperaba 44,2')
tap('Guardar', exact=True); need('Guardar línea'); need('Tramo 1')
pick('Fases de la línea', '3 fases'); pick('Material del conductor', 'ACSR: Aluminio con alma de acero', '07d-materiales'); pick('Calibre del conductor', '1/0 AWG', '07e-calibres'); shot('07f-formulario-linea')
tap('Guardar', exact=True); need('De Poste 15 a Poste 14'); need('aluminio con alma de acero'); time.sleep(2); shot('07g-tramo-1'); tap('Cerrar', exact=True)

# Línea completa: une los dos postes y crece sola con el tercero
tap('Medir', exact=True); shot('07h-medir'); tap('Tramo de línea completo'); need('Línea completa')
pick('Fases de la línea', '1 fase'); pick('Material del conductor', 'AAAC'); pick('Calibre del conductor', '123.3 kcmil'); tap('Guardar', exact=True); need('1 tramo'); tap('Cerrar', exact=True)
swipe(400, 900, 700, 750); tap('Marcar en la mira'); write('Ej.: Poste 14', 'Poste 16'); tap('Guardar', exact=True); need('Medir desde aquí'); tap('Cerrar', exact=True)
tap('Lista de puntos'); tap('Línea completa'); need('De Poste 14 a Poste 16 · 2 tramos'); time.sleep(3); shot('07i-linea-completa'); tap('Cerrar', exact=True)

# Carpetas: guardar el recorrido, empezar otro con el mapa limpio y volver a abrir el primero
tap('Carpeta abierta'); need('Crear nueva carpeta'); shot('07j-carpetas')
tap('Guardar en carpeta'); shot('07k-guardar'); tap('Guardar', exact=True); need('Guardado en'); shot('07l-guardado')
tap('Empezar otro recorrido'); write('Ej.: HT 5501', 'HT 7001'); write('MT de este trabajo', '7788'); tap('Crear', exact=True); need('HT 7001 · 0'); time.sleep(2); shot('07m-mapa-limpio')
tap('Marcar en la mira'); write('Ej.: Poste 14', 'Poste A'); need('HT 7001'); tap('Guardar', exact=True); need('Medir desde aquí'); tap('Cerrar', exact=True); need('HT 7001 · 1')
tap('Carpeta abierta'); need('MT 7788 · 1 poste'); tap('Abrir carpeta', exact=True); need('Todas las carpetas'); shot('07n-abrir'); tap('Zona Norte / Postes'); need('Zona Norte / Postes · 5'); time.sleep(3); shot('07o-recorrido-abierto')

# Satélite
tap('Cambiar mapa'); shot('08-mapas'); tap('Satélite con nombres'); time.sleep(12); shot('09-satelite')

# Área
tap('Medir', exact=True); tap('Área y perímetro')
for x1, y1, x2, y2 in ((700, 900, 400, 900), (540, 1000, 540, 700), (400, 900, 700, 900)):
    tap('Agregar mira'); swipe(x1, y1, x2, y2)
tap('Agregar mira'); need('Área '); shot('10-medir-area'); tap('Guardar', exact=True)
need('Guardar polígono'); write('Ej.: Poste 14', 'Lote'); tap('Guardar', exact=True); need('Perímetro'); shot('11-area'); tap('Cerrar', exact=True)

# Ruta con la pantalla apagada
moving[0] = 6e-5
tap('Grabar ruta'); need('Detener ruta'); time.sleep(12); shot('12-ruta')
sh('input keyevent 26'); time.sleep(25); sh('input keyevent 224'); sh('wm dismiss-keyguard'); time.sleep(4); shot('13-ruta-despues')
print('Ruta:', [n.get('text') for n in nodes() if re.search(r'\d+:\d\d:\d\d', n.get('text') or '')])
moving[0] = 0.0
tap('Detener ruta'); need('Guardar línea'); shot('14-guardar-ruta'); tap('Guardar', exact=True); need('Velocidad media'); shot('15-ruta-guardada'); tap('Cerrar', exact=True)

# Lista, lote, exportar
tap('Lista de puntos'); need('Zona Norte'); shot('16-lista')
x, y = center(need('Poste 14')); sh(f'input swipe {x} {y} {x} {y} 900'); time.sleep(1.5); need('Copiar a otra carpeta'); shot('17-lote')
tap('Copiar a otra carpeta'); write('Carpeta. Con /', 'Copia'); tap('Copiar', exact=True); need('Copia  ·  1'); shot('17b-copiado')
tap('Ordenar y más opciones'); tap('Buscar duplicados'); shot('18-duplicados'); tap('Buscar', exact=True); need('1 elegidos', exact=True); shot('19-duplicado-elegido')
tap('Borrar elegidos'); tap('Borrar 1', exact=True); time.sleep(1.5); shot('19b-borrado')
if sum(n.get('text') == 'Poste 14' for n in nodes()) != 1: raise SystemExit('Debía quedar un solo Poste 14')
for kind, ext in (('KMZ con fotos', 'kmz'), ('KML (Google', 'kml'), ('CSV para Excel', 'csv')):
    tap('Exportar', exact=True); tap(kind); need('Datos para el nombre')
    if ext == 'kmz': write('Ej.: 12345', '4321'); write('Ej.: Juan Poveda', 'Pedro Ruiz'); shot('20-datos-archivo')
    tap('Continuar', exact=True); need('Guardar en el celular'); shot('20-exportar-' + ext)
    name = sh(f'run-as {PKG} ls cache/export').strip(); print('Archivo:', name)
    if 'Pedro Ruiz' not in name: raise SystemExit('Falta el inspector en el nombre del archivo')
    # El nombre lleva espacios: el comodín evita las comillas entre adb, el shell y run-as.
    data = subprocess.run(['adb', 'shell', '-T', 'run-as', PKG, 'sh'], input=b'cat cache/export/*\n', capture_output=True, timeout=120).stdout
    open(f'capturas/{name}', 'wb').write(data)
    if ext == 'kmz':
        z = zipfile.ZipFile(io.BytesIO(data)); print('KMZ:', z.namelist()); assert z.testzip() is None and z.namelist()[0] == 'doc.kml' and any(n.startswith('files/pin_') for n in z.namelist())
        doc = z.read('doc.kml').decode(); assert 'Poste con transformador' in doc and 'MT 4321 · Pedro Ruiz' in doc
    if ext == 'csv': print(data.decode('utf-8-sig'))
    sh('input keyevent 4'); time.sleep(1)
sh('input keyevent 4'); time.sleep(1)

# Ajustes: campos propios
tap('Ajustes', exact=True); shot('21-ajustes'); scroll('Agregar campo'); shot('21b-campos'); tap('Agregar campo'); tap('Teléfono'); write('Nombre. Ej.', 'Contacto'); tap('Guardar', exact=True); scroll('Editar campo Contacto')
scroll('Quitar campo NIC'); tap('Quitar campo NIC'); tap('Quitar', exact=True); scroll('Poner los campos'); tap('Poner los campos'); tap('Agregar', exact=True); scroll('Editar campo NIC')
scroll('Probar y subir ahora'); shot('22-ajustes-hoja'); tap('Probar y subir ahora'); need('Falta la dirección')

# En vivo: se conecta a la hoja, y ve lo que guarda otro inspector sin tocar nada
write('https://script.google', 'http://10.0.2.2:8080/exec'); write('La misma CLAVE', 's3'); scroll('Ver los puntos de todo el equipo'); tap('Ver los puntos de todo el equipo')
scroll('Probar y subir ahora'); tap('Probar y subir ahora'); need('Se subieron'); shot('22b-conectado')
print('En la hoja:', sorted(f['titulo'] for f in sheet().values()))
sh('input keyevent 4'); need('En vivo'); time.sleep(4)
inspector(titulo='Poste HT 1'); t = time.time(); need('Poste HT 1 · Ana', wait=60); print(f'Llegó en {time.time() - t:.0f} s'); shot('22c-en-vivo')
tap('Poste HT 1 · Ana'); need('HT 5501'); time.sleep(2); shot('22d-punto-del-inspector')
# Corrige el punto desde aquí y el cambio llega a la hoja
tap('Editar', exact=True); tap('Poste HT 1', exact=True); sh('input keyevent 123'); sh("input text '-corregido'"); sh('input keyevent 111'); time.sleep(1); tap('Guardar', exact=True)
t = time.time()
while sheet()['remoto-1']['titulo'] != 'Poste HT 1-corregido':
    if time.time() - t > 40: shot('ERROR'); raise SystemExit('La corrección no llegó a la hoja: ' + str(sheet()['remoto-1']))
    time.sleep(1)
print(f'Corrección en la hoja a los {time.time() - t:.0f} s'); assert sheet()['remoto-1']['usuario'] == 'Ana'
tap('Cerrar', exact=True)

# Mapas sin señal: descarga, dibujo del mapa bajado y satélite guardado con el celular desconectado
def detail(name):
    """Cuántos colores distintos hay en el centro del mapa: una zona vacía tiene muy pocos."""
    from PIL import Image
    shot(name); return len(Image.open(f'capturas/{name}.png').convert('RGB').crop((60, 500, 850, 1300)).getcolors(10 ** 6))


def goto(coords):
    # El campo tiene la pista o la última búsqueda; se espera porque uiautomator puede devolver la pantalla anterior.
    for _ in range(20):
        box = next((n for n in nodes() if re.match(r'Lugar, punto|-?\d+\.\d+,-?\d', n.get('text') or '')), None)
        if box is not None: break
        time.sleep(1)
    else: need('Lugar, punto o coord')
    x, y = center(box); sh(f'input tap {x} {y}'); time.sleep(1.2); sh('input keyevent 123'); [sh('input keyevent 67') for _ in range(24)]; sh(f"input text '{coords}'"); sh('input keyevent 66'); time.sleep(5)


print('Satélite con señal:', detail('26-satelite-con-senal'))
tap('Cambiar mapa'); tap('Descargar Colombia'); tap('Bajar también'); time.sleep(12)
sh('svc wifi disable'); sh('svc data disable'); time.sleep(4)
sh(f'am force-stop {PKG}'); sh(f'am start -W -n {PKG}/co.diro.geomarcas.MainActivity'); need('Tomar punto GPS preciso', wait=30); time.sleep(6)
n = detail('27-satelite-sin-senal'); print('Satélite sin señal:', n)
if n < 2000: raise SystemExit('El satélite que ya se había visto no se ve sin señal')
goto('43.7384,7.4246'); n = detail('28-calles-sin-senal'); print('Calles descargadas, sin señal, debajo del satélite:', n)
if n < 15: raise SystemExit('El mapa descargado no se dibuja')
tap('Cambiar mapa'); shot('29-menu-mapas'); tap('Colombia sin internet'); time.sleep(5); print('Calles descargadas:', detail('30-colombia-sin-internet'))
sh('svc wifi enable'); sh('svc data enable'); time.sleep(8)
tap('Cambiar mapa'); tap('Satélite con nombres'); tap('Cambiar mapa'); tap('Ver como si no'); time.sleep(4); shot('31-solo-guardado'); tap('Cambiar mapa'); tap('Volver a usar internet')

# Buscar coordenadas, tema oscuro y reabrir: los datos siguen ahí
goto('10.4631,-73.2532')
sh('cmd uimode night yes'); time.sleep(4); shot('23-oscuro')
sh(f'am force-stop {PKG}'); sh(f'am start -W -n {PKG}/co.diro.geomarcas.MainActivity'); need('Tomar punto GPS preciso', wait=30)
tap('Lista de puntos'); scroll('Lote'); scroll('Ruta 20'); shot('24-lista-oscuro'); scroll('Poste 14', up=True, exact=True)
tap('Poste 14', exact=True); tap('Editar', exact=True); scroll('Transformador, Pararrayos'); shot('25-campos')

# Foto con la cámara del emulador: el MT y el punto quedan escritos en ella
scroll('Tomar foto'); tap('Tomar foto'); need('Qué MT estás'); write('Ej.: 12345', '5588'); shot('32-pide-mt'); tap('Continuar', exact=True); time.sleep(6)
for _ in range(6):  # avisos de la primera vez
    b = next((n for n in nodes() if (n.get('text') or '').lower() in ('next', 'siguiente', 'while using the app', 'ok', 'got it', 'continue')), None)
    if b is None: break
    x, y = center(b); sh(f'input tap {x} {y}'); time.sleep(2)
shot('33-camara'); sh('input keyevent 27'); time.sleep(5); shot('34-camara-tomada')
sh('input tap 540 2180')  # el visto bueno de la cámara no tiene texto
if find('Tomar foto', wait=25) is None: print('SIN PROBAR: la cámara del emulador no entregó la foto')
else:
    scroll('Tomar foto'); time.sleep(3); shot('35-con-foto'); tap('Guardar', exact=True); time.sleep(5); shot('36-guardada')
    jpg = subprocess.run(['adb', 'shell', '-T', 'run-as', PKG, 'sh'], input=b'cat files/photos/camara-*\n', capture_output=True, timeout=120).stdout
    open('capturas/37-foto-con-sello.jpg', 'wb').write(jpg); print('Foto con sello:', len(jpg), 'bytes')
crash()
print('OK: recorrido completo')
