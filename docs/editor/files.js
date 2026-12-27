// The design of a face, starting points for new ones, and reading and writing .openbeat files.
'use strict';

const MAX_LAYERS = 100;
const MAX_ASSETS = 6 * 1024 * 1024;

// ---- Layers ---------------------------------------------------------------------------------------

const solid = (a) => ({ type: 'solid', a, b: '#d8ff00', angle: 180 });
const everything = () => ({ id: '', kind: '', name: '', x: 0, y: 0, visible: true, locked: false, opacity: 1 });
const effects = () => ({ fill: solid('#ffffff'), stroke: { w: 0, color: '#1c1b1f' }, shadow: { on: false, x: 0, y: 0, blur: 6, color: '#d8ff00' } });
const lettering = () => ({ font: 'Arial', size: 20, weight: 700, italic: false, stretch: 1, spacing: 0 });

/** A complete layer with the usual values. Everything a layer can have is listed here. */
function usual(kind) {
  if (kind === 'text') return { ...everything(), ...effects(), ...lettering(), kind, text: 'Text', align: 'center', line: 1.2, rot: 0 };
  if (kind === 'image') {
    return { ...everything(), kind, asset: '', w: 100, h: 100, rot: 0, radius: 0, bright: 100, dark: 0, contrast: 100, saturate: 100, hue: 0, blur: 0, flipX: false, flipY: false };
  }
  if (kind === 'shape') {
    return { ...everything(), ...effects(), kind, shape: 'rect', w: 80, h: 80, rot: 0, radius: 0, count: 5, inner: 0.45, start: 0, sweep: 270, thick: 6, len: 10, icon: 'clock', filled: false };
  }
  const layer = { ...everything(), ...effects(), ...lettering(), kind, stack: false, asset: '' };
  const { type, words, mark } = LIVE[kind];
  if (words) layer.words = words;
  if (type === 'mark') layer.text = mark;
  if (type === 'battery') Object.assign(layer, { look: 'icon', w: 36, h: 18, radius: 4, track: '#3a3a42', lowOn: true, low: '#ff4d4d' });
  return layer;
}

let ids = 0;
const newId = () => `l${Date.now().toString(36)}${(ids++).toString(36)}`;

function make(kind, changes = {}) {
  const layer = usual(kind);
  for (const [key, value] of Object.entries(changes)) {
    layer[key] = value && typeof value === 'object' ? { ...layer[key], ...value } : value;
  }
  layer.id = newId();
  return layer;
}

const blank = (name = 'My face') => ({ name, background: solid('#000000'), layers: [], assets: {}, fonts: {} });

/** Copies a face. Pictures and fonts never change, so they are shared. */
const copy = (face) => ({ ...face, background: { ...face.background }, layers: structuredClone(face.layers), assets: { ...face.assets }, fonts: { ...face.fonts } });

// A file may come from anywhere, so every value is checked against what it should be.
const RANGES = {
  x: [-2000, 2000], y: [-2000, 2000], w: [1, 2000], h: [1, 2000], size: [4, 400], weight: [100, 900], stretch: [0.2, 4], spacing: [-60, 100],
  line: [0.5, 4], rot: [-360, 360], opacity: [0, 1], radius: [0, 1000], bright: [0, 300], dark: [0, 100], contrast: [0, 300], saturate: [0, 300], hue: [0, 360],
  blur: [0, 60], count: [2, 120], inner: [0.05, 1], start: [0, 360], sweep: [1, 360], thick: [0.5, 140], len: [1, 140], angle: [0, 360],
};
const OPTIONS = {
  type: ['solid', 'linear'], align: ['left', 'center', 'right'], look: ['icon', 'bar', 'segments', 'dots', 'ring', 'words'],
  shape: ['rect', 'ellipse', 'triangle', 'star', 'ring', 'ticks', 'heart', 'steps', 'bolt', 'icon'],
  icon: Object.keys(ICONS),
};

function checked(pattern, given) {
  const out = {};
  for (const [key, normal] of Object.entries(pattern)) {
    const value = given?.[key];
    if (normal && typeof normal === 'object') out[key] = checked(normal, value);
    else if (typeof value !== typeof normal) out[key] = normal;
    else if (typeof value === 'number') {
      let [low, high] = RANGES[key] || [-2000, 2000];
      if (key === 'w' && 'color' in pattern) [low, high] = [0, 30];
      out[key] = Number.isFinite(value) ? Math.min(high, Math.max(low, value)) : normal;
    } else if (typeof value === 'string') {
      const colour = normal.startsWith('#');
      if (colour ? !/^#([0-9a-f]{6}|[0-9a-f]{8})$/i.test(value) : OPTIONS[key] && !OPTIONS[key].includes(value)) out[key] = normal;
      else out[key] = value.slice(0, 500);
    } else out[key] = value;
  }
  return out;
}

function checkedFace(raw) {
  if (!raw || typeof raw !== 'object' || !Array.isArray(raw.layers)) throw new Error('This file is damaged.');
  const face = blank(cleanName(String(raw.name ?? '')) || 'Face');
  face.background = checked(face.background, raw.background);
  for (const [id, data] of Object.entries(raw.assets ?? {})) {
    if (typeof data === 'string' && /^data:image\/(png|jpeg|webp);base64,[a-z0-9+/=]+$/i.test(data)) face.assets[id] = data;
  }
  for (const [name, data] of Object.entries(raw.fonts ?? {})) {
    if (typeof data === 'string' && /^data:font\/[a-z0-9]+;base64,[a-z0-9+/=]+$/i.test(data)) face.fonts[name.slice(0, 80)] = data;
  }
  const seen = new Set();
  for (const given of raw.layers.slice(0, MAX_LAYERS)) {
    const kind = given?.kind;
    if (!['text', 'image', 'shape'].includes(kind) && (!Object.hasOwn(LIVE, kind) || seen.has(kind))) continue;
    seen.add(kind);
    face.layers.push({ ...checked(usual(kind), given), kind, id: newId() });
  }
  return face;
}

const cleanName = (name) => name.replace(/[\u0000-\u001f\u007f-\u009f]/g, '').trim().slice(0, 40).trim();

// ---- Pictures and fonts -----------------------------------------------------------------------------

const asDataUrl = (blob) => new Promise((done, fail) => {
  const reader = new FileReader();
  reader.onload = () => done(reader.result);
  reader.onerror = () => fail(new Error('The file could not be read.'));
  reader.readAsDataURL(blob);
});

function asImage(url) {
  return new Promise((done, fail) => {
    const image = new Image();
    image.onload = () => done(image);
    image.onerror = () => fail(new Error('This picture could not be opened.'));
    image.src = url;
  });
}

/** Redrawn at a sensible size, which also removes the place and camera that photos carry. */
async function importPicture(file, limit = 720) {
  const url = URL.createObjectURL(file);
  try {
    const image = await asImage(url);
    const width = image.naturalWidth || 480, height = image.naturalHeight || 480;
    const scale = Math.min(1, limit / Math.min(width, height), 4000 / Math.max(width, height));
    const c = canvas(width * scale, height * scale);
    c.imageSmoothingQuality = 'high';
    c.drawImage(image, 0, 0, c.canvas.width, c.canvas.height);
    const png = c.canvas.toDataURL('image/png');
    if (png.length < 1_500_000) return png;
    const { data } = c.getImageData(0, 0, c.canvas.width, c.canvas.height);
    for (let i = 3; i < data.length; i += 4) if (data[i] < 255) return png;
    return c.canvas.toDataURL('image/jpeg', 0.92);
  } finally {
    URL.revokeObjectURL(url);
  }
}

const addedFonts = new Map();

/** Makes the pictures and fonts of a face ready to draw with. */
async function prepare(face) {
  await Promise.all(Object.entries(face.assets).map(async ([id, url]) => {
    if (loaded.has(id) && loaded.get(id).src === url) return;
    try { loaded.set(id, await asImage(url)); } catch { delete face.assets[id]; }
  }));
  for (const [name, url] of Object.entries(face.fonts)) {
    if (addedFonts.get(name) === url) continue;
    try {
      const font = new FontFace(name, Uint8Array.from(atob(url.split(',')[1]), (ch) => ch.charCodeAt(0)), { weight: '100 900' });
      document.fonts.add(await font.load());
      addedFonts.set(name, url);
    } catch { delete face.fonts[name]; }
  }
  made.clear();
  fontsVersion++;
}

/** Leaves out pictures and fonts that no layer uses any more. */
function trimmed(face) {
  const used = new Set(face.layers.flatMap((l) => [l.asset, l.font]));
  const keep = (all) => Object.fromEntries(Object.entries(all).filter(([key]) => used.has(key)));
  return { ...face, assets: keep(face.assets), fonts: keep(face.fonts) };
}

// ---- Zip ----------------------------------------------------------------------------------------------

const CRC = Uint32Array.from({ length: 256 }, (_, n) => {
  for (let k = 0; k < 8; k++) n = n & 1 ? n >>> 1 ^ 0xedb88320 : n >>> 1;
  return n;
});
const crc32 = (bytes) => {
  let c = ~0;
  for (const b of bytes) c = CRC[(c ^ b) & 255] ^ c >>> 8;
  return ~c >>> 0;
};

/** Not compressed: nearly everything in here is a picture that already is. */
function zip(entries) {
  const files = [], list = [];
  let at = 0;
  for (const [name, data] of entries) {
    const title = new TextEncoder().encode(name);
    const common = new DataView(new ArrayBuffer(26));
    common.setUint16(0, 20, true);
    common.setUint16(8, 0x21, true); // 1 January 1980, so the time of making is not in the file.
    common.setUint32(10, crc32(data), true);
    common.setUint32(14, data.length, true);
    common.setUint32(18, data.length, true);
    common.setUint16(22, title.length, true);
    const head = new Uint8Array(4 + 26);
    head.set([0x50, 0x4b, 3, 4]);
    head.set(new Uint8Array(common.buffer), 4);
    files.push(head, title, data);
    const entry = new Uint8Array(46);
    entry.set([0x50, 0x4b, 1, 2, 20, 0]);
    entry.set(new Uint8Array(common.buffer), 6);
    new DataView(entry.buffer).setUint32(42, at, true);
    list.push(entry, title);
    at += head.length + title.length + data.length;
  }
  const size = list.reduce((sum, it) => sum + it.length, 0);
  const end = new DataView(new ArrayBuffer(22));
  end.setUint32(0, 0x06054b50, true);
  end.setUint16(8, entries.length, true);
  end.setUint16(10, entries.length, true);
  end.setUint32(12, size, true);
  end.setUint32(16, at, true);
  return new Blob([...files, ...list, end.buffer]);
}

async function inflate(bytes, limit) {
  const reader = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate-raw')).getReader();
  const chunks = [];
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.length;
    if (size > limit) { reader.cancel(); throw new Error('This file is too large.'); }
    chunks.push(value);
  }
  const out = new Uint8Array(size);
  let at = 0;
  for (const chunk of chunks) { out.set(chunk, at); at += chunk.length; }
  return out;
}

async function unzip(buffer) {
  const view = new DataView(buffer), bytes = new Uint8Array(buffer);
  let end = bytes.length - 22;
  while (end >= 0 && end > bytes.length - 66000 && view.getUint32(end, true) !== 0x06054b50) end--;
  if (end < 0 || view.getUint32(end, true) !== 0x06054b50) throw new Error('This is not an OpenBeat face.');
  const found = new Map();
  let at = view.getUint32(end + 16, true);
  for (let n = Math.min(16, view.getUint16(end + 10, true)); n > 0; n--) {
    const method = view.getUint16(at + 10, true), size = view.getUint32(at + 20, true);
    const nameLength = view.getUint16(at + 28, true), start = view.getUint32(at + 42, true);
    const name = new TextDecoder().decode(bytes.subarray(at + 46, at + 46 + nameLength));
    const from = start + 30 + view.getUint16(start + 26, true) + view.getUint16(start + 28, true);
    const data = bytes.subarray(from, from + size);
    found.set(name, () => method === 8 ? inflate(data, 32 * 1024 * 1024) : Promise.resolve(data));
    at += 46 + nameLength + view.getUint16(at + 30, true) + view.getUint16(at + 32, true);
  }
  return found;
}

// ---- Settings, in the format of java.util.Properties -------------------------------------------------------

const writeSettings = (values) =>
  Object.entries(values).map(([key, value]) => `${key}=${String(value).replace(/\\/g, '\\\\')}\n`).join('');

function readSettings(text) {
  const values = {};
  for (const line of text.replace(/\r\n?/g, '\n').split('\n')) {
    const at = line.trimStart();
    if (!at || at[0] === '#' || at[0] === '!') continue;
    const match = /^((?:\\.|[^\\=:\s])+)\s*[=:]?\s*(.*)$/.exec(at);
    if (!match) continue;
    const plain = (part) => part.replace(/\\(u[0-9a-f]{4}|.)/gi, (_, it) =>
      it.length === 5 ? String.fromCharCode(parseInt(it.slice(1), 16)) : { t: '\t', n: '\n', r: '\r', f: '\f' }[it] ?? it);
    values[plain(match[1])] = plain(match[2]);
  }
  return values;
}

// ---- .openbeat files -------------------------------------------------------------------------------------------

const asPng = (c) => new Promise((done, fail) => c.toBlob(async (blob) => blob ? done(new Uint8Array(await blob.arrayBuffer())) : fail(new Error('The picture could not be made.')), 'image/png'));

async function writeFace(face, now) {
  const packed = pack(face, now);
  const settings = writeSettings({
    format: 2, name: cleanName(face.name) || 'Face', theme: 'CUSTOM', width: W, height: H,
    parts: packed.parts.map((p) => [p.el, p.x, p.y, p.w, p.h, p.row].join(',')).join(';'),
  });
  const design = JSON.stringify(trimmed(face));
  if (design.length > MAX_ASSETS * 1.5) throw new Error('The pictures and fonts in this face are too large together. Remove one or use smaller files.');
  const text = new TextEncoder();
  return zip([
    ['face.properties', text.encode(settings)],
    ['photo', await asPng(packed.background)],
    ['parts', await asPng(packed.sheet)],
    ['design.json', text.encode(design)],
  ]);
}

/** Returns the face, and whether it had to be converted from one made in the app. */
async function readFace(blob) {
  if (blob.size > 40 * 1024 * 1024) throw new Error('This file is too large.');
  let entries, values;
  const text = new TextDecoder();
  try {
    entries = await unzip(await blob.arrayBuffer());
    values = readSettings(text.decode(await entries.get('face.properties')()));
  } catch {
    throw new Error('This is not an OpenBeat face.');
  }
  if (+values.format > 2) throw new Error('This face needs a newer version of the editor.');
  if (values.theme === 'CUSTOM') {
    if (!entries.has('design.json')) throw new Error('This face has no editable design in it.');
    let raw;
    try { raw = JSON.parse(text.decode(await entries.get('design.json')())); } catch { throw new Error('This file is damaged.'); }
    const face = checkedFace(raw);
    // It may have been renamed in the app.
    face.name = cleanName(values.name ?? '') || face.name;
    await prepare(face);
    return { face, converted: false };
  }
  let photo = null;
  if (entries.has('photo')) photo = await importPicture(new Blob([await entries.get('photo')()]));
  return { face: await convert(values, photo), converted: true };
}

// ---- Arranging layers ---------------------------------------------------------------------------------------------

/** The largest font size at which digits fit. */
function fit(font, weight, maxWidth, maxHeight) {
  measurer.font = `${weight} 100px ${family(font)}`;
  const box = [...'0123456789'].map((d) => measurer.measureText(d));
  const width = Math.max(...box.map((b) => b.width)), height = Math.max(...box.map((b) => b.actualBoundingBoxAscent + b.actualBoundingBoxDescent));
  return Math.floor(1000 * Math.min(maxWidth / width, maxHeight / height)) / 10;
}

/** Puts layers next to each other, standing on the same line. Returns the width they take. */
function line(layers, x, baseline, gap = 0) {
  const start = x;
  for (const l of layers) {
    const size = sizeOf(l);
    l.x = Math.round(x);
    l.y = Math.round(baseline - (size.base ?? size.h));
    x += size.w + gap;
  }
  return x - gap - start;
}
const centred = (layers, baseline, gap = 0) => line(layers, (W - line(layers, 0, baseline, gap)) / 2, baseline, gap);

/** Opens a face made in the app: same places, colours and photo, with the closest fonts of this computer. */
async function convert(values, photo) {
  const color = (key, other) => /^[0-9a-f]{8}$/i.test(values[key] ?? '') ? `#${values[key].slice(2).toLowerCase()}` : other;
  const number = (key, low, high, other) => Number.isFinite(parseFloat(values[key])) ? Math.min(high, Math.max(low, parseFloat(values[key]))) : other;
  const face = blank(cleanName(values.name ?? '') || 'Face');
  face.background = solid(color('background', '#000000'));
  if (photo) {
    face.assets.photo = photo;
    const image = await asImage(photo);
    const scale = Math.max(W / image.naturalWidth, H / image.naturalHeight) * number('zoom', 1, 5, 1);
    const w = image.naturalWidth * scale, h = image.naturalHeight * scale;
    face.layers.push(make('image', { name: 'Photo', asset: 'photo', w, h, x: (W - w) * number('cropX', 0, 1, 0.5), y: (H - h) * number('cropY', 0, 1, 0.5) }));
  }
  await prepare(face);

  const ink = color('color', '#ffffff');
  const all = ['WEEKDAY', 'DATE', 'AM_PM', 'STEPS', 'HEART', 'BATTERY'];
  const extras = 'extras' in values ? all.filter((it) => values.extras.split(',').includes(it)) : all;
  const placed = Object.fromEntries((values.placed ?? '').split(';').map((it) => it.split(',')).filter((it) => it.length === 3 && it.slice(1).every((n) => /^-?\d{1,5}$/.test(n))).map(([item, x, y]) => [item, [+x, +y]]));
  const terminal = values.theme === 'TERMINAL';
  const groups = terminal ? terminalGroups(values, ink, color('promptColor', ink), extras) : standardGroups(values, ink, extras);
  const rows = (terminal
    ? [['PROMPT'], ['CLOCK', 'AM_PM'], ['WEEKDAY', 'DATE'], ['BATTERY'], ['STEPS'], ['HEART'], ['CURSOR']]
    : [['WEEKDAY', 'DATE', 'AM_PM'], ['CLOCK'], ['STEPS', 'HEART', 'BATTERY']]).map((row) => row.filter((it) => groups[it])).filter((row) => row.length);
  const tall = (row) => Math.max(...row.map((it) => groups[it].h));
  const between = terminal ? 10 : 14;
  const space = (row) => terminal || ['WEEKDAY', 'DATE', 'AM_PM'].includes(row[0]) ? 10 : 16;
  const wide = (row) => row.reduce((sum, it) => sum + groups[it].w, 0) + space(row) * (row.length - 1);
  const left = (W - Math.max(...rows.map(wide))) / 2;
  const total = rows.reduce((sum, row) => sum + tall(row) + between, -between);
  let y = { TOP: 31, BOTTOM: H - 31 - total }[values.position] ?? (H - total) / 2;
  for (const row of rows) {
    let x = terminal ? left : (W - wide(row)) / 2;
    for (const item of row) {
      const group = groups[item];
      const [px, py] = placed[item] ?? [x, y];
      line(group.layers, px, py + group.base, group.gap);
      x += group.w + space(row);
    }
    y += tall(row) + between;
  }
  face.layers.push(...Object.values(groups).flatMap((it) => it.layers));
  return face;
}

function group(layers, gap = 0) {
  const sizes = layers.map(sizeOf);
  const base = Math.max(...sizes.map((it) => it.base ?? it.h));
  return { layers, gap, base, h: Math.max(...sizes.map((it) => base - (it.base ?? it.h) + it.h)), w: line(layers, 0, 0, gap) };
}

function standardGroups(values, ink, extras) {
  const [font, weight, stretch] = {
    CLEAN: ['Arial', 600, 1], THIN: ['Segoe UI', 300, 1], TALL: ['Arial', 700, 0.8], CLASSIC: ['Times New Roman', 700, 1],
  }[values.style] ?? ['Arial', 900, 1];
  const fill = { a: ink };
  const big = { font, weight, stretch, fill, size: fit(font, weight, 48 / stretch, 65) };
  const small = { font: 'Arial', weight: 600, fill, size: fit('Arial', 600, 11, 13.6) };
  const icon = (shape, name) => make('shape', { shape, name, w: 16, h: 16, fill });
  const day = make('day', small), slash = make('slash', small), month = make('month', small);
  const out = { CLOCK: group([make('hours', big), make('colon', big), make('minutes', big)]) };
  if (extras.includes('WEEKDAY')) out.WEEKDAY = group([make('weekday', small)]);
  if (extras.includes('DATE')) out.DATE = group(dayFirst() ? [day, slash, month] : [month, slash, day]);
  if (extras.includes('AM_PM')) out.AM_PM = group([make('ampm', small)]);
  if (extras.includes('STEPS')) out.STEPS = group([icon('steps', 'Steps icon'), make('steps', small)], 3);
  if (extras.includes('HEART')) out.HEART = group([icon('heart', 'Heart icon'), make('heart', small)], 3);
  if (extras.includes('BATTERY')) out.BATTERY = group([make('battery', { fill, w: 24, h: 12, lowOn: false })]);
  return out;
}

const dayFirst = () => new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'numeric' }).formatToParts(new Date()).find((it) => it.type === 'day' || it.type === 'month').type === 'day';

function terminalGroups(values, ink, promptInk, extras) {
  const font = { font: 'monospace', weight: 700 };
  measurer.font = '700 100px monospace';
  font.size = Math.floor(11 * 10000 / measurer.measureText('0').width) / 100;
  const text = (it, a, name = it) => make('text', { ...font, name, text: it, align: 'left', line: 1, fill: { a } });
  const of = (kind, a, more) => make(kind, { ...font, fill: { a }, ...more });
  // Text layers do not count the spaces at their end, so spaces go in front of what follows.
  const name = (values.prompt ?? '').replace(/[^!-~]/g, '').slice(0, 12) || 'user@watch';
  const prompt = (command) => group([text(name, promptInk), text(':~', ink), text(name.startsWith('root@') ? ' #' : ' $', promptInk), text(` ${command}`, ink)]);
  const label = (it) => text(`[${it}]`.padEnd(7), ink, `${it} label`);
  const day = of('day', '#b8f04a'), slash = of('slash', '#b8f04a'), month = of('month', '#b8f04a');
  const date = dayFirst() ? [day, slash, month] : [month, slash, day];
  const clock = { a: '#ffd54a' }.a;
  const out = { PROMPT: prompt('now'), CLOCK: group([label('TIME'), of('hours', clock), of('colon', clock), of('minutes', clock)]) };
  if (extras.includes('AM_PM')) out.AM_PM = group([of('ampm', clock)]);
  if (extras.includes('WEEKDAY')) out.WEEKDAY = group([label('DATE'), of('weekday', '#b8f04a')]);
  if (extras.includes('DATE')) out.DATE = group(extras.includes('WEEKDAY') ? date : [label('DATE'), ...date]);
  if (extras.includes('BATTERY')) {
    out.BATTERY = group([label('BATT'), of('battery', '#2ee65c', { look: 'words', words: [1, 3, 5, 8, 10].map((n) => `[${'#'.repeat(n).padEnd(10, '.')}]`).join() })]);
  }
  if (extras.includes('STEPS')) out.STEPS = group([label('STEP'), of('steps', '#6cb6ff')]);
  if (extras.includes('HEART')) out.HEART = group([label('BPM'), of('heart', '#ff4d4d')]);
  out.CURSOR = prompt('_');
  // Lines without a label in front are as tall as the others.
  for (const it of Object.values(out)) Object.assign(it, { base: out.PROMPT.base, h: out.PROMPT.h });
  return out;
}

// ---- Starting points ------------------------------------------------------------------------------------------------

const TEMPLATES = {
  Classic: () => convert({ name: 'Classic', extras: 'WEEKDAY,DATE,STEPS,HEART,BATTERY', color: 'FFFFFFFF' }, null),
  Terminal: () => convert({ name: 'Terminal', theme: 'TERMINAL', prompt: 'root@watch', promptColor: 'FFFF2D2D' }, null),
  Stacked: () => {
    const face = blank('Stacked');
    const big = { font: 'Arial', weight: 900, size: fit('Arial', 900, 88, 92) };
    const small = { font: 'Arial', weight: 700, size: 17 };
    const hours = make('hours', { ...big, fill: { a: '#ffffff' } }), minutes = make('minutes', { ...big, fill: { a: '#d8ff00' } });
    centred([hours], 112);
    centred([minutes], 212);
    const weekday = make('weekday', small), day = make('day', small), battery = make('battery', { w: 30, h: 14, fill: { a: '#d8ff00' } });
    centred([weekday, day, battery], 252, 10);
    face.layers = [hours, minutes, weekday, day, battery];
    return face;
  },
  Neon: () => {
    const face = blank('Neon');
    face.background = { type: 'linear', a: '#1a0633', b: '#04101f', angle: 180 };
    const glow = (color) => ({ on: true, blur: 4, color });
    const big = { font: 'Arial', weight: 700, size: 64, fill: { type: 'linear', a: '#ff5fd2', b: '#6ce5ff', angle: 180 }, shadow: glow('#b03cff') };
    const small = { font: 'Arial', weight: 700, size: 16 };
    const clock = [make('hours', big), make('colon', big), make('minutes', big)];
    centred(clock, 142);
    const date = [make('weekday', { ...small, fill: { a: '#ff8fe0' } }), make('day', { ...small, fill: { a: '#ffffff' } })];
    centred(date, 70, 8);
    const steps = make('steps', { ...small, fill: { a: '#6ce5ff' } }), icon = make('shape', { shape: 'steps', name: 'Steps icon', w: 16, h: 16, fill: { a: '#6ce5ff' } });
    centred([icon, steps], 200, 5);
    const battery = make('battery', { look: 'segments', w: 90, h: 6, radius: 3, fill: { a: '#ff5fd2' }, track: '#33224d' });
    centred([battery], 226);
    const under = make('shape', { name: 'Line', w: 150, h: 2, x: 45, y: 164, fill: { a: '#6ce5ff' }, shadow: glow('#6ce5ff') });
    face.layers = [under, icon, ...clock, ...date, steps, battery];
    return face;
  },
  Dashboard: () => {
    const face = blank('Dashboard');
    face.background = solid('#0b0d12');
    const card = (name, x, y, w, h, a) => make('shape', { name, x, y, w, h, radius: 16, fill: { a } });
    const value = { font: 'Arial', weight: 700, size: 22 };
    const top = { font: 'Arial', weight: 600, size: 16 };
    const clock = ['hours', 'colon', 'minutes'].map((kind) => make(kind, { font: 'Arial', weight: 800, size: 60 }));
    centred(clock, 118);
    const date = [make('weekday', { ...top, fill: { a: '#ffc04d' } }), make('day', top), make('slash', top), make('month', top)];
    line(date, 72, 52, 2);
    const steps = make('steps', value), heart = make('heart', value), battery = make('battery', { look: 'bar', w: 196, h: 8, radius: 4 });
    battery.fill = { ...battery.fill, a: '#2ee65c' };
    line([steps], 32, 205);
    line([heart], 159, 205);
    line([battery], 22, 240);
    const label = (text, x, a) => make('text', { text, x, y: 151, font: 'Arial', weight: 700, size: 12, fill: { a }, align: 'left' });
    face.layers = [
      card('Steps card', 20, 142, 116, 78, '#1b2540'), card('Heart card', 142, 142, 78, 78, '#40181f'),
      label('STEPS', 32, '#8fb7ff'), label('HEART', 158, '#ff9a9a'), ...clock, ...date, steps, heart, battery,
    ];
    return face;
  },
  Empty: () => blank('My face'),
};
