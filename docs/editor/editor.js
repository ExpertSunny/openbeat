// The page: layers, settings, dragging, undo and saving in this browser.
'use strict';

const $ = (id) => document.getElementById(id);

let face = blank();
let selected = null; // id of a layer, or 'background'
const extra = new Set(); // ids of further layers that move along with it
let tab = 'props';
let size = { bytes: 0 };
const undo = [], redo = [];

const clock = new Date();
const now = { hour: clock.getHours(), minute: clock.getMinutes(), day: clock.getDate(), month: clock.getMonth() + 1, weekday: clock.getDay(), h12: false, steps: 10240, bpm: 72, battery: 4 };

const isLive = (l) => !!l && Object.hasOwn(LIVE, l.kind);
const layer = () => face.layers.find((l) => l.id === selected);
const together = () => face.layers.filter((l) => l.id === selected || extra.has(l.id));

const SHAPES = { rect: 'Rectangle', ellipse: 'Ellipse', triangle: 'Triangle', star: 'Star', ring: 'Ring', ticks: 'Tick marks', heart: 'Heart', steps: 'Footsteps', bolt: 'Bolt', icon: 'Icon' };
const titleOf = (l) => l.name || (isLive(l) ? LIVE[l.kind].label : l.kind === 'text' ? l.text.split('\n')[0] || 'Text' : l.kind === 'image' ? 'Picture' : l.shape === 'icon' ? capital(l.icon) : SHAPES[l.shape]);
const capital = (text) => text[0].toUpperCase() + text.slice(1);

// ---- Small helpers ----------------------------------------------------------------------------------

function el(tag, props = {}, ...kids) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else if (key in node && key !== 'list') node[key] = value;
    else node.setAttribute(key, value);
  }
  node.append(...kids.filter((kid) => kid != null));
  return node;
}

let toastTimer;
function toast(text) {
  $('toast').textContent = text;
  $('toast').classList.add('on');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => $('toast').classList.remove('on'), 5000);
}

function pickFile(accept, action, multiple = false) {
  const input = el('input', { type: 'file', accept, multiple });
  input.addEventListener('change', () => input.files[0] && attempt(() => action(multiple ? [...input.files] : input.files[0])));
  input.click();
}

async function attempt(action) {
  try { await action(); } catch (e) { toast(e.message || 'That did not work.'); }
}

// ---- Changing and undoing -----------------------------------------------------------------------------

let lastKey = null, lastTime = 0;

/** Call before a change. Changes with the same [key] shortly after each other are undone together. */
function remember(key = null) {
  const time = performance.now();
  if (key && key === lastKey && time - lastTime < 900) { lastTime = time; return; }
  lastKey = key;
  lastTime = time;
  undo.push(copy(face));
  if (undo.length > 100) undo.shift();
  redo.length = 0;
}

function travel(from, to) {
  if (!from.length) return;
  to.push(copy(face));
  face = from.pop();
  lastKey = null;
  if (selected !== 'background' && !layer()) { selected = null; extra.clear(); }
  everythingChanged();
}

/** Changes the selected layer from the settings, keeping its middle in place when its size changes. */
function edit(key, change) {
  const l = layer();
  remember(key + selected);
  const before = l && sizeOf(l);
  change(l);
  if (l && before && !/^[xy]$/.test(key)) {
    const after = sizeOf(l);
    const anchor = l.kind === 'text' ? { left: 0, right: 1 }[l.align] ?? 0.5 : 0.5;
    if (!('w' in l && !isLive(l))) {
      l.x = Math.round(l.x + (before.w - after.w) * anchor);
      l.y = Math.round(l.y + (before.h - after.h) * 0.5);
    }
  }
  keepInside(l);
  changed();
}

/** What the watch fills in has to be on the screen completely. */
function keepInside(l) {
  if (!isLive(l)) return;
  const { w, h } = sizeOf(l);
  l.x = Math.round(Math.max(0, Math.min(W - w, l.x)));
  l.y = Math.round(Math.max(0, Math.min(H - h, l.y)));
}

let frame = 0, measure = 0, saving = 0;

function changed() {
  if (!frame) frame = requestAnimationFrame(() => { frame = 0; draw(); });
  clearTimeout(measure);
  measure = setTimeout(() => { size = pack(face, now); showStatus(); }, 250);
  clearTimeout(saving);
  saving = setTimeout(save, 600);
}

/** Moves everything selected by the same distance, as far as the live layers stay on the screen. */
function moveTogether(places, dx, dy) {
  for (const { l, x, y } of places) {
    if (!isLive(l)) continue;
    const { w, h } = sizeOf(l);
    dx = Math.max(-x, Math.min(W - w - x, dx));
    dy = Math.max(-y, Math.min(H - h - y, dy));
  }
  for (const { l, x, y } of places) { l.x = Math.round(x + dx); l.y = Math.round(y + dy); }
}
const placesOf = (layers) => layers.map((l) => ({ l, x: l.x, y: l.y }));

function everythingChanged() {
  for (const id of extra) if (id === selected || !face.layers.some((l) => l.id === id)) extra.delete(id);
  $('name').value = face.name;
  changed();
  showLayers();
  showPanel();
}

/** With [more], adds a layer to the selection or takes it out again. */
function select(id, more = false) {
  if (more && layer() && id !== 'background') {
    if (id === selected) {
      selected = extra.values().next().value ?? null;
      extra.delete(selected);
    } else if (!extra.delete(id)) extra.add(id);
  } else {
    selected = id;
    extra.clear();
  }
  tab = 'props';
  showLayers();
  showPanel();
  drawOverlay();
}

// ---- The watch ----------------------------------------------------------------------------------------

let zoom = 2;
let drag = null;

function resize() {
  const box = $('stage').getBoundingClientRect();
  zoom = Math.max(0.6, Math.min(4, (box.width - 60) / W, (box.height - 110) / H));
  $('case').style.width = `${W * zoom}px`;
  $('case').style.height = `${H * zoom}px`;
  drawGrid();
  drawOverlay();
}

/** How the editor looks, which is not part of the face. */
const view = { grid: false, step: 20, strength: 25, snap: false, pixels: false };
try {
  const saved = JSON.parse(localStorage.getItem('openbeat-editor-view'));
  for (const key of Object.keys(view)) if (typeof saved?.[key] === typeof view[key]) view[key] = saved[key];
  view.step = Math.min(120, Math.max(4, Math.round(view.step) || 20));
} catch { /* The usual view will do. */ }

function setView(changes) {
  Object.assign(view, changes);
  try { localStorage.setItem('openbeat-editor-view', JSON.stringify(view)); } catch { /* Only lasts until the page closes then. */ }
  drawGrid();
  $('screen').classList.toggle('pixels', view.pixels);
}

function drawGrid() {
  const grid = $('grid');
  grid.hidden = !view.grid;
  $('grid-toggle').setAttribute('aria-pressed', String(view.grid));
  if (!view.grid) return;
  const lines = [];
  for (let x = view.step; x < W; x += view.step) if (x !== W / 2) lines.push(el('i', { style: `left:${x * zoom}px;top:0;bottom:0;width:1px;opacity:${view.strength / 100}` }));
  for (let y = view.step; y < H; y += view.step) if (y !== H / 2) lines.push(el('i', { style: `top:${y * zoom}px;left:0;right:0;height:1px;opacity:${view.strength / 100}` }));
  lines.push(el('i', { className: 'middle', style: `left:${W * zoom / 2}px;top:0;bottom:0;width:1px` }), el('i', { className: 'middle', style: `top:${H * zoom / 2}px;left:0;right:0;height:1px` }));
  grid.replaceChildren(...lines);
}

function draw() {
  $('screen').getContext('2d').drawImage(render(face, now), 0, 0);
  drawOverlay();
  $('undo').disabled = !undo.length;
  $('redo').disabled = !redo.length;
}

function drawOverlay() {
  const over = $('over');
  const l = layer();
  // A handle that is being dragged has to stay the same element.
  if (!drag?.handle) over.replaceChildren();
  over.querySelectorAll('.guide, .hint, .also').forEach((it) => it.remove());
  for (const other of together()) if (other !== l && other.visible) over.append(boxAround(other, 'box also'));
  if (drag?.moving) {
    for (const other of face.layers) if (other !== l && isLive(other) && other.visible) over.append(boxAround(other, 'box hint'));
    for (const [axis, at] of drag.guides) {
      over.append(el('div', { className: 'guide', style: axis === 'x' ? `left:${at * zoom}px;top:0;bottom:0;width:1px` : `top:${at * zoom}px;left:0;right:0;height:1px` }));
    }
  }
  if (!l || !l.visible) return;
  let box = over.querySelector('.box.main');
  if (box) { place(box, l); return; }
  box = boxAround(l, 'box main');
  if (!l.locked) {
    box.append(el('div', { className: 'handle size', title: 'Drag to resize', onpointerdown: (e) => startHandle(e, 'size') }));
    if ('rot' in l) box.append(el('div', { className: 'handle turn', title: 'Drag to turn', onpointerdown: (e) => startHandle(e, 'turn') }));
  }
  over.append(box);
}

function place(box, l) {
  const { w, h } = sizeOf(l);
  Object.assign(box.style, { left: `${l.x * zoom}px`, top: `${l.y * zoom}px`, width: `${w * zoom}px`, height: `${h * zoom}px`, transform: `rotate(${l.rot || 0}deg)` });
}
const boxAround = (l, className) => { const box = el('div', { className }); place(box, l); return box; };

function pointAt(e) {
  const box = $('screen').getBoundingClientRect();
  return { x: (e.clientX - box.left) / zoom, y: (e.clientY - box.top) / zoom };
}

/** The point as seen from the middle of a layer, before it was turned. */
function inside(l, point) {
  const { w, h } = sizeOf(l);
  const a = -(l.rot || 0) * Math.PI / 180;
  const dx = point.x - l.x - w / 2, dy = point.y - l.y - h / 2;
  return { x: dx * Math.cos(a) - dy * Math.sin(a), y: dx * Math.sin(a) + dy * Math.cos(a), w, h };
}

function layerAt(point) {
  const order = [...face.layers.filter((l) => !isLive(l)), ...face.layers.filter(isLive)].reverse();
  const reach = 5 / zoom;
  return order.find((l) => {
    if (!l.visible || l.locked) return false;
    const at = inside(l, point);
    return Math.abs(at.x) <= at.w / 2 + reach && Math.abs(at.y) <= at.h / 2 + reach;
  });
}

function startMove(e) {
  if (e.button) return;
  document.activeElement?.blur?.();
  const point = pointAt(e);
  const hit = layerAt(point);
  if (e.shiftKey) { if (hit) select(hit.id, true); return; }
  if (hit && extra.has(hit.id)) { extra.add(selected); extra.delete(hit.id); selected = hit.id; showLayers(); showPanel(); }
  else if (!hit || hit.id !== selected) select(hit?.id ?? 'background');
  if (hit) drag = { pointer: e.pointerId, from: point, places: placesOf(together().filter((l) => !l.locked)), guides: [], moving: false };
}

function startHandle(e, handle) {
  e.stopPropagation();
  e.preventDefault();
  const l = layer();
  const { w, h } = sizeOf(l);
  drag = { pointer: e.pointerId, from: pointAt(e), handle, guides: [], moving: false, before: structuredClone(l), w, h, start: inside(l, pointAt(e)) };
  extra.clear();
}

function move(e) {
  if (!drag || e.pointerId !== drag.pointer) return;
  const l = layer();
  if (!l) { drag = null; return; }
  const point = pointAt(e);
  if (!drag.moving) {
    if (Math.hypot(point.x - drag.from.x, point.y - drag.from.y) * zoom < 4) return;
    drag.moving = true;
    remember();
  }
  if (drag.handle === 'turn') {
    const { w, h } = sizeOf(l);
    const angle = Math.atan2(point.x - l.x - w / 2, -(point.y - l.y - h / 2)) * 180 / Math.PI;
    l.rot = Math.round(angle);
    if (!e.altKey && Math.abs(l.rot - Math.round(l.rot / 45) * 45) < 4) l.rot = Math.round(l.rot / 45) * 45;
  } else if (drag.handle === 'size') resizeLayer(l, point, e.shiftKey);
  else {
    const from = drag.places.find((it) => it.l === l) ?? drag.places[0];
    if (!from) return;
    l.x = from.x + point.x - drag.from.x;
    l.y = from.y + point.y - drag.from.y;
    snap(l, e.altKey);
    moveTogether(drag.places, l.x - from.x, l.y - from.y);
  }
  changed();
  showPanel();
}

/** The corner across from the handle stays where it is, also when the layer is turned. */
function resizeLayer(l, point, shift) {
  const was = drag.before;
  const a = (was.rot || 0) * Math.PI / 180, cos = Math.cos(a), sin = Math.sin(a);
  const turn = (x, y) => [x * cos - y * sin, x * sin + y * cos];
  const [cx, cy] = turn(-drag.w / 2, -drag.h / 2);
  const corner = { x: was.x + drag.w / 2 + cx, y: was.y + drag.h / 2 + cy };
  const at = inside(was, point);
  const across = Math.max(0.01, 1 + (at.x - drag.start.x) / drag.w), down = Math.max(0.01, 1 + (at.y - drag.start.y) / drag.h);
  const both = Math.max(across, down);
  if ('w' in was && !(l.kind === 'battery' && l.look === 'words')) {
    // Pictures keep their proportions unless Shift is held, others only do so when it is.
    const keep = (l.kind === 'image') !== shift;
    l.w = Math.max(1, Math.min(2000, Math.round(was.w * (keep ? both : across))));
    l.h = Math.max(1, Math.min(2000, Math.round(was.h * (keep ? both : down))));
  } else l.size = Math.max(4, Math.min(400, Math.round(was.size * both * 2) / 2));
  const { w, h } = sizeOf(l);
  const [mx, my] = turn(w / 2, h / 2);
  l.x = Math.round(corner.x + mx - w / 2);
  l.y = Math.round(corner.y + my - h / 2);
  keepInside(l);
}
/** Lines up with the middle and edges of the screen and of other layers. */
function snap(l, off) {
  drag.guides = [];
  const { w, h } = sizeOf(l);
  const turned = (l.rot || 0) % 180 !== 0;
  for (const [axis, length, screen, measureOf] of [['x', w, W, 'w'], ['y', h, H, 'h']]) {
    let best = null;
    if (!off) {
      const lines = [screen / 2];
      for (const other of face.layers) {
        if (other === l || extra.has(other.id) || !other.visible || other.kind === 'image') continue;
        const by = sizeOf(other)[measureOf];
        lines.push(other[axis], other[axis] + by / 2, other[axis] + by);
      }
      for (const at of lines) {
        for (const own of turned ? [length / 2] : [length / 2, 0, length]) {
          const gap = Math.abs(l[axis] + own - at);
          if (gap <= 3 && (!best || gap < best.gap - 0.01)) best = { gap, at, to: at - own };
        }
      }
    }
    // Other layers come first, then the grid takes whatever edge or middle is closest to a line.
    if (!off && !best && view.grid && view.snap) {
      for (const own of turned ? [length / 2] : [0, length / 2, length]) {
        const at = Math.round((l[axis] + own) / view.step) * view.step;
        const gap = Math.abs(l[axis] + own - at);
        if (!best || gap < best.gap - 0.01) best = { gap, at, to: at - own };
      }
    }
    if (best) drag.guides.push([axis, best.at]);
    l[axis] = Math.round(best ? best.to : l[axis]);
  }
}

function drop(e) {
  if (!drag || e.pointerId !== drag.pointer) return;
  drag = null;
  drawOverlay();
  showLayers();
}

function showStatus() {
  const problems = [];
  const boxes = [];
  for (const l of face.layers) {
    if (!isLive(l) || !l.visible) continue;
    const look = live(l);
    if (look.w > W || look.h > H) problems.push(['bad', `${titleOf(l)} is larger than the screen.`]);
    if (look.cells.some((cell, i) => i && (l.stack ? cell.dy < i * cell.h : cell.dx < i * cell.w))) problems.push(['warn', `The digits of ${titleOf(l)} overlap and may cut into each other. Raise their spacing.`]);
    boxes.push({ l, x: l.x, y: l.y, w: look.w, h: look.h });
  }
  for (let i = 0; i < boxes.length; i++) {
    for (let k = 0; k < i; k++) {
      const a = boxes[i], b = boxes[k];
      if (a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h) problems.push(['warn', `${titleOf(b.l)} and ${titleOf(a.l)} overlap. The watch may draw one over the other.`]);
    }
  }
  if (size.bytes > MAX_FACE) problems.unshift(['bad', 'Too big for the watch. Make the digits smaller or the background simpler.']);
  const text = `${Math.round(size.bytes / 1024)} KB of ${MAX_FACE / 1024} KB on the watch`;
  $('status').replaceChildren(...problems.slice(0, 2).map(([kind, it]) => el('div', { className: kind, textContent: it })), text);
  return problems.find(([kind]) => kind === 'bad')?.[1];
}

// ---- Layers ---------------------------------------------------------------------------------------------

function showLayers() {
  const row = (l) => el('div', { className: `layer${l.id === selected || extra.has(l.id) ? ' on' : ''}${l.visible ? '' : ' off'}` },
    el('button', { className: 'pick', textContent: titleOf(l), onclick: (e) => select(l.id, e.shiftKey || e.ctrlKey || e.metaKey), 'aria-pressed': String(l.id === selected || extra.has(l.id)) }),
    el('button', { className: `icon${l.locked ? ' set' : ''}`, title: l.locked ? 'Unlock' : 'Lock', 'aria-label': `${l.locked ? 'Unlock' : 'Lock'} ${titleOf(l)}`, textContent: l.locked ? '🔒' : '🔓', onclick: () => { remember(); l.locked = !l.locked; everythingChanged(); } }),
    el('button', { className: `icon${l.visible ? '' : ' set'}`, title: l.visible ? 'Hide' : 'Show', 'aria-label': `${l.visible ? 'Hide' : 'Show'} ${titleOf(l)}`, textContent: l.visible ? '👁' : '–', onclick: () => { remember(); l.visible = !l.visible; everythingChanged(); } }));
  const filled = face.layers.filter(isLive), art = face.layers.filter((l) => !isLive(l)).reverse();
  $('layers').replaceChildren(
    el('h3', { textContent: 'Live, always on top' }),
    ...filled.map(row), filled.length ? '' : el('p', { className: 'note', textContent: 'Add the time, date, steps and more.' }),
    el('h3', { textContent: 'Artwork' }),
    ...art.map(row), art.length ? '' : el('p', { className: 'note', textContent: 'Add text, pictures and shapes.' }),
    el('h3', { textContent: 'Behind everything' }),
    el('div', { className: `layer${selected === 'background' ? ' on' : ''}` }, el('button', { className: 'pick', textContent: 'Background', onclick: () => select('background') })),
  );
}

function add(l, keepPlace = false) {
  if (face.layers.length >= MAX_LAYERS) { toast('A face can have 100 layers at most.'); return; }
  remember();
  if (!keepPlace) {
    const { w, h } = sizeOf(l);
    l.x = Math.round((W - w) / 2);
    l.y = Math.round((H - h) / 2);
  }
  face.layers.push(l);
  keepInside(l);
  selected = l.id;
  extra.clear();
  tab = 'props';
  everythingChanged();
}

function remove() {
  if (!layer()) return;
  remember();
  face.layers = face.layers.filter((l) => l.id !== selected && !extra.has(l.id));
  selected = null;
  extra.clear();
  everythingChanged();
}

function duplicate() {
  const l = layer();
  if (!l) return;
  if (isLive(l)) { toast('The watch can show each live value only once.'); return; }
  add({ ...structuredClone(l), id: newId(), x: l.x + 8, y: l.y + 8 }, true);
}

function reorder(by) {
  const l = layer();
  const art = face.layers.filter((it) => !isLive(it));
  const at = art.indexOf(l), to = at + by;
  if (at < 0 || to < 0 || to >= art.length) return;
  remember();
  art.splice(at, 1);
  art.splice(to, 0, l);
  face.layers = [...art, ...face.layers.filter(isLive)];
  everythingChanged();
}

async function addPicture(file) {
  const url = await importPicture(file);
  const used = Object.values(face.assets).concat(Object.values(face.fonts)).reduce((sum, it) => sum + it.length, 0);
  if (used + url.length > MAX_ASSETS) throw new Error('The pictures and fonts in this face are too large together.');
  const id = newId();
  // Not part of undo: an unused picture is left out when the face is saved.
  face.assets[id] = url;
  loaded.set(id, await asImage(url));
  return id;
}

/** Adds several pictures. One that cannot be opened does not stop the others. */
async function addImages(files) {
  const failed = [];
  for (const file of files) {
    try { await addImageLayer(file); } catch (e) { failed.push(files.length > 1 ? `${file.name}: ${e.message}` : e.message); }
  }
  if (failed.length) throw new Error(failed.slice(0, 3).join(' '));
}
const pickImages = () => pickFile('image/*', addImages, true);

function iconDialog() {
  const choose = (label, content, action) => el('button', { title: label, 'aria-label': label, onclick: () => { $('dialog').close(); action(); } }, content);
  const example = (icon) => {
    const c = canvas(56, 56);
    drawArt(c, { ...usual('shape'), shape: 'icon', icon, thick: 2, x: 4, y: 4, w: 48, h: 48 });
    return c.canvas;
  };
  const filled = { heart: 'Heart', steps: 'Footsteps', bolt: 'Bolt', star: 'Star' };
  dialog(el('h2', { textContent: 'Add an icon' }),
    el('div', { className: 'icons' },
      ...Object.entries(filled).map(([shape, label]) => {
        const c = canvas(56, 56);
        drawArt(c, { ...usual('shape'), shape, x: 4, y: 4, w: 48, h: 48 });
        return choose(label, c.canvas, () => add(make('shape', { shape, w: 32, h: 32 })));
      }),
      ...Object.keys(ICONS).map((icon) => choose(capital(icon), example(icon), () => add(make('shape', { shape: 'icon', icon, thick: 2, w: 32, h: 32 }))))),
    heading('Emoji'),
    el('div', { className: 'icons' }, ...EMOJI.map((it) => choose(it, it, () => add(make('text', { text: `${it}\ufe0f`, name: it, size: 32, weight: 400, font: 'sans-serif' }))))),
    row('Your own', button('Choose image files', () => { $('dialog').close(); pickImages(); })),
    note('PNG, SVG and WebP icons keep their transparent parts.'));
}

async function addImageLayer(file) {
  const asset = await addPicture(file);
  const image = loaded.get(asset);
  const scale = Math.max(W / image.naturalWidth, H / image.naturalHeight);
  const fits = image.naturalWidth >= W && image.naturalHeight >= H ? scale : Math.min(1, W / image.naturalWidth, H / image.naturalHeight);
  add(make('image', { asset, name: cleanName(file.name?.replace(/\.[^.]*$/, '') ?? ''), w: Math.round(image.naturalWidth * fits), h: Math.round(image.naturalHeight * fits) }));
}

// ---- Settings -----------------------------------------------------------------------------------------------

const FONTS = ['Arial', 'Arial Black', 'Arial Narrow', 'Bahnschrift', 'Calibri', 'Cambria', 'Candara', 'Cascadia Mono', 'Comic Sans MS', 'Consolas', 'Constantia', 'Courier New',
  'DejaVu Sans', 'DejaVu Sans Mono', 'Franklin Gothic Medium', 'Futura', 'Georgia', 'Gill Sans', 'Helvetica Neue', 'Impact', 'Liberation Sans', 'Lucida Console', 'Menlo', 'Monaco',
  'Noto Sans', 'Palatino Linotype', 'Roboto', 'Segoe Print', 'Segoe Script', 'Segoe UI', 'Segoe UI Black', 'Sitka Text', 'Tahoma', 'Times New Roman', 'Trebuchet MS', 'Ubuntu', 'Verdana'];

function installed(name) {
  return ['monospace', 'serif'].some((other) => {
    measurer.font = `40px ${other}`;
    const plain = measurer.measureText('mmMWil10@').width;
    measurer.font = `40px "${name}", ${other}`;
    return measurer.measureText('mmMWil10@').width !== plain;
  });
}
const available = FONTS.filter(installed);

const row = (label, ...kids) => el('div', { className: 'row' }, el('span', { textContent: label }), kids.length === 1 ? kids[0] : el('div', { className: 'inline' }, ...kids));
const heading = (text) => el('h3', { textContent: text });
const note = (text) => el('p', { className: 'note', textContent: text });
const button = (text, onclick, more = {}) => el('button', { textContent: text, onclick, ...more });

/** Reads and writes one value, such as "size" or "fill.a", of the selected layer or the background. */
function binding(path) {
  const keys = path.split('.');
  const last = keys.pop();
  const of = (l) => keys.reduce((it, key) => it[key], l ?? { background: face.background });
  return { get: () => of(layer())[last], set: (value) => edit(path, (l) => { of(l)[last] = value; }) };
}

/** For values that are kept in another form than they are shown in, [shown] and [kept] convert between them. */
function number(label, path, min, max, step = 1, shown = (it) => it, kept = shown) {
  const { get: read, set: write } = binding(path);
  const get = () => shown(read()), set = (value) => write(kept(value));
  const show = Math.round(get() * 100) / 100;
  const box = el('input', { type: 'number', min, max, step, value: show, 'aria-label': label });
  const range = el('input', { type: 'range', min, max, step, value: show, 'aria-label': `${label} slider` });
  const take = (from, to) => () => {
    const value = parseFloat(from.value);
    if (!Number.isFinite(value)) return;
    set(Math.min(max, Math.max(min, value)));
    to.value = value;
  };
  box.addEventListener('input', take(box, range));
  box.addEventListener('change', () => { box.value = Math.round(get() * 100) / 100; });
  range.addEventListener('input', take(range, box));
  return row(label, el('div', { className: 'pair' }, range, box));
}

const transparency = (label = 'Transparent', path = 'opacity') => number(`${label} %`, path, 0, 95, 1, (it) => Math.round(100 - it * 100), (it) => (100 - it) / 100);

const alphaOf = (value) => parseInt(value.slice(7) || 'ff', 16);
const withAlpha = (value, alpha) => value.slice(0, 7) + (alpha >= 255 ? '' : Math.round(alpha).toString(16).padStart(2, '0'));

function color(label, path) {
  const { get, set } = binding(path);
  const pick = el('input', { type: 'color', value: get().slice(0, 7), 'aria-label': label });
  const text = el('input', { value: get(), maxLength: 9, spellcheck: false, 'aria-label': `${label} as hex` });
  // Nothing is behind the background, so it cannot be see-through.
  const alpha = selected === 'background' ? null : el('input', { type: 'range', min: 0, max: 100, value: Math.round(100 - alphaOf(get()) / 2.55), 'aria-label': `${label} transparency` });
  const percent = el('span', { className: 'note' });
  const show = () => {
    if (!alpha) return;
    alpha.value = Math.round(100 - alphaOf(get()) / 2.55);
    percent.textContent = `${alpha.value}% clear`;
  };
  show();
  pick.addEventListener('input', () => { set(withAlpha(pick.value, alphaOf(get()))); text.value = get(); });
  alpha?.addEventListener('input', () => { set(withAlpha(get(), (100 - alpha.value) * 2.55)); text.value = get(); percent.textContent = `${alpha.value}% clear`; });
  text.addEventListener('input', () => {
    const value = `#${text.value.replace('#', '')}`.toLowerCase();
    if (/^#([0-9a-f]{6}|[0-9a-f]{8})$/.test(value)) { set(!alpha ? value.slice(0, 7) : value.length === 9 ? value : withAlpha(value, alphaOf(get()))); pick.value = value.slice(0, 7); show(); }
  });
  text.addEventListener('change', () => { text.value = get(); });
  return el('div', {}, row(label, el('div', { className: 'color' }, pick, text)), alpha ? row('', el('div', { className: 'pair' }, alpha, percent)) : '');
}

/** Choices that change which other settings there are. */
function choice(label, path, options) {
  const { get, set } = binding(path);
  const box = el('select', { 'aria-label': label }, ...Object.entries(options).map(([value, text]) => el('option', { value, textContent: text })));
  box.value = get();
  box.addEventListener('change', () => { set(box.value); showPanel(); showLayers(); });
  return row(label, box);
}

function check(label, path, redraw = false) {
  const { get, set } = binding(path);
  const box = el('input', { type: 'checkbox', checked: get(), 'aria-label': label });
  box.addEventListener('change', () => { set(box.checked); if (redraw) showPanel(); });
  return row(label, box);
}

function words(label, path, lines = 1, placeholder = '') {
  const { get, set } = binding(path);
  const box = el(lines > 1 ? 'textarea' : 'input', { value: get(), maxLength: 300, placeholder, 'aria-label': label });
  if (lines > 1) box.rows = lines;
  box.addEventListener('input', () => { set(box.value); showLayers(); });
  return row(label, box);
}

const section = (title, ...kids) => el('div', { className: 'group-box' }, heading(title), ...kids.filter(Boolean));

const fillSettings = (path) => [
  choice('Fill', `${path}.type`, { solid: 'One colour', linear: 'Gradient' }),
  color('Colour', `${path}.a`),
  ...binding(`${path}.type`).get() === 'linear' ? [color('Second', `${path}.b`), number('Direction', `${path}.angle`, 0, 360, 5)] : [],
];

function fontSettings(l) {
  const own = Object.keys(face.fonts);
  const names = [...new Set([...own, ...available, 'sans-serif', 'serif', 'monospace', l.font])];
  const box = el('select', { 'aria-label': 'Font' }, ...names.map((name) => el('option', { value: name, textContent: own.includes(name) ? `${name} (added)` : name })));
  box.value = l.font;
  box.addEventListener('change', () => { edit('font', () => { l.font = box.value; }); });
  const named = () => {
    const name = prompt('Name of a font that is installed on this device:', l.font)?.trim();
    if (!name) return;
    if (!installed(name) && !own.includes(name)) { toast(`"${name}" was not found on this device.`); return; }
    edit('font', () => { l.font = name; });
    showPanel();
  };
  const fromFile = () => pickFile('.ttf,.otf,.woff,.woff2', async (file) => {
    if (file.size > 3 * 1024 * 1024) throw new Error('This font file is larger than 3 MB.');
    const name = cleanName(file.name.replace(/\.[^.]*$/, '').replace(/["\\]/g, '')) || 'Font';
    const type = file.name.split('.').pop().toLowerCase();
    face.fonts[name] = (await asDataUrl(new Blob([file], { type: `font/${type}` })));
    await prepare(face);
    if (!face.fonts[name]) throw new Error('This font could not be opened.');
    edit('font', () => { l.font = name; });
    showPanel();
  });
  return section('Lettering', row('Font', box), row('', button('Other…', named), button('Add font file', fromFile)),
    number('Size', 'size', 4, 200, 0.5), number('Weight', 'weight', 100, 900, 100), number('Width', 'stretch', 0.3, 2.5, 0.05),
    number('Spacing', 'spacing', -40, 60), check('Italic', 'italic'));
}

const effectSettings = (l) => section('Effects',
  number('Outline', 'stroke.w', 0, 12, 0.5), color('Outline', 'stroke.color'),
  check('Shadow, glow', 'shadow.on', true),
  ...l.shadow.on ? [color('Colour', 'shadow.color'), number('Softness', 'shadow.blur', 0, 30), number('Right', 'shadow.x', -20, 20), number('Down', 'shadow.y', -20, 20)] : []);

/** Own pictures instead of letters. */
function stripSettings(l) {
  const count = pictures(l.kind);
  const order = { digits: '0 to 9', words: l.kind === 'ampm' ? 'AM, PM' : 'Sunday to Saturday', battery: 'empty to full' }[LIVE[l.kind].type];
  return section('Own pictures',
    note(`One picture with ${count} equal cells side by side, ${order}.`),
    row('', button(l.asset ? 'Change' : 'Choose picture', () => pickFile('image/*', async (file) => {
      const asset = await addPicture(file);
      edit('asset', () => { l.asset = asset; });
      showPanel();
    })), l.asset ? button('Remove', () => { edit('asset', () => { l.asset = ''; }); showPanel(); }) : null),
    l.asset ? number('Height', 'size', 4, 280) : null, l.asset ? number('Width', 'stretch', 0.3, 2.5, 0.05) : null,
    l.asset && LIVE[l.kind].type === 'digits' ? number('Spacing', 'spacing', -40, 60) : null);
}

function align(where) {
  // Several layers are placed as one block.
  const places = placesOf(together());
  const left = Math.min(...places.map((it) => it.x)), top = Math.min(...places.map((it) => it.y));
  const w = Math.max(...places.map((it) => it.x + sizeOf(it.l).w)) - left, h = Math.max(...places.map((it) => it.y + sizeOf(it.l).h)) - top;
  remember();
  const [dx, dy] = { left: [-left, 0], centre: [(W - w) / 2 - left, 0], right: [W - w - left, 0], top: [0, -top], middle: [0, (H - h) / 2 - top], bottom: [0, H - h - top] }[where];
  moveTogether(places, dx, dy);
  changed();
  showPanel();
}

function layerSettings(l) {
  const type = isLive(l) ? LIVE[l.kind].type : l.kind;
  const name = el('input', { value: l.name, placeholder: titleOf({ ...l, name: '' }), maxLength: 40, 'aria-label': 'Layer name' });
  name.addEventListener('input', () => { edit('name', () => { l.name = name.value; }); showLayers(); });
  const out = [
    extra.size ? note(`${extra.size + 1} layers selected. They move and are deleted together. The other settings are for ${titleOf(l)}.`) : null,
    el('div', { className: 'inline' },
      ...isLive(l) ? [] : [button('Forward', () => reorder(1)), button('Back', () => reorder(-1)), button('Duplicate', duplicate)],
      button('Delete', remove, { className: 'danger' })),
    row('Name', name),
    section('Place', el('div', { className: 'two' }, coordinate('X', 'x'), coordinate('Y', 'y')),
      el('div', { className: 'inline' }, ...['left', 'centre', 'right', 'top', 'middle', 'bottom'].map((it) => button(it[0].toUpperCase() + it.slice(1), () => align(it)))),
      'rot' in l ? number('Turn', 'rot', -180, 180) : null),
  ];
  const strip = isLive(l) && type !== 'mark' ? stripSettings(l) : null;
  if (l.asset && isLive(l)) {
    if (type === 'digits') out.push(section('Digits', check('Stacked', 'stack')));
    out.push(strip, section('Look', transparency()));
    return out;
  }
  if (type === 'text') out.push(section('Text', words('Text', 'text', 3), choice('Align', 'align', { left: 'Left', center: 'Centre', right: 'Right' }), number('Line height', 'line', 0.6, 2.5, 0.05)));
  if (type === 'mark') out.push(section('Text', words('Shows', 'text')));
  if (type === 'words') out.push(section('Words', words('Words', 'words', l.kind === 'weekday' ? 3 : 1), note(l.kind === 'weekday' ? 'Sunday to Saturday, separated by commas.' : 'Two words, separated by a comma.')));
  if (type === 'digits') out.push(section('Digits', check('Stacked', 'stack')));
  if (type === 'battery') {
    const looks = { icon: 'Battery', bar: 'Bar', segments: 'Segments', dots: 'Dots', ring: 'Ring', words: 'Words' };
    out.push(section('Battery', choice('Style', 'look', looks),
      ...l.look === 'words' ? [words('Words', 'words', 3), note('Five texts from empty to full, separated by commas.')]
        : [number('Width', 'w', 4, 240), number('Height', 'h', 2, 240),
          ...['bar', 'segments'].includes(l.look) ? [number('Rounding', 'radius', 0, 60)] : [], ...l.look !== 'icon' ? [color('Empty part', 'track')] : []],
      check('Colour when low', 'lowOn', true), l.lowOn ? color('Low', 'low') : null,
      note('The watch reports the charge in five steps, not as a percentage.')));
  }
  if (type === 'image') {
    out.push(section('See-through and dark', transparency(), number('Darkness %', 'dark', 0, 100)),
    section('Picture', number('Width', 'w', 1, 600), number('Height', 'h', 1, 600), number('Rounding', 'radius', 0, 140),
      row('', button('Fill screen', () => {
        const image = loaded.get(l.asset);
        if (!image) return;
        const scale = Math.max(W / image.naturalWidth, H / image.naturalHeight);
        edit('fillScreen', () => { l.w = Math.round(image.naturalWidth * scale); l.h = Math.round(image.naturalHeight * scale); l.x = Math.round((W - l.w) / 2); l.y = Math.round((H - l.h) / 2); l.rot = 0; });
        showPanel();
      }), button('Replace', () => pickFile('image/*', async (file) => {
        const asset = await addPicture(file);
        const image = loaded.get(asset);
        edit('asset', () => { l.asset = asset; l.h = Math.max(1, Math.round(l.w * image.naturalHeight / image.naturalWidth)); });
        showPanel();
      }))),
      check('Mirror', 'flipX'), check('Upside down', 'flipY')),
    section('Colours', number('Brightness', 'bright', 0, 200), number('Contrast', 'contrast', 0, 200), number('Saturation', 'saturate', 0, 200), number('Hue', 'hue', 0, 360), number('Blur', 'blur', 0, 20, 0.5)));
  }
  if (type === 'shape') {
    out.push(section('Shape', choice('Shape', 'shape', SHAPES), number('Width', 'w', 1, 300), number('Height', 'h', 1, 300),
      l.shape === 'icon' ? choice('Icon', 'icon', Object.fromEntries(Object.keys(ICONS).map((it) => [it, capital(it)]))) : null,
      l.shape === 'icon' ? number('Line', 'thick', 0.5, 6, 0.25) : null, l.shape === 'icon' ? check('Filled', 'filled') : null,
      l.shape === 'rect' ? number('Rounding', 'radius', 0, 140) : null,
      l.shape === 'star' ? number('Points', 'count', 3, 24) : null, l.shape === 'star' ? number('Depth', 'inner', 0.1, 1, 0.05) : null,
      l.shape === 'ring' ? number('Start', 'start', 0, 360) : null, l.shape === 'ring' ? number('Length', 'sweep', 1, 360) : null,
      l.shape === 'ticks' ? number('Marks', 'count', 2, 120) : null, l.shape === 'ticks' ? number('Length', 'len', 1, 60) : null,
      ['ring', 'ticks'].includes(l.shape) ? number('Thickness', 'thick', 0.5, 60, 0.5) : null));
  }
  if ('size' in l && (type !== 'battery' || l.look === 'words')) out.push(fontSettings(l));
  if (type !== 'image') out.push(section('Look', ...fillSettings('fill'), transparency('Whole layer')));
  if ('stroke' in l) out.push(effectSettings(l));
  if (strip) out.push(strip);
  return out;
}

function coordinate(label, key) {
  const { get, set } = binding(key);
  const box = el('input', { type: 'number', value: Math.round(get()), 'aria-label': label });
  box.addEventListener('input', () => { if (box.value !== '' && Number.isFinite(+box.value)) set(Math.max(-2000, Math.min(2000, Math.round(+box.value)))); });
  box.addEventListener('change', () => { box.value = Math.round(get()); });
  return el('label', { className: 'inline', style: 'flex-wrap:nowrap' }, label, box);
}

function gridSettings() {
  const tick = (label, key) => {
    const box = el('input', { type: 'checkbox', checked: view[key], 'aria-label': label });
    box.addEventListener('change', () => { setView({ [key]: box.checked }); if (key === 'grid') showPanel(); });
    return row(label, box);
  };
  const range = (label, key, min, max) => {
    const box = el('input', { type: 'range', min, max, value: view[key], 'aria-label': label }), text = el('span', { textContent: view[key] });
    box.addEventListener('input', () => { setView({ [key]: +box.value }); text.textContent = box.value; });
    return row(label, el('div', { className: 'pair' }, box, text));
  };
  return [heading('View'), tick('Gridlines', 'grid'), ...view.grid ? [range('Pixels apart', 'step', 4, 60), range('Strength', 'strength', 5, 100), tick('Snap to grid', 'snap')] : [],
    tick('Show pixels', 'pixels'), note('The grid is only for you. It is never part of the face.')];
}

function testValues() {
  const two = (n) => String(n).padStart(2, '0');
  const input = (label, props, take) => {
    const box = el('input', { 'aria-label': label, ...props });
    box.addEventListener('input', () => { take(box); changed(); });
    return row(label, box);
  };
  const limited = (box, low, high) => Math.min(high, Math.max(low, Math.round(+box.value) || 0));
  return [
    ...gridSettings(),
    heading('Test values'),
    note('These only change the preview. The watch shows its own values.'),
    input('Time', { type: 'time', value: `${two(now.hour)}:${two(now.minute)}` }, (box) => { if (box.value) [now.hour, now.minute] = box.value.split(':').map(Number); }),
    input('12-hour', { type: 'checkbox', checked: now.h12 }, (box) => { now.h12 = box.checked; }),
    input('Date', { type: 'date', value: `${clock.getFullYear()}-${two(now.month)}-${two(now.day)}` }, (box) => {
      if (!box.value) return;
      const date = new Date(`${box.value}T12:00`);
      Object.assign(now, { day: date.getDate(), month: date.getMonth() + 1, weekday: date.getDay() });
    }),
    input('Steps', { type: 'number', min: 0, max: 99999, value: now.steps }, (box) => { now.steps = limited(box, 0, 99999); }),
    input('Heart rate', { type: 'number', min: 0, max: 255, value: now.bpm }, (box) => { now.bpm = limited(box, 0, 999); }),
    input('Battery', { type: 'range', min: 1, max: 5, value: now.battery }, (box) => { now.battery = limited(box, 1, 5); }),

  ];
}

function showPanel() {
  $('tab-props').setAttribute('aria-selected', String(tab === 'props'));
  $('tab-sim').setAttribute('aria-selected', String(tab === 'sim'));
  const l = layer();
  const content = tab === 'sim' ? testValues()
    : l ? layerSettings(l)
    : selected === 'background' ? [heading('Background'), ...fillSettings('background'), row('', button('Add images', pickImages))]
    : [note('Pick something on the watch or in the list to change it. Hold Shift to pick several and move them together.'), note('Arrow keys move it by one pixel, with Shift by ten. Hold Alt while dragging to stop it from lining up.')];
  $('panel').replaceChildren(...content.filter(Boolean));
}

// ---- Dialogs, opening and saving ---------------------------------------------------------------------------------

function dialog(...content) {
  $('dialog').replaceChildren(...content, el('div', { className: 'end' }, button('Close', () => $('dialog').close())));
  if (!$('dialog').open) $('dialog').showModal();
}

function addDialog() {
  const choose = (label, action) => button(label, () => { $('dialog').close(); action(); });
  const used = new Set(face.layers.map((l) => l.kind));
  const free = Object.keys(LIVE).filter((kind) => !used.has(kind));
  const sized = (kind) => ['hours', 'colon', 'minutes'].includes(kind) ? { size: 56 } : {};
  const shapes = {
    ...Object.fromEntries(Object.entries(SHAPES).filter(([shape]) => shape !== 'icon').map(([shape, label]) => [label, { shape, ...{ ring: { w: 200, h: 200 }, ticks: { w: 220, h: 220, count: 60, thick: 2 }, steps: { w: 24, h: 24 }, heart: { w: 24, h: 24 }, bolt: { w: 24, h: 24 } }[shape] }])),
    Line: { shape: 'rect', w: 160, h: 2, name: 'Line' },
  };
  dialog(el('h2', { textContent: 'Add to the face' }),
    heading('Filled in by the watch, each once'),
    el('div', { className: 'choices' }, ...free.map((kind) => choose(LIVE[kind].label, () => add(make(kind, sized(kind)))))),
    free.length ? '' : note('All of them are on the face already.'),
    heading('Artwork, as often as you like'),
    el('div', { className: 'choices' }, choose('Text', () => add(make('text'))), choose('Images', pickImages), choose('Icon or emoji', iconDialog),
      ...Object.entries(shapes).map(([label, it]) => choose(label, () => add(make('shape', it))))),
    note('The watch has no seconds, year, battery percentage, weather or moving pictures for own faces.'));
}

/** Replaces the open face. Undo brings the old one back. */
function openFace(next) {
  remember();
  face = next;
  selected = null;
  extra.clear();
  everythingChanged();
}

async function newDialog() {
  const cards = [];
  for (const [label, build] of Object.entries(TEMPLATES)) {
    const example = await build();
    cards.push(el('button', { onclick: () => { $('dialog').close(); openFace(copy(example)); } }, render(example, now), label));
  }
  dialog(el('h2', { textContent: 'New face' }), el('div', { className: 'choices' }, ...cards), note('This replaces the face you have open. Export it first if you want to keep it.'));
}

async function openFile(file) {
  const { face: next, converted } = await readFace(file);
  openFace(next);
  toast(converted ? 'Opened. This face was made in the app, so its fonts may look a little different here.' : `Opened "${next.name}".`);
}

async function exportFace() {
  size = pack(face, now);
  const problem = showStatus();
  if (problem) throw new Error(problem);
  if (!size.parts.length) throw new Error('Add at least one live value first, such as the hours.');
  const url = URL.createObjectURL(await writeFace(face, now));
  el('a', { href: url, download: `${(cleanName(face.name) || 'Face').replace(/[\\/:*?"<>|]/g, '_')}.openbeat` }).click();
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
  toast('Exported. In OpenBeat 0.9 or newer, open Faces, then Import.');
}

/** The open face is kept in this browser, so that closing the page loses nothing. */
const store = (mode, action) => new Promise((done, fail) => {
  const opening = indexedDB.open('openbeat-editor', 1);
  opening.onupgradeneeded = () => opening.result.createObjectStore('faces');
  opening.onerror = () => fail(opening.error);
  opening.onsuccess = () => {
    const request = action(opening.result.transaction('faces', mode).objectStore('faces'));
    request.onsuccess = () => { done(request.result); opening.result.close(); };
    request.onerror = () => { fail(request.error); opening.result.close(); };
  };
});

let warned = false;
async function save() {
  clearTimeout(saving);
  saving = 0;
  try { await store('readwrite', (faces) => faces.put(trimmed(face), 'open')); } catch {
    if (!warned) toast('This browser does not let the page save. Export your face before you leave.');
    warned = true;
  }
}

// ---- Start -----------------------------------------------------------------------------------------------------------

$('name').addEventListener('input', () => { remember('name'); face.name = $('name').value; changed(); });
$('undo').addEventListener('click', () => travel(undo, redo));
$('redo').addEventListener('click', () => travel(redo, undo));
$('new').addEventListener('click', () => attempt(newDialog));
$('open').addEventListener('click', () => pickFile('.openbeat', openFile));
$('export').addEventListener('click', () => attempt(exportFace));
$('add').addEventListener('click', addDialog);
$('add-image').addEventListener('click', pickImages);
$('add-icon').addEventListener('click', iconDialog);
$('add-text').addEventListener('click', () => add(make('text')));
$('grid-toggle').addEventListener('click', () => { setView({ grid: !view.grid }); if (tab === 'sim') showPanel(); });
$('grid-toggle').addEventListener('pointerdown', (e) => e.stopPropagation());
$('tab-props').addEventListener('click', () => { tab = 'props'; showPanel(); });
$('tab-sim').addEventListener('click', () => { tab = 'sim'; showPanel(); });
$('stage').addEventListener('pointerdown', startMove);
window.addEventListener('pointermove', move);
window.addEventListener('pointerup', drop);
window.addEventListener('pointercancel', drop);
window.addEventListener('pagehide', () => { if (saving) save(); });
new ResizeObserver(resize).observe($('stage'));

window.addEventListener('dragover', (e) => { e.preventDefault(); document.body.classList.add('drop'); });
window.addEventListener('dragleave', (e) => { if (!e.relatedTarget) document.body.classList.remove('drop'); });
window.addEventListener('drop', (e) => {
  e.preventDefault();
  document.body.classList.remove('drop');
  const files = [...e.dataTransfer.files];
  const saved = files.find((file) => file.name.toLowerCase().endsWith('.openbeat'));
  if (saved) attempt(() => openFile(saved)); else if (files.length) attempt(() => addImages(files));
});

window.addEventListener('paste', (e) => {
  const files = [...e.clipboardData.files].filter((file) => file.type.startsWith('image/'));
  if (!files.length || $('dialog').open) return;
  e.preventDefault();
  attempt(() => addImages(files));
});

window.addEventListener('keydown', (e) => {
  if ($('dialog').open) return;
  const typing = /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName) && !/^(range|checkbox|color)$/.test(e.target.type);
  const key = e.key.toLowerCase();
  if (e.ctrlKey || e.metaKey) {
    if (key === 's') { e.preventDefault(); attempt(exportFace); return; }
    if (key === 'o') { e.preventDefault(); $('open').click(); return; }
    if (typing) return;
    if (key === 'z') { e.preventDefault(); if (e.shiftKey) travel(redo, undo); else travel(undo, redo); }
    if (key === 'y') { e.preventDefault(); travel(redo, undo); }
    if (key === 'd') { e.preventDefault(); duplicate(); }
    return;
  }
  if (key === 'g' && !typing && !e.altKey) { $('grid-toggle').click(); return; }
  const l = layer();
  if (typing || !l) return;
  if (key === 'delete' || key === 'backspace') { e.preventDefault(); remove(); return; }
  if (key === 'escape') { select(null); return; }
  const by = { arrowleft: [-1, 0], arrowright: [1, 0], arrowup: [0, -1], arrowdown: [0, 1] }[key];
  if (!by || l.locked || e.target.type === 'range') return;
  e.preventDefault();
  remember(`nudge${selected}`);
  moveTogether(placesOf(together().filter((it) => !it.locked)), by[0] * (e.shiftKey ? 10 : 1), by[1] * (e.shiftKey ? 10 : 1));
  changed();
  showPanel();
});

(async () => {
  let saved = null;
  try { saved = checkedFace(await store('readonly', (faces) => faces.get('open'))); await prepare(saved); } catch { saved = null; }
  face = saved ?? await TEMPLATES.Classic();
  everythingChanged();
  setView({});
  resize();
})();
