// Gets photos and PDF pages ready on the phone itself: cutting, offline reading, comparing. No AI is used here.
import { api, base64 } from './phone.js';

const MANY = 30;            // above this, only part of each page is read offline, to save time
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
  const w = Math.min(1200, source.width), c = part(source, [0, 0, 1, 1], w), d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data;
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

/** Cuts one picture into pages and columns, reads it offline, and stores it. */
async function storePicture(source, g, ids, no, quick) {
  const cuts = await api('cut', { w: g.w, h: g.h, gray: await base64(new Blob([g.bytes])) });
  for (let p = 0; p < cuts.length; p++) {
    const columns = cuts[p].columns.map(b => part(source, b));
    const read = await Promise.all((quick ? [part(columns[0], [0, .08, 1, .45])] : columns).map(readLines));
    await api('page', { ...ids, no, part: p, mode: 'image', whole: !quick, text: read.map(r => r.text).join('\n'), lines: quick ? null : read.flatMap(r => r.lines), images: await Promise.all(columns.map(async c => base64(await jpeg(c)))) });
  }
}

async function decodePhoto(file) {
  const b = await createImageBitmap(file).catch(() => null);
  if (!b) throw new Error(`${file.name} could not be opened as a picture.`);
  const limit = b.width > b.height * 1.15 ? 3400 : 2400, c = part(b, [0, 0, 1, 1], Math.min(limit, b.width));
  b.close();
  return c;
}

export async function sha256(bytes) {
  return [...new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))].map(b => b.toString(16).padStart(2, '0')).join('');
}

/**
 * Gets photos and chosen PDF pages ready. work: [{file, sha}] for a photo, [{pdf, name, pages, open}] for pages of a PDF.
 * Calls tell({done, total}) as pages get ready, and stops after the current page when stopped() is true.
 * Returns the problems, one line each, and the work that is left.
 */
export async function prepare(work, tell, stopped) {
  const problems = [], left = [], total = work.reduce((n, w) => n + (w.pages?.length ?? 1), 0), quick = total > MANY, batch = await api('batch');
  let done = 0;
  tell({ done, total });
  for (const w of work) {
    if (stopped()) { left.push(w); continue; }
    try {
      if (!w.pdf) {
        const c = await decodePhoto(w.file), file = await api('file', { sha: w.sha, name: w.file.name, kind: 'image', pages: 1 });
        await storePicture(c, grey(c), { batch, file }, 1, quick);
      } else {
        const doc = await w.open();
        for (const [i, no] of w.pages.entries()) {
          if (stopped()) { left.push({ ...w, pages: w.pages.slice(i) }); break; }
          try { await storePdfPage(doc, no, { batch, file: w.pdf }, quick); } catch (e) { problems.push(`${w.name}, page ${no}: ${e.message}`); }
          tell({ done: ++done, total });
        }
        continue;
      }
    } catch (e) { problems.push(`${w.file?.name ?? w.name}: ${e.message}`); }
    tell({ done: ++done, total });
  }
  await rest();
  return { problems, left };
}

async function storePdfPage(doc, no, ids, quick) {
  const text = doc.text(no), v = doc.size(no);
  // The start of the next page goes along, so a question that runs over the page break can be finished.
  if (await api('usable', { text })) return api('page', { ...ids, no, part: 0, mode: 'text', whole: true, text, next: no < doc.pages ? doc.text(no + 1).slice(0, 500) : null, lines: doc.lines(no), images: [await base64(await jpeg(doc.draw(no, 1000), .75))] });
  const c = doc.draw(no, v.w > v.h ? 2000 : 1500), g = grey(c);
  if (g.dark > .002) await storePicture(c, g, ids, no, quick); else await api('leaf', { file: ids.file, no });   // an empty page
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
