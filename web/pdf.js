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
