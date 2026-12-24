// Opens PDFs with PDFium, the reader inside Chrome: exact text where the file has it, and pictures of pages.
import { init } from './pdf/pdfium.js';

let engine = null;
async function pdfium() {
  engine ??= fetch('pdf/pdfium.wasm').then(r => r.arrayBuffer()).then(wasmBinary => init({ wasmBinary })).then(m => { m.PDFiumExt_Init(); return m; });
  return engine;
}

export async function openPdf(bytes) {
  const m = await pdfium(), heap = m.pdfium, { malloc, free } = heap.wasmExports, at = malloc(bytes.length);
  if (!at) throw new Error('This PDF is too large for the phone.');
  heap.HEAPU8.set(bytes, at);
  const doc = m.FPDF_LoadMemDocument(at, bytes.length, '');
  if (!doc) { free(at); throw new Error(m.FPDF_GetLastError() === 4 ? 'locked' : 'damaged'); }

  function withPage(no, use) { const page = m.FPDF_LoadPage(doc, no - 1); if (!page) throw new Error('This page is damaged.'); try { return use(page); } finally { m.FPDF_ClosePage(page); } }

  return {
    pages: m.FPDF_GetPageCount(doc),
    size: no => withPage(no, p => ({ w: m.FPDF_GetPageWidthF(p), h: m.FPDF_GetPageHeightF(p) })),
    /** Bangla PDFs often get false spaces inside words. PDFium marks the spaces it guessed, so those can be dropped when real ones exist. */
    text: no => withPage(no, page => {
      const t = m.FPDFText_LoadPage(page);
      try {
        const n = m.FPDFText_CountChars(t), out = [];
        let real = 0, guessed = 0;
        for (let i = 0; i < n; i++) {
          const c = m.FPDFText_GetUnicode(t, i), g = c === 32 && m.FPDFText_IsGenerated(t, i) === 1;
          if (c === 32) g ? guessed++ : real++;
          out.push(g ? null : c === 0xfffe || c === 0 ? '\n' : String.fromCodePoint(c));
        }
        const drop = real > guessed * .2;
        return out.map(c => c ?? (drop ? '' : ' ')).join('').replace(/\r\n?/g, '\n');
      } finally { m.FPDFText_ClosePage(t); }
    }),
    /** Printed lines with their boxes, as fractions of the page: [0, left, top, right, bottom, text]. */
    lines: no => withPage(no, page => {
      const t = m.FPDFText_LoadPage(page), W = m.FPDF_GetPageWidthF(page), H = m.FPDF_GetPageHeightF(page), box = malloc(32);
      try {
        const n = m.FPDFText_CountChars(t), out = [];
        let line = null;
        const close = () => { if (line?.text.trim() && line.x1 > line.x0) out.push([0, line.x0 / W, 1 - line.top / H, line.x1 / W, 1 - line.bottom / H, line.text.trim()]); line = null; };
        for (let i = 0; i < n; i++) {
          const c = m.FPDFText_GetUnicode(t, i);
          if (c === 10 || c === 13 || c === 0xfffe || c === 0) { close(); continue; }
          line ??= { x0: 1e9, x1: -1e9, top: -1e9, bottom: 1e9, text: '' };
          if (c === 32 && m.FPDFText_IsGenerated(t, i) === 1) continue;
          line.text += String.fromCodePoint(c);
          if (c > 32 && m.FPDFText_GetCharBox(t, i, box, box + 8, box + 16, box + 24)) {
            const [l, r, b, u] = [0, 8, 16, 24].map(k => heap.getValue(box + k, 'double'));
            if (r > l && u > b) { line.x0 = Math.min(line.x0, l); line.x1 = Math.max(line.x1, r); line.bottom = Math.min(line.bottom, b); line.top = Math.max(line.top, u); }
          }
        }
        close();
        return out.sort((a, b) => a[2] - b[2] || a[1] - b[1]).map(l => l.map((v, i) => i > 0 && i < 5 ? Math.round(v * 1e4) / 1e4 : v));
      } finally { free(box); m.FPDFText_ClosePage(t); }
    }),
    draw: (no, width) => withPage(no, page => {
      const k = width / m.FPDF_GetPageWidthF(page), w = Math.round(width), h = Math.max(1, Math.round(m.FPDF_GetPageHeightF(page) * k)), b = m.FPDFBitmap_Create(w, h, 0);
      try {
        m.FPDFBitmap_FillRect(b, 0, 0, w, h, 0xffffffff);
        m.FPDF_RenderPageBitmap(b, page, 0, 0, w, h, 0, 0x01 | 0x10);
        const from = m.FPDFBitmap_GetBuffer(b), stride = m.FPDFBitmap_GetStride(b), pixels = new Uint8ClampedArray(w * h * 4);
        for (let y = 0; y < h; y++) pixels.set(heap.HEAPU8.subarray(from + y * stride, from + y * stride + w * 4), y * w * 4);
        for (let i = 3; i < pixels.length; i += 4) pixels[i] = 255;
        const c = document.createElement('canvas'); c.width = w; c.height = h;
        c.getContext('2d').putImageData(new ImageData(pixels, w, h), 0, 0);
        return c;
      } finally { m.FPDFBitmap_Destroy(b); }
    }),
    close() { m.FPDF_CloseDocument(doc); free(at); }
  };
}
