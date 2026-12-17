// AMEC · panel del brazalete y gemelo digital.
// Recibe el estado del ESP32 por WebSocket (puerto 81) cinco veces por segundo.
'use strict';

const $ = (id) => document.getElementById(id);
const clamp = (x, a, b) => Math.max(a, Math.min(b, x));
const num = (x, d = 0) => (Number.isFinite(x) ? x : d);

// ?ws=8081 sirve para probar la página con un emulador en la PC.
const PUERTO_WS = new URLSearchParams(location.search).get('ws') || 81;
let ws = null;
let ultimoMensaje = 0;

// ------------------------------------------------------------------ conexión
function conectar() {
  ws = new WebSocket(`ws://${location.hostname || '192.168.4.1'}:${PUERTO_WS}/`);
  ws.onopen = () => {
    marcarChip('chipEsp', 'ok', 'ESP32 conectado');
    const ip = localStorage.getItem('ipPc');
    if (ip) enviar({ cmd: 'twin', ip, port: 5005 });
  };
  ws.onclose = () => {
    marcarChip('chipEsp', 'bad', 'Sin conexión con el ESP32');
    setTimeout(conectar, 1500);
  };
  ws.onmessage = (e) => {
    let m;
    try { m = JSON.parse(e.data); } catch { return; }
    if (m.type === 'state') mostrar(m);
    else if (m.type === 'error') $('txtGemelo').textContent = 'Error: ' + m.msg;
  };
}
function enviar(orden) {
  if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(orden));
}
function marcarChip(id, clase, titulo) {
  const c = $(id);
  c.classList.remove('ok', 'warn', 'bad');
  if (clase) c.classList.add(clase);
  c.title = titulo;
}

// ------------------------------------------------------------- estado general
function mostrar(m) {
  ultimoMensaje = performance.now();
  const conectado = !!m.imuConnected;
  const calibrado = !!m.imuCalibrated;

  // Chips de estado
  marcarChip('chipImu', !conectado ? 'bad' : calibrado ? 'ok' : 'warn',
    !conectado ? 'Brazalete desconectado' : calibrado ? 'Brazalete listo' : 'Calibrando el brazalete');
  const twinFijo = m.twin && !m.twin.startsWith('broadcast');
  marcarChip('chipTwin', twinFijo ? 'ok' : 'warn', twinFijo ? 'Gemelo: ' + m.twin : 'Buscando la PC del gemelo');
  const rssi = num(m.rssi);
  const barras = rssi === 0 ? 0 : rssi > -55 ? 4 : rssi > -65 ? 3 : rssi > -75 ? 2 : 1;
  $('chipWifi').dataset.n = barras;
  $('wifiTxt').textContent = rssi ? `${rssi} dBm` : 'sin Wi-Fi';
  $('chipWifi').title = m.ssid ? `Wi-Fi: ${m.ssid}` : 'Sin Wi-Fi';

  // Qué vista mostrar
  $('vistaSinBrazalete').hidden = conectado;
  $('vistaCal').hidden = !(conectado && !calibrado);
  $('vistaTablero').hidden = !(conectado && calibrado);
  if (conectado && !calibrado) mostrarCalibracion(m);
  else pasoAnterior = -1;

  mostrarTablero(m);
  $('pie').textContent = `v ${num(m.v).toFixed(2)} m/s · w ${num(m.w).toFixed(2)} rad/s`;
}

// --------------------------------------------------- asistente de calibración
const TEXTOS = {
  0: ['Mano quieta', 'Pon la mano recta, como si sostuvieras un control, y no la muevas.'],
  1: ['Gesto de AVANZAR', 'Inclina la mano hacia adelante o hacia arriba (más de 25°) y sostenla quieta.'],
  2: ['Gira la muñeca a la IZQUIERDA', 'Como si giraras una perilla. Pasa de 25° y sostenla quieta.'],
  3: ['¡Bien! Vuelve a neutro', 'Regresa la mano a la posición recta del inicio.'],
};
let pasoAnterior = -1;   // último paso de gesto visto (para saber qué sigue a "volver")

function mostrarCalibracion(m) {
  const paso = num(m.step);
  const guiada = !!m.guided;
  if (paso === 1 || paso === 2) pasoAnterior = paso;
  // Indicador de pasos: actual, hechos y ocultos (si solo se calibra el neutro)
  const actual = paso === 3 ? pasoAnterior : paso;
  document.querySelectorAll('#pasos li').forEach((li) => {
    const p = Number(li.dataset.p);
    li.classList.toggle('oculto', !guiada && p > 0);
    li.classList.toggle('actual', p === actual && paso !== 3);
    li.classList.toggle('hecho', p < actual || (paso === 3 && p <= pasoAnterior));
  });
  // Ilustración del paso
  document.querySelectorAll('.cal-ilus .ilus').forEach((s) => s.classList.toggle('ver', Number(s.dataset.ilus) === paso));
  const [titulo, texto] = TEXTOS[paso] || TEXTOS[0];
  $('calTitulo').textContent = guiada || paso !== 0 ? titulo : 'Calibrando el neutro';
  $('calTexto').textContent = texto;
  // Avisos del ESP32 cuando el gesto no se entendió (empiezan con "Eso…")
  const aviso = m.calMsg && m.calMsg.startsWith('Eso') ? m.calMsg : '';
  $('calAviso').hidden = !aviso;
  $('calAviso').textContent = aviso;

  // Anillos: exterior = cuánto se inclinó; interior = cuánto lleva sostenido.
  const rel = num(m.relMag), gmin = num(m.gmin, 25);
  const sostener = clamp(num(m.holdMs) / Math.max(1, num(m.holdNeed, 600)), 0, 1);
  let angulo = 0;
  if (paso === 1 || paso === 2) angulo = clamp(rel / gmin, 0, 1);
  else if (paso === 3) angulo = clamp(1 - rel / Math.max(1, gmin), 0, 1);
  else angulo = sostener;  // neutro: solo cuenta el tiempo quieto
  $('ringAngulo').style.strokeDasharray = `${angulo * 100} 100`;
  $('ringSostener').style.strokeDasharray = `${sostener * 100} 100`;
  if (paso === 0) { $('calNum').textContent = `${Math.round(sostener * 100)}%`; $('calSub').textContent = 'quieto'; }
  else { $('calNum').textContent = `${Math.round(rel)}°`; $('calSub').textContent = paso === 3 ? 'vuelve a 0°' : `meta ${gmin}°`; }
}

// ----------------------------------------------------------------- tablero
function mostrarTablero(m) {
  const lim = num(m.lim, 40), dz = num(m.dz, 15);
  const gA = num(m.gAvance), gM = num(m.gMuneca), gP = num(m.gApuntar);

  // Aviso de seguro / watchdog
  const aviso = m.blocked ? 'Seguro activo: vuelve la mano a neutro para mover el robot.'
    : m.wd ? 'Se detuvo por seguridad: dejaron de llegar datos del brazalete.' : '';
  $('avisoSeguro').hidden = !aviso;
  $('avisoTxt').textContent = aviso;

  // Mando: Y = avanzar, X = giro (izquierda a la izquierda)
  const R = 100;
  $('padZona').setAttribute('r', (dz / lim) * R);
  let x = (-(gM + gP) / lim) * R, y = (-gA / lim) * R;
  const largo = Math.hypot(x, y);
  if (largo > R) { x *= R / largo; y *= R / largo; }
  const punto = $('padPunto');
  punto.setAttribute('cx', x.toFixed(1));
  punto.setAttribute('cy', y.toFixed(1));
  punto.classList.toggle('quieto', Math.abs(gA) < dz && Math.abs(gM) < dz && Math.abs(gP) < dz);
  $('padLinea').setAttribute('x2', x.toFixed(1));
  $('padLinea').setAttribute('y2', y.toFixed(1));
  for (const [id, g] of [['Avance', gA], ['Muneca', gM], ['Apuntar', gP]]) {
    $('m' + id).value = clamp(g / lim, -1, 1);
    $('g' + id).textContent = `${g >= 0 ? '+' : ''}${Math.round(g)}°`;
  }

  // Velocidades
  const vmax = num(m.vmax, 0.2), wmax = num(m.wmax, 1.2);
  barraBi('barV', num(m.v) / vmax);
  barraBi('barW', -num(m.w) / wmax);  // giro a la izquierda se dibuja a la izquierda
  $('txtV').textContent = `${num(m.v).toFixed(2)} m/s`;
  $('txtW').textContent = `${num(m.w).toFixed(2)} rad/s`;
  rueda('barL', num(m.wL)); rueda('barR', num(m.wR));
  $('txtL').textContent = num(m.wL).toFixed(1);
  $('txtR').textContent = num(m.wR).toFixed(1);

  // Gemelo
  const twinFijo = m.twin && !m.twin.startsWith('broadcast');
  $('enlaceLinea').classList.toggle('vivo', !!twinFijo);
  $('txtGemelo').textContent = twinFijo
    ? `Enviando al gemelo en ${m.twin} (20 veces por segundo).`
    : 'Buscando la PC con CoppeliaSim… Abre la escena y pulsa Play.';

  // Sensor crudo
  for (const id of ['roll', 'pitch', 'yaw']) $(id).textContent = Number.isFinite(m[id]) ? `${m[id].toFixed(0)}°` : '—';

  integrarRecorrido(m);
}

function barraBi(id, f) {
  f = clamp(f, -1, 1);
  const b = $(id);
  b.style.width = `${Math.abs(f) * 50}%`;
  b.style.left = f >= 0 ? '50%' : `${50 - Math.abs(f) * 50}%`;
}
function rueda(id, w) {
  const f = clamp(Math.abs(w) / 8, 0, 1);  // 8 rad/s llena la barra
  const b = $(id);
  b.style.height = `${f * 50}%`;
  b.classList.toggle('atras', w < 0);
}

// --------------------------------------------- recorrido estimado (odometría)
const lienzo = $('lienzo');
const ctx = lienzo.getContext('2d');
const pose = { x: 0, y: 0, th: Math.PI / 2 };  // empieza mirando "hacia arriba"
let rastro = [];
let tPrevio = null;
const ESCALA = 140;  // píxeles por metro
let centro = { x: 0, y: 0 };

function integrarRecorrido(m) {
  const t = num(m.t_ms);
  if (tPrevio !== null) {
    const dt = clamp((t - tPrevio) / 1000, 0, 0.5);
    pose.th += num(m.w) * dt;
    pose.x += num(m.v) * Math.cos(pose.th) * dt;
    pose.y += num(m.v) * Math.sin(pose.th) * dt;
    const u = rastro[rastro.length - 1];
    if (!u || Math.hypot(u.x - pose.x, u.y - pose.y) > 0.01) rastro.push({ x: pose.x, y: pose.y });
    if (rastro.length > 800) rastro.shift();
  }
  tPrevio = t;
  dibujar();
}

function dibujar() {
  const dpr = window.devicePixelRatio || 1;
  const W = lienzo.clientWidth, H = lienzo.clientHeight;
  if (lienzo.width !== W * dpr || lienzo.height !== H * dpr) { lienzo.width = W * dpr; lienzo.height = H * dpr; }
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, W, H);
  // La vista sigue al robot cuando se acerca al borde
  const mx = (W / 2 - 30) / ESCALA, my = (H / 2 - 30) / ESCALA;
  centro.x = clamp(centro.x, pose.x - mx, pose.x + mx);
  centro.y = clamp(centro.y, pose.y - my, pose.y + my);
  const aPx = (p) => [W / 2 + (p.x - centro.x) * ESCALA, H / 2 - (p.y - centro.y) * ESCALA];

  // Cuadrícula de 25 cm
  const css = getComputedStyle(document.documentElement);
  ctx.strokeStyle = css.getPropertyValue('--line'); ctx.lineWidth = 1;
  const paso = 0.25 * ESCALA;
  const ox = ((W / 2 - centro.x * ESCALA) % paso + paso) % paso, oy = ((H / 2 + centro.y * ESCALA) % paso + paso) % paso;
  ctx.beginPath();
  for (let x = ox; x < W; x += paso) { ctx.moveTo(x, 0); ctx.lineTo(x, H); }
  for (let y = oy; y < H; y += paso) { ctx.moveTo(0, y); ctx.lineTo(W, y); }
  ctx.stroke();

  // Rastro
  if (rastro.length > 1) {
    ctx.strokeStyle = css.getPropertyValue('--acc2'); ctx.lineWidth = 3; ctx.lineCap = 'round'; ctx.lineJoin = 'round';
    ctx.beginPath();
    rastro.forEach((p, i) => { const [x, y] = aPx(p); i ? ctx.lineTo(x, y) : ctx.moveTo(x, y); });
    ctx.stroke();
  }
  // Robot
  const [rx, ry] = aPx(pose);
  ctx.save(); ctx.translate(rx, ry); ctx.rotate(-pose.th + Math.PI / 2);
  ctx.fillStyle = '#2c3a57'; ctx.strokeStyle = css.getPropertyValue('--acc'); ctx.lineWidth = 2;
  ctx.beginPath(); ctx.roundRect(-11, -14, 22, 28, 6); ctx.fill(); ctx.stroke();
  ctx.fillStyle = '#0b1220'; ctx.fillRect(-15, -4, 4, 12); ctx.fillRect(11, -4, 4, 12);
  ctx.fillStyle = css.getPropertyValue('--acc'); ctx.beginPath(); ctx.moveTo(0, -22); ctx.lineTo(-6, -15); ctx.lineTo(6, -15); ctx.fill();
  ctx.restore();
}
$('btnLimpiar').onclick = () => { rastro = []; pose.x = pose.y = 0; pose.th = Math.PI / 2; centro = { x: 0, y: 0 }; dibujar(); };
new ResizeObserver(dibujar).observe(lienzo);

// ----------------------------------------------------------------- botones
$('btnStop').onclick = () => enviar({ cmd: 'stop' });
$('btnCal').onclick = () => enviar({ cmd: 'cal' });
$('btnGestos').onclick = () => enviar({ cmd: 'gestos' });
$('ipPc').value = localStorage.getItem('ipPc') || '';
$('btnIp').onclick = () => {
  const ip = $('ipPc').value.trim();
  if (ip) { localStorage.setItem('ipPc', ip); enviar({ cmd: 'twin', ip, port: 5005 }); }
  else { localStorage.removeItem('ipPc'); }
};

// Si dejan de llegar mensajes, avisarlo en el chip del ESP32.
setInterval(() => {
  if (ws && ws.readyState === WebSocket.OPEN && performance.now() - ultimoMensaje > 2500) {
    marcarChip('chipEsp', 'warn', 'ESP32 conectado pero sin datos');
  }
}, 1000);

conectar();
