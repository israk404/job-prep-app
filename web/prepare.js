// Gets photos and PDF pages ready on the phone itself: cutting, offline reading, comparing. No AI is used here.
import { api, base64 } from './phone.js';
import { openPdf } from './pdf.js';

let readers = null;

async function reader() {
  readers ??= Promise.all([0, 1].map(async () => {
    const w = await Tesseract.createWorker(['ben', 'eng'], 1, { workerPath: 'ocr/worker.min.js', corePath: new URL('ocr/tesseract-core-simd-lstm.wasm.js', location.href).href, langPath: new URL('ocr', location.href).href, workerBlobURL: false, cacheMethod: 'none', gzip: false, logger: () => {}, errorHandler: () => {} });
    await w.setParameters({ tessedit_pageseg_mode: '4' });
    return { w, busy: Promise.resolve() };
  }));
  return readers;
}
let turn = 0;
async function readOffline(canvas) {
  const r = (await reader())[turn++ % 2];
  const mine = r.busy.then(() => r.w.recognize(canvas, {}, { text: true, blocks: true })).then(x => x.data);
  r.busy = mine.catch(() => {});
  return mine;
}
export async function rest() {
  const all = readers; readers = null;
  if (all) for (const r of await all.catch(() => [])) r.w.terminate();
}

function canvas(w, h) { const c = document.createElement('canvas'); c.width = Math.max(1, Math.round(w)); c.height = Math.max(1, Math.round(h)); return c; }
function part(source, [x0, y0, x1, y1], width) {
  const sw = (x1 - x0) * source.width, sh = (y1 - y0) * source.height, k = width ? width / sw : 1;
  const c = canvas(sw * k, sh * k), g = c.getContext('2d');
  g.imageSmoothingQuality = 'high';
  g.drawImage(source, x0 * source.width, y0 * source.height, sw, sh, 0, 0, c.width, c.height);
  return c;
}
const jpeg = (c, q = .85) => new Promise(ok => c.toBlob(ok, 'image/jpeg', q));

function grey(source) {
  // The app looks at about 2.5 million points, whatever the shape of the picture.
  const w = Math.min(source.width, Math.sqrt(2.5e6 * source.width / source.height)), c = part(source, [0, 0, 1, 1], w), d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data;
  const out = new Uint8Array(c.width * c.height);
  let dark = 0;
  for (let i = 0, j = 0; j < out.length; i += 4, j++) { out[j] = (d[i] * 77 + d[i + 1] * 150 + d[i + 2] * 29) >> 8; if (out[j] < 128) dark++; }
  return { w: c.width, h: c.height, bytes: out, dark: dark / out.length };
}

/** Reads a picture on the phone: its text, and each printed line with its box as fractions of the picture. */
async function readLines(c, image) {
  const small = part(c, [0, 0, 1, 1], Math.min(1400, Math.max(1100, c.width))), r = await readOffline(small);
  const lines = (r.blocks ?? []).flatMap(b => b.paragraphs).flatMap(p => p.lines).filter(l => l.text.trim()).map(l => [image, l.bbox.x0 / small.width, l.bbox.y0 / small.height, l.bbox.x1 / small.width, l.bbox.y1 / small.height, l.text.trim()].map((v, i) => i > 0 && i < 5 ? Math.round(v * 1e4) / 1e4 : v));
  return { text: r.text, lines };
}

/** Turns a tilted photo, so that its lines run level. */
function level(source, degrees) {
  const r = -degrees * Math.PI / 180, cos = Math.abs(Math.cos(r)), sin = Math.abs(Math.sin(r)), out = canvas(source.width * cos + source.height * sin, source.width * sin + source.height * cos), g = out.getContext('2d');
  g.fillStyle = '#fff'; g.fillRect(0, 0, out.width, out.height); g.imageSmoothingQuality = 'high';
  g.translate(out.width / 2, out.height / 2); g.rotate(r); g.drawImage(source, -source.width / 2, -source.height / 2);
  source.width = 0;   // frees its memory
  return out;
}

/** Turns one picture straight, cuts it into pages and columns, reads it offline, and stores it. */
async function storePicture(source, g, { together, ...ids }) {
  const look = async (g, straight) => api('cut', { w: g.w, h: g.h, gray: await base64(new Blob([g.bytes])), together, straight });
  let cuts = await look(g);
  if (cuts.lean) { source = level(source, cuts.lean); cuts = await look(grey(source), true); }
  for (let p = 0; p < cuts.pages.length; p++) {
    const columns = cuts.pages[p].map(b => part(source, b)), read = await Promise.all(columns.map(readLines));
    await api('page', { ...ids, part: p, mode: 'image', whole: true, text: read.map(r => r.text).join('\n'), lines: read.flatMap(r => r.lines), images: await Promise.all(columns.map(async c => base64(await jpeg(c)))) });
  }
}

async function decodePhoto(blob) {
  const b = await createImageBitmap(blob).catch(() => null);
  if (!b) throw new Error('This file could not be opened as a picture.');
  const limit = b.width > b.height * 1.15 ? 3400 : 2400, c = part(b, [0, 0, 1, 1], Math.min(limit, b.width));
  b.close();
  return c;
}

export async function sha256(bytes) {
  return [...new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))].map(b => b.toString(16).padStart(2, '0')).join('');
}

// ---- one page after the other, for the helper in work.js ----

let paper = { file: null, doc: null };
export function closePaper() { paper.doc?.close(); paper = { file: null, doc: null }; }

/** Gets one page ready: t is what the app gave out with todoNext. */
export async function prepareOne(t) {
  const ids = { todo: t.id, batch: t.batch, file: t.file, no: t.no, together: t.together };
  if (t.kind === 'pdf') {
    if (paper.file !== t.file) { closePaper(); paper = { file: t.file, doc: await openPdf(new Uint8Array(await (await stored(t.source)).arrayBuffer())) }; }
    return storePdfPage(paper.doc, t.no, ids);
  }
  const c = await decodePhoto(await (await stored(t.source)).blob());
  await storePicture(c, grey(c), ids);
}
async function stored(name) { const r = await fetch('papers/' + name); if (!r.ok) throw new Error('The file is no longer in the app. Choose it again.'); return r; }

async function storePdfPage(doc, no, ids) {
  const text = doc.text(no), v = doc.size(no);
  // The start of the next page goes along, so a question that runs over the page break can be finished.
  if (await api('usable', { text })) return api('page', { ...ids, part: 0, mode: 'text', whole: true, text, next: no < doc.pages ? doc.text(no + 1).slice(0, 500) : null, lines: doc.lines(no), images: [await base64(await jpeg(doc.draw(no, 1000), .75))] });
  const c = doc.draw(no, v.w > v.h ? 2000 : 1500), g = grey(c);
  if (g.dark > .002) await storePicture(c, g, ids); else await api('leaf', { file: ids.file, no });   // an empty page
}

/** A small picture of a photo for the screen. Throws when the file is no picture. */
export async function thumb(file) {
  const b = await createImageBitmap(file, { resizeWidth: 160, resizeQuality: 'low' }).catch(() => null);
  if (!b) throw new Error('not a picture');
  const c = canvas(b.width, b.height); c.getContext('2d').drawImage(b, 0, 0); b.close();
  return URL.createObjectURL(await jpeg(c, .7));
}

// ---- pictures of single questions ----

async function pictureOf(page, i) {
  const r = await fetch(`pictures/p${page}_${i}.jpg`);
  if (!r.ok) throw new Error('The picture of this page is no longer on the phone.');
  const b = await createImageBitmap(await r.blob()), c = part(b, [0, 0, 1, 1]);
  b.close();
  return c;
}

const looking = new Map();
/** Reads a stored page again to learn where its questions stand. Needed once per page, for pages that were only read in part. */
export function locate(page, images) {
  if (!looking.has(page)) looking.set(page, (async () => {
    const read = [];
    for (let i = 0; i < images; i++) read.push(await readLines(await pictureOf(page, i), i));
    await api('lines', { page, lines: read.flatMap(r => r.lines), text: read.map(r => r.text).join('\n') });
  })().finally(() => looking.delete(page)));
  return looking.get(page);
}

/** Cuts a question out of its page, enlarged, with a little room around it. Two pieces are put under each other. */
export async function cutOut(q) {
  const spots = q.place?.q?.length ? [...q.place.q, ...(q.source === 'printed' ? q.place.x : [])] : [[0, 0, 1, 0, 1]], pieces = [];
  for (const [i, y0, y1] of spots) { const c = await pictureOf(q.page, i), room = 14 / c.height; pieces.push(part(c, [0, Math.max(0, y0 - room), 1, Math.min(1, y1 + room)])); }
  const w = Math.max(...pieces.map(p => p.width)), k = Math.min(2, 1400 / w), out = canvas(w * k, pieces.reduce((a, p) => a + p.height, 0) * k), g = out.getContext('2d');
  g.fillStyle = '#fff'; g.fillRect(0, 0, out.width, out.height); g.imageSmoothingQuality = 'high';
  let y = 0;
  for (const p of pieces) { g.drawImage(p, 0, y, p.width * k, p.height * k); y += p.height * k; }
  return jpeg(out, .9);
}
