// Draws a face the way the watch shows it, and works out what goes into its file.
'use strict';

const W = 240, H = 280;
/** What the Marv Neo accepts. The app checks the real limit of the watch again before sending. */
const MAX_FACE = 1024 * 1024;

/** Digit slots hold these characters, in this order. Same as Face.DIGITS in the app. */
const DIGITS = '-./0123456789:';

/** Codes of the parts, which are also their order in the watch's file. Same as FaceElement in the app. */
const CODES = {
  COLON: 0x07, BATTERY: 0x08, DATE_SLASH: 0x0e, WEEKDAY: 0x0f, AM_PM: 0x10,
  HEART_1: 0x23, HEART_2: 0x24, HEART_3: 0x25,
  STEPS_1: 0x26, STEPS_2: 0x27, STEPS_3: 0x28, STEPS_4: 0x29, STEPS_5: 0x2a,
  HOUR_1: 0x39, HOUR_2: 0x3a, MINUTE_1: 0x3b, MINUTE_2: 0x3c,
  MONTH_1: 0x3f, MONTH_2: 0x40, DAY_1: 0x41, DAY_2: 0x42,
};

/** What the watch fills in. Each can be on a face once. */
const LIVE = {
  hours: { label: 'Hours', type: 'digits', els: ['HOUR_1', 'HOUR_2'] },
  colon: { label: 'Colon', type: 'mark', els: ['COLON'], mark: ':' },
  minutes: { label: 'Minutes', type: 'digits', els: ['MINUTE_1', 'MINUTE_2'] },
  ampm: { label: 'AM/PM', type: 'words', els: ['AM_PM'], words: 'AM,PM' },
  weekday: { label: 'Weekday', type: 'words', els: ['WEEKDAY'], words: 'SUN,MON,TUE,WED,THU,FRI,SAT' },
  day: { label: 'Day', type: 'digits', els: ['DAY_1', 'DAY_2'] },
  slash: { label: 'Date separator', type: 'mark', els: ['DATE_SLASH'], mark: '/' },
  month: { label: 'Month', type: 'digits', els: ['MONTH_1', 'MONTH_2'] },
  steps: { label: 'Steps', type: 'digits', els: ['STEPS_1', 'STEPS_2', 'STEPS_3', 'STEPS_4', 'STEPS_5'] },
  heart: { label: 'Heart rate', type: 'digits', els: ['HEART_1', 'HEART_2', 'HEART_3'] },
  battery: { label: 'Battery', type: 'battery', els: ['BATTERY'], words: '[#....],[##...],[###..],[####.],[#####]' },
};
/** How many different pictures each kind needs. */
const pictures = (kind) => ({ digits: 10, mark: 1, battery: 5 })[LIVE[kind].type] || (kind === 'weekday' ? 7 : 2);

const HEART_PATH = 'M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z';
const STEPS_PATH = 'M7 3c2 0 3 2 3 4.5S9.2 12 8.6 13H5.2C4.6 12 4 10 4 7.5S5 3 7 3z M5.3 14.5h3.2c.2 2-.3 3.5-1.6 3.5s-1.8-1.5-1.6-3.5z M17 6c2 0 3 2 3 4.5S19.4 15 18.8 16h-3.4C14.8 15 14 13 14 10.5S15 6 17 6z M15.5 17.5h3.2c.2 2-.3 3.5-1.6 3.5s-1.8-1.5-1.6-3.5z';
const BOLT_PATH = 'M13 2 4 14h6l-1 8 9-12h-6z';

/** Pictures of the open face, by the id that its layers use. */
const loaded = new Map();

function canvas(w, h) {
  const c = document.createElement('canvas');
  c.width = Math.max(1, Math.ceil(w));
  c.height = Math.max(1, Math.ceil(h));
  return c.getContext('2d', { willReadFrequently: true });
}
const measurer = canvas(1, 1);

const GENERIC = ['sans-serif', 'serif', 'monospace', 'cursive', 'system-ui'];
const family = (name) => GENERIC.includes(name) ? name : `"${name.replace(/["\\\n]/g, '')}", sans-serif`;
const fontOf = (l) => `${l.italic ? 'italic ' : ''}${l.weight} ${l.size}px ${family(l.font)}`;

/** A colour or gradient over the box x, y, w, h. */
function paint(c, fill, x, y, w, h) {
  if (fill.type !== 'linear') return fill.a;
  const angle = fill.angle * Math.PI / 180;
  const dx = Math.sin(angle), dy = -Math.cos(angle);
  const half = (Math.abs(dx) * w + Math.abs(dy) * h) / 2;
  const cx = x + w / 2, cy = y + h / 2;
  const g = c.createLinearGradient(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half);
  g.addColorStop(0, fill.a);
  g.addColorStop(1, fill.b);
  return g;
}

/** Outline and shadow need room around whatever they belong to. */
const margin = (l) => Math.ceil(l.stroke.w + (l.shadow.on ? l.shadow.blur + Math.max(Math.abs(l.shadow.x), Math.abs(l.shadow.y)) : 0));

function setShadow(c, s) {
  c.shadowColor = s.on ? s.color : 'transparent';
  c.shadowBlur = s.on ? s.blur : 0;
  c.shadowOffsetX = s.on ? s.x : 0;
  c.shadowOffsetY = s.on ? s.y : 0;
}
const noShadow = (c) => { c.shadowColor = 'transparent'; c.shadowBlur = c.shadowOffsetX = c.shadowOffsetY = 0; };

const seeThroughColor = (color) => color.length === 9 && !/ff$/i.test(color);
const seeThrough = (fill) => seeThroughColor(fill.a) || fill.type === 'linear' && seeThroughColor(fill.b);

/**
 * Draws outline, then inside, so that the shadow is only cast once. With a see-through inside, the part of
 * the outline behind it is cut out, so [c] must not have anything else on it then.
 */
function strokeAndFill(c, l, stroke, fill) {
  setShadow(c, l.shadow);
  if (l.stroke.w > 0) {
    c.lineJoin = 'round';
    c.lineWidth = l.stroke.w * 2;
    c.strokeStyle = l.stroke.color;
    stroke();
    noShadow(c);
    if (seeThrough(l.fill)) {
      const color = c.fillStyle;
      c.globalCompositeOperation = 'destination-out';
      c.fillStyle = '#000';
      fill();
      c.globalCompositeOperation = 'source-over';
      c.fillStyle = color;
    }
  }
  fill();
  noShadow(c);
}

// ---- What the watch fills in ----------------------------------------------------------------

const made = new Map();

/** The pictures of a live layer: its size, and per part where it goes in it and all its images. */
function live(l) {
  const { x, y, id, name, visible, locked, ...look } = l;
  const key = JSON.stringify(look) + (loaded.has(l.asset) ? '' : '-') + fontsVersion;
  let result = made.get(key);
  if (!result) {
    if (made.size > 200) made.clear();
    result = build(l);
    made.set(key, result);
  }
  return result;
}
let fontsVersion = 0;

function build(l) {
  const { type, els } = LIVE[l.kind];
  let look;
  if (l.asset && loaded.has(l.asset) && type !== 'mark') look = fromStrip(l);
  else if (type === 'digits') look = letters(l, [...'0123456789'], [...DIGITS]);
  else if (type === 'mark') look = letters(l, [l.text || ' '], [l.text || ' ']);
  else if (type === 'words' || l.look === 'words') {
    const words = wordsOf(l);
    look = letters(l, words, words);
  } else look = battery(l);
  const { w, h, base, images } = look;
  const step = Math.round(l.spacing) + (l.stack ? h : w);
  const cells = els.map((el, i) => ({ el, dx: l.stack ? 0 : i * step, dy: l.stack ? i * step : 0, w, h, images }));
  // Negative spacing must not turn the row around.
  if (step < 1) cells.forEach((cell, i) => { if (l.stack) cell.dy = i; else cell.dx = i; });
  const last = cells[cells.length - 1];
  return { w: last.dx + w, h: last.dy + h, base, cells };
}

function wordsOf(l) {
  const usual = LIVE[l.kind].words.split(',');
  const own = l.words.split(',');
  return usual.map((word, i) => own[i] === undefined || own[i].trim() === '' ? word : own[i].trim());
}

/** Texts drawn into cells of one size. The sizes come from [sizing], so that a dash is as wide as a digit. */
function letters(l, sizing, all) {
  const m = measurer;
  m.font = fontOf(l);
  let width = 1, up = 1, down = 0;
  const digits = LIVE[l.kind].type === 'digits';
  for (const text of sizing) {
    const box = m.measureText(text);
    width = Math.max(width, digits ? box.width : Math.max(box.width, box.actualBoundingBoxLeft + box.actualBoundingBoxRight));
    up = Math.max(up, box.actualBoundingBoxAscent);
    down = Math.max(down, box.actualBoundingBoxDescent);
  }
  const pad = margin(l);
  const slant = l.italic ? l.size * 0.12 : 0;
  // A hair less, so that a width of 11.0000001 does not take 12 pixels.
  const w = Math.min(W * 2, Math.max(1, Math.ceil((width + slant) * l.stretch - 0.01)) + pad * 2);
  const h = Math.min(H * 2, Math.ceil(up + down - 0.01) + 2 + pad * 2);
  const base = pad + 1 + up;
  const images = all.map((text, i) => {
    const c = canvas(w, h);
    c.globalAlpha = 1;
    c.font = fontOf(l);
    c.textAlign = 'center';
    c.translate(w / 2, base);
    c.scale(l.stretch, 1);
    const low = l.kind === 'battery' && i === 0 && l.lowOn;
    c.fillStyle = low ? l.low : paint(c, l.fill, -width / 2, -up, width, up + down);
    strokeAndFill(c, l, () => c.strokeText(text, 0, 0), () => c.fillText(text, 0, 0));
    return pixels(c, l.opacity);
  });
  return { w, h, base, images };
}

/** Own pictures: one image with all of them side by side. */
function fromStrip(l) {
  const image = loaded.get(l.asset);
  const count = pictures(l.kind);
  const cut = image.naturalWidth / count;
  const h = Math.max(1, Math.min(H * 2, Math.round(l.size)));
  const w = Math.max(1, Math.min(W * 2, Math.round(h * cut / image.naturalHeight * l.stretch)));
  const cells = Array.from({ length: count }, (_, i) => {
    const c = canvas(w, h);
    c.imageSmoothingQuality = 'high';
    c.drawImage(image, i * cut, 0, cut, image.naturalHeight, 0, 0, w, h);
    return pixels(c, l.opacity);
  });
  if (LIVE[l.kind].type !== 'digits') return { w, h, base: h, images: cells };
  const empty = new ImageData(w, h);
  return { w, h, base: h, images: [...DIGITS].map((d) => d >= '0' && d <= '9' ? cells[+d] : empty) };
}

function battery(l) {
  const pad = margin(l);
  const w = Math.round(l.w) + pad * 2, h = Math.round(l.h) + pad * 2;
  const images = [1, 2, 3, 4, 5].map((level) => {
    const c = canvas(w, h);
    c.translate(pad, pad);
    const bw = Math.round(l.w), bh = Math.round(l.h);
    const ink = level === 1 && l.lowOn ? l.low : paint(c, l.fill, 0, 0, bw, bh);
    /** Fills the shape that [path] traces. */
    const draw = (color, path) => {
      c.beginPath();
      path();
      c.fillStyle = color;
      strokeAndFill(c, l, () => c.stroke(), () => c.fill());
    };
    const upright = bh > bw;
    if (l.look === 'bar') {
      const r = Math.min(l.radius, bw / 2, bh / 2);
      draw(l.track, () => c.roundRect(0, 0, bw, bh, r));
      c.save();
      c.beginPath();
      if (upright) c.rect(0, bh * (1 - level / 5), bw, bh); else c.rect(0, 0, bw * level / 5, bh);
      c.clip();
      c.beginPath();
      c.roundRect(0, 0, bw, bh, r);
      c.fillStyle = ink;
      c.fill();
      c.restore();
    } else if (l.look === 'segments' || l.look === 'dots') {
      const gap = Math.max(1, Math.round((upright ? bh : bw) * 0.04));
      const size = ((upright ? bh : bw) - gap * 4) / 5;
      for (let i = 0; i < 5; i++) {
        const at = i * (size + gap);
        draw(i < level ? ink : l.track, () => {
          const [x, y, sw, sh] = upright ? [0, bh - at - size, bw, size] : [at, 0, size, bh];
          if (l.look === 'dots') c.arc(x + sw / 2, y + sh / 2, Math.min(sw, sh) / 2, 0, 7);
          else c.roundRect(x, y, sw, sh, Math.min(l.radius, sw / 2, sh / 2));
        });
      }
    } else if (l.look === 'ring') {
      const thick = Math.max(1, Math.min(bw, bh) * 0.14);
      c.lineWidth = thick;
      c.lineCap = 'round';
      for (const [color, part] of [[l.track, 1], [ink, level / 5]]) {
        c.beginPath();
        c.ellipse(bw / 2, bh / 2, (bw - thick) / 2, (bh - thick) / 2, 0, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * part);
        c.strokeStyle = color;
        setShadow(c, l.shadow);
        c.stroke();
        noShadow(c);
      }
    } else {
      const line = Math.max(1, Math.min(bw, bh) * 0.1);
      const cap = Math.max(1, Math.round((upright ? bh : bw) * 0.1));
      const [fw, fh] = upright ? [bw, bh - cap] : [bw - cap, bh];
      c.save();
      if (upright) c.translate(0, cap);
      c.strokeStyle = ink;
      c.fillStyle = ink;
      c.lineWidth = line;
      setShadow(c, l.shadow);
      c.beginPath();
      c.roundRect(line / 2, line / 2, fw - line, fh - line, Math.min(fw, fh) * 0.18);
      c.stroke();
      if (upright) c.fillRect(bw * 0.3, -cap, bw * 0.4, cap); else c.fillRect(fw, bh * 0.3, cap, bh * 0.4);
      noShadow(c);
      const inset = line * 1.9;
      const iw = fw - inset * 2, ih = fh - inset * 2;
      if (upright) c.fillRect(inset, inset + ih * (1 - level / 5), iw, ih * level / 5);
      else c.fillRect(inset, inset, iw * level / 5, ih);
      c.restore();
    }
    return pixels(c, l.opacity);
  });
  return { w, h, base: h - pad, images };
}

function pixels(c, opacity) {
  const data = c.getImageData(0, 0, c.canvas.width, c.canvas.height);
  if (opacity < 1) for (let i = 3; i < data.data.length; i += 4) data.data[i] = Math.round(data.data[i] * opacity);
  return data;
}

// ---- Artwork, which becomes part of the background --------------------------------------------

function textSize(l) {
  const m = measurer;
  m.font = fontOf(l);
  if ('letterSpacing' in m) m.letterSpacing = `${l.spacing}px`;
  const lines = l.text.split('\n').map((text) => ({ text, width: m.measureText(text).width }));
  const box = m.measureText('Hg');
  if ('letterSpacing' in m) m.letterSpacing = '0px';
  const up = box.fontBoundingBoxAscent ?? l.size * 0.9, down = box.fontBoundingBoxDescent ?? l.size * 0.25;
  const line = l.size * l.line;
  return {
    lines, line, base: (line - up - down) / 2 + up,
    w: Math.max(4, Math.ceil(Math.max(...lines.map((it) => it.width)) * l.stretch)), h: Math.max(4, Math.ceil(line * lines.length)),
  };
}

/** Width and height of any layer, before turning it. */
function sizeOf(l) {
  if (LIVE[l.kind]) return live(l);
  if (l.kind === 'text') return textSize(l);
  return { w: l.w, h: l.h };
}

function shapePath(l) {
  const { w, h } = l;
  const path = new Path2D();
  const scaled = (d) => path.addPath(new Path2D(d), new DOMMatrix([w / 24, 0, 0, h / 24, 0, 0]));
  switch (l.shape) {
    case 'ellipse': path.ellipse(w / 2, h / 2, w / 2, h / 2, 0, 0, 7); break;
    case 'triangle': path.moveTo(w / 2, 0); path.lineTo(w, h); path.lineTo(0, h); path.closePath(); break;
    case 'star':
      for (let i = 0; i < l.count * 2; i++) {
        const r = i % 2 ? l.inner : 1, a = Math.PI * i / l.count;
        path.lineTo(w / 2 + Math.sin(a) * r * w / 2, h / 2 - Math.cos(a) * r * h / 2);
      }
      path.closePath();
      break;
    case 'heart': scaled(HEART_PATH); break;
    case 'steps': scaled(STEPS_PATH); break;
    case 'bolt': scaled(BOLT_PATH); break;
    default: path.roundRect(0, 0, w, h, Math.min(l.radius, w / 2, h / 2));
  }
  return path;
}

function drawArt(target, l) {
  const { w, h } = sizeOf(l);
  // Opacity is for the layer as a whole, so it is drawn on its own first.
  const c = l.opacity < 1 || l.stroke?.w > 0 && seeThrough(l.fill) ? canvas(W, H) : target;
  c.save();
  c.translate(l.x + w / 2, l.y + h / 2);
  c.rotate(l.rot * Math.PI / 180);
  c.translate(-w / 2, -h / 2);
  if (l.kind === 'text') {
    const t = textSize(l);
    c.font = fontOf(l);
    if ('letterSpacing' in c) c.letterSpacing = `${l.spacing}px`;
    c.textBaseline = 'alphabetic';
    c.fillStyle = paint(c, l.fill, 0, 0, w / l.stretch, h);
    c.scale(l.stretch, 1);
    t.lines.forEach(({ text, width }, i) => {
      const x = (w / l.stretch - width) * ({ left: 0, right: 1 }[l.align] ?? 0.5);
      const y = i * t.line + t.base;
      strokeAndFill(c, l, () => c.strokeText(text, x, y), () => c.fillText(text, x, y));
    });
  } else if (l.kind === 'image') {
    const image = loaded.get(l.asset);
    if (image) {
      if (l.radius > 0) { c.beginPath(); c.roundRect(0, 0, w, h, Math.min(l.radius, w / 2, h / 2)); c.clip(); }
      c.filter = `brightness(${l.bright * (1 - l.dark / 100)}%) contrast(${l.contrast}%) saturate(${l.saturate}%) hue-rotate(${l.hue}deg) blur(${l.blur}px)`;
      c.imageSmoothingQuality = 'high';
      c.translate(l.flipX ? w : 0, l.flipY ? h : 0);
      c.scale(l.flipX ? -1 : 1, l.flipY ? -1 : 1);
      c.drawImage(image, 0, 0, w, h);
      c.filter = 'none';
    }
  } else if (l.shape === 'icon') {
    const path = new Path2D();
    path.addPath(new Path2D(ICONS[l.icon]), new DOMMatrix([w / 24, 0, 0, h / 24, 0, 0]));
    const color = paint(c, l.fill, 0, 0, w, h), width = l.thick * Math.min(w, h) / 24;
    c.lineCap = c.lineJoin = 'round';
    c.fillStyle = color;
    // Lines have no inside of their own, so they are drawn once wide for the outline and once as they are.
    strokeAndFill(c, l, () => { c.lineWidth = width + l.stroke.w * 2; c.stroke(path); }, () => {
      c.strokeStyle = c.fillStyle;
      c.lineWidth = width;
      if (l.filled) c.fill(path);
      c.stroke(path);
    });
  } else if (l.shape === 'ring' || l.shape === 'ticks') {
    c.strokeStyle = paint(c, l.fill, 0, 0, w, h);
    c.lineWidth = l.thick;
    setShadow(c, l.shadow);
    c.beginPath();
    if (l.shape === 'ring') {
      const from = (l.start - 90) * Math.PI / 180;
      c.lineCap = l.sweep < 360 ? 'round' : 'butt';
      c.ellipse(w / 2, h / 2, Math.max(0, (w - l.thick) / 2), Math.max(0, (h - l.thick) / 2), 0, from, from + l.sweep * Math.PI / 180);
    } else {
      for (let i = 0; i < l.count; i++) {
        const a = 2 * Math.PI * i / l.count, sx = Math.sin(a), cy = -Math.cos(a);
        c.moveTo(w / 2 + sx * w / 2, h / 2 + cy * h / 2);
        c.lineTo(w / 2 + sx * (w / 2 - l.len), h / 2 + cy * (h / 2 - l.len));
      }
    }
    c.stroke();
    noShadow(c);
  } else {
    const path = shapePath(l);
    c.fillStyle = paint(c, l.fill, 0, 0, w, h);
    strokeAndFill(c, l, () => c.stroke(path), () => c.fill(path));
  }
  c.restore();
  if (c !== target) {
    target.save();
    target.globalAlpha = l.opacity;
    target.drawImage(c.canvas, 0, 0);
    target.restore();
  }
}

function drawBackground(face) {
  const c = canvas(W, H);
  c.fillStyle = '#000';
  c.fillRect(0, 0, W, H);
  c.fillStyle = paint(c, face.background, 0, 0, W, H);
  c.fillRect(0, 0, W, H);
  for (const l of face.layers) if (!LIVE[l.kind] && l.visible) drawArt(c, l);
  return c;
}

// ---- The finished screen ------------------------------------------------------------------------

/**
 * The colours the watch gets: 0xRRGGBB, or -1 for see-through. It has no partial transparency,
 * so soft edges are mixed with the background. Same steps as Face.kt in the app.
 */
function flatten(image, x, y, below) {
  const { data, width, height } = image;
  const out = new Int32Array(width * height);
  for (let i = 0; i < out.length; i++) {
    const a = data[i * 4 + 3];
    const px = x + i % width, py = y + (i / width | 0);
    if (a === 0 || px < 0 || py < 0 || px >= W || py >= H) { out[i] = -1; continue; }
    const at = (py * W + px) * 4;
    const f = a / 255;
    const mix = (k) => Math.min(255, Math.floor(data[i * 4 + k] * f + below[at + k] * (1 - f)));
    const r = mix(0), g = mix(1), b = mix(2);
    // Pure black means see-through, so the darkest possible grey takes its place.
    out[i] = r < 8 && g < 4 && b < 8 || a < 255 && r <= 16 && g <= 8 && b <= 16 ? 0x110911 : r << 16 | g << 8 | b;
  }
  return out;
}

/** Which image a part shows for the test values. */
function shown(el, now) {
  const hour = now.h12 ? (now.hour + 11) % 12 + 1 : now.hour;
  const digit = (value, place) => 3 + Math.floor(value / place) % 10;
  switch (el) {
    case 'HOUR_1': return digit(hour, 10);
    case 'HOUR_2': return digit(hour, 1);
    case 'MINUTE_1': return digit(now.minute, 10);
    case 'MINUTE_2': return digit(now.minute, 1);
    case 'DAY_1': return digit(now.day, 10);
    case 'DAY_2': return digit(now.day, 1);
    case 'MONTH_1': return digit(now.month, 10);
    case 'MONTH_2': return digit(now.month, 1);
    case 'AM_PM': return now.hour >= 12 ? 1 : 0;
    case 'WEEKDAY': return now.weekday;
    case 'BATTERY': return now.battery - 1;
    case 'COLON': case 'DATE_SLASH': return 0;
  }
  const place = +el.at(-1);
  return el.startsWith('STEPS') ? digit(now.steps, 10 ** (5 - place)) : digit(now.bpm, 10 ** (3 - place));
}

/** All parts of a face in the order of its file. [pick] chooses which of their images to include. */
function parts(face, below, pick) {
  const list = [];
  for (const l of face.layers) {
    if (!LIVE[l.kind] || !l.visible) continue;
    for (const cell of live(l).cells) {
      const x = Math.round(l.x) + cell.dx, y = Math.round(l.y) + cell.dy;
      list.push({ el: cell.el, x, y, w: cell.w, h: cell.h, images: pick(cell).map((image) => flatten(image, x, y, below)) });
    }
  }
  return list.sort((a, b) => CODES[a.el] - CODES[b.el]);
}

function lay(target, part, image) {
  image.forEach((color, i) => {
    const x = part.x + i % part.w, y = part.y + (i / part.w | 0);
    if (color < 0 || x < 0 || y < 0 || x >= W || y >= H) return;
    const at = (y * W + x) * 4;
    target[at] = color >> 16;
    target[at + 1] = color >> 8 & 255;
    target[at + 2] = color & 255;
  });
}

/** The face with test values, in the colours that the watch can show. */
function render(face, now, background = drawBackground(face)) {
  const base = background.getImageData(0, 0, W, H);
  const screen = new Uint8ClampedArray(base.data);
  for (const part of parts(face, base.data, (cell) => [cell.images[shown(cell.el, now)]])) lay(screen, part, part.images[0]);
  for (let i = 0; i < screen.length; i += 4) {
    screen[i] = (screen[i] >> 3) * 255 / 31;
    screen[i + 1] = (screen[i + 1] >> 2) * 255 / 63;
    screen[i + 2] = (screen[i + 2] >> 3) * 255 / 31;
  }
  const c = canvas(W, H);
  c.putImageData(new ImageData(screen, W, H), 0, 0);
  return c.canvas;
}

function hash(array) {
  let a = 0x811c9dc5, b = 5381;
  for (const v of array) { a = Math.imul(a ^ v, 0x01000193); b = Math.imul(b, 33) + v | 0; }
  return `${array.length}:${a}:${b}`;
}

/** The size of an image as Face.compress in the app stores it. */
function packedSize(image, w, h) {
  const same = (c) => c < 0 ? 0 : (c >> 19 & 31) << 11 | (c >> 10 & 63) << 5 | c >> 3 & 31;
  let size = 4 + h * 4;
  for (let y = 0; y < h; y++) {
    let group = 0, length = 0;
    for (let x = 0; x < w;) {
      let end = x + 1;
      const color = same(image[y * w + x]);
      while (end < w && end - x < 255 && same(image[y * w + end]) === color) end++;
      if (group === 0 || end - x !== length || group === 255) { size += 2; group = 0; }
      length = end - x;
      group++;
      size += 2;
      x = end;
    }
  }
  return size;
}

/** Everything that goes into the exported file, and how large it gets on the watch. */
function pack(face, now) {
  const background = drawBackground(face);
  const base = background.getImageData(0, 0, W, H).data;
  const list = parts(face, base, (cell) => cell.images);
  const flat = (data) => Int32Array.from({ length: W * H }, (_, i) => data[i * 4] << 16 | data[i * 4 + 1] << 8 | data[i * 4 + 2]);

  // The watch keeps a small picture of the face for its list. The app draws the real one.
  const small = canvas(W, H);
  small.fillRect(0, 0, W, H);
  small.beginPath();
  small.roundRect(W * 0.1, H * 0.1, W * 0.8, H * 0.8, W * 0.1);
  small.clip();
  small.drawImage(render(face, now, background), W * 0.1, H * 0.1, W * 0.8, H * 0.8);

  let bytes = 24 + 24 * (list.length + 2) + 2;
  bytes += packedSize(flat(base), W, H) + packedSize(flat(small.getImageData(0, 0, W, H).data), W, H);
  const rows = new Map();
  let width = 1, height = 0;
  for (const part of list) {
    const key = [part.w, part.h, ...part.images.map(hash)].join();
    let row = rows.get(key);
    if (!row) {
      row = { y: height, part };
      rows.set(key, row);
      width = Math.max(width, part.w * part.images.length);
      height += part.h;
      const raw = CODES[part.el] >= 35 && CODES[part.el] <= 46 || CODES[part.el] >= 52;
      const each = part.images.map((image) => raw ? image.length * 2 : packedSize(image, part.w, part.h));
      // Words are stored twice: for Chinese and for every other language.
      bytes += each.reduce((a, b) => a + b, 0) * (part.el === 'WEEKDAY' || part.el === 'AM_PM' ? 2 : 1);
    }
    part.row = row.y;
  }

  // One row per set of images, side by side. Every pixel is fully there or not at all.
  const sheet = canvas(width, Math.max(1, height));
  for (const { y, part } of rows.values()) {
    part.images.forEach((image, n) => {
      const data = new ImageData(part.w, part.h);
      image.forEach((color, i) => {
        if (color >= 0) data.data.set([color >> 16, color >> 8 & 255, color & 255, 255], i * 4);
      });
      sheet.putImageData(data, n * part.w, y);
    });
  }
  return { bytes, parts: list, background: background.canvas, sheet: sheet.canvas };
}
