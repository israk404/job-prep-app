// Gets photos and PDF pages ready on the phone itself: cutting, offline reading, comparing. No AI is used here.
import { api, base64 } from './phone.js';
import { openPdf } from './pdf.js';

const MANY = 12;            // above this, only part of each page is read offline, to save time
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
  const mine = r.busy.then(() => r.w.recognize(canvas)).then(x => x.data.text);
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

/** Cuts one picture into pages and columns, reads it offline, and stores it. */
async function storePicture(source, g, ids, no, quick) {
  const cuts = await api('cut', { w: g.w, h: g.h, gray: await base64(new Blob([g.bytes])) });
  for (let p = 0; p < cuts.length; p++) {
    const columns = cuts[p].columns.map(b => part(source, b));
    const toRead = quick ? [part(columns[0], [0, .08, 1, .45])] : columns;
    const text = (await Promise.all(toRead.map(c => readOffline(part(c, [0, 0, 1, 1], Math.min(1400, Math.max(1100, c.width))))))).join('\n');
    await api('page', { ...ids, no, part: p, mode: 'image', whole: !quick, text, images: await Promise.all(columns.map(async c => base64(await jpeg(c)))) });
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

/** files: [{file, sha}]. Calls tell({done, total}) as pages get ready. Returns problems, one line each. */
export async function prepare(files, tell, stopped) {
  const problems = [], opened = [];
  let total = 0;
  for (const f of files) {
    const pdf = f.file.type === 'application/pdf' || /\.pdf$/i.test(f.file.name);
    if (!pdf) { opened.push({ ...f, count: 1 }); total++; continue; }
    try { const doc = await openPdf(new Uint8Array(await f.file.arrayBuffer())); opened.push({ ...f, doc, count: doc.pages }); total += doc.pages; }
    catch (e) { problems.push(e.message === 'locked' ? `${f.file.name} is locked with a password.` : e.message === 'damaged' ? `${f.file.name} could not be opened.` : `${f.file.name}: ${e.message}`); }
  }
  if (!total) return problems;
  const quick = total > MANY, batch = await api('batch');
  let done = 0;
  tell({ done, total });
  for (const f of opened) {
    const file = await api('file', { sha: f.sha, name: f.file.name, kind: f.doc ? 'pdf' : 'image', pages: f.count }), ids = { batch, file };
    for (let no = 1; no <= f.count && !stopped(); no++) {
      try {
        if (!f.doc) { const c = await decodePhoto(f.file); await storePicture(c, grey(c), ids, no, quick); }
        else {
          const text = f.doc.text(no), v = f.doc.size(no);
          if (await api('usable', { text })) await api('page', { ...ids, no, part: 0, mode: 'text', whole: true, text, images: [await base64(await jpeg(f.doc.draw(no, 1000), .75))] });
          else {
            const c = f.doc.draw(no, v.w > v.h ? 2000 : 1500), g = grey(c);
            if (g.dark > .002) await storePicture(c, g, ids, no, quick);   // empty pages are left out
          }
        }
      } catch (e) { problems.push(`${f.file.name}${f.doc ? ', page ' + no : ''}: ${e.message}`); }
      tell({ done: ++done, total });
    }
    f.doc?.close();
  }
  await rest();
  return problems;
}
