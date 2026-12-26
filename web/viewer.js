// Pictures over the whole screen: swipe to the next one, enlarge with a tap or two fingers.
import { h, btn, say } from './ui.js';

const LARGE = 2.6, MOST = 7;
let told = false;

/**
 * views: [{ make, label }]. make() gives the picture, or a promise of it. Only the one on the screen and its neighbours are kept.
 * foot(i): more buttons for the picture on the screen. closed(i): called at the end, with the last one seen.
 */
export function viewer(views, at = 0, { foot = () => [], closed = () => {} } = {}) {
  const strip = h('div.slides'), bar = h('div.photobar'), d = h('dialog.photo', { onclose: () => { removeEventListener('resize', place); d.remove(); closed(at); } }, strip, bar);
  let slides = [], timer = 0;

  const slide = v => {
    const sheet = h('div.sheet'), box = h('div.slide', { 'aria-label': v.label }, sheet), s = { v, box, sheet, zoom: 1, full: false };
    let last = -1e9, pinch = null;
    const span = e => Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
    /** Enlarges, and keeps what lies under the finger where it is. */
    s.scale = (z, x, y) => {
      const a = sheet.getBoundingClientRect(), fx = (x - a.left) / a.width, fy = (y - a.top) / a.height;
      s.zoom = z; sheet.style.width = 100 * z + '%'; box.classList.toggle('big', z > 1);
      const b = sheet.getBoundingClientRect();
      box.scrollLeft += b.left + fx * b.width - x; box.scrollTop += b.top + fy * b.height - y;
    };
    // The second tap of a double tap is not a tap of its own.
    box.addEventListener('click', e => { if (e.timeStamp - last < 350) return; last = e.timeStamp; s.scale(s.zoom > 1 ? 1 : LARGE, e.clientX, e.clientY); });
    box.addEventListener('touchstart', e => { if (e.touches.length === 2) { e.preventDefault(); pinch = { span: span(e), zoom: s.zoom }; } }, { passive: false });
    box.addEventListener('touchmove', e => {
      if (!pinch || e.touches.length < 2) return;
      if (e.cancelable) e.preventDefault();
      s.scale(Math.min(MOST, Math.max(1, pinch.zoom * span(e) / pinch.span)), (e.touches[0].clientX + e.touches[1].clientX) / 2, (e.touches[0].clientY + e.touches[1].clientY) / 2);
    }, { passive: false });
    box.addEventListener('touchend', e => { if (e.touches.length < 2) pinch = null; });
    return s;
  };

  const fill = async s => {
    if (!s || s.full) return;
    s.full = true; s.sheet.replaceChildren(h('p.wait', 'Loading…'));
    await new Promise(r => setTimeout(r, 30));
    let picture;
    try { picture = s.full && await s.v.make(); } catch (e) { picture = h('p.wait', e.message || 'This picture could not be opened.'); }
    if (s.full && picture) s.sheet.replaceChildren(picture);
  };
  const empty = s => { if (s.zoom !== 1) { s.zoom = 1; s.sheet.style.width = ''; s.box.classList.remove('big'); s.box.scrollTo(0, 0); } };

  const settle = async () => {
    slides.forEach((s, i) => { if (i !== at) empty(s); if (Math.abs(i - at) > 1 && s.full) { s.full = false; s.sheet.replaceChildren(); } });
    draw();
    await fill(slides[at]); await fill(slides[at + 1]); await fill(slides[at - 1]);
  };
  const go = i => strip.scrollTo({ left: i * strip.clientWidth, behavior: 'smooth' });
  const place = () => { strip.scrollLeft = at * strip.clientWidth; };
  const draw = () => bar.replaceChildren(...[
    slides.length > 1 && h('div.row.steps', btn('‹', () => go(at - 1), '', { disabled: at === 0, 'aria-label': 'The one before' }), h('span.num', slides[at].v.label ?? `${at + 1} of ${slides.length}`), btn('›', () => go(at + 1), '', { disabled: at === slides.length - 1, 'aria-label': 'The next one' })),
    ...[foot(at)].flat(), btn('Close', () => d.close(), 'main')].filter(Boolean));
  strip.addEventListener('scroll', () => {
    const i = Math.max(0, Math.min(slides.length - 1, Math.round(strip.scrollLeft / strip.clientWidth)));
    if (i !== at) { at = i; draw(); clearTimeout(timer); timer = setTimeout(settle, 90); }
  });
  d.addEventListener('keydown', e => { if (e.key === 'ArrowRight') go(at + 1); if (e.key === 'ArrowLeft') go(at - 1); });

  const start = () => { slides = views.map(slide); strip.replaceChildren(...slides.map(s => s.box)); place(); settle(); };
  document.body.append(d); d.showModal(); start(); addEventListener('resize', place);
  if (!told) { told = true; say(views.length > 1 ? 'Swipe for the next one. Tap, or use two fingers, to enlarge.' : 'Tap, or use two fingers, to enlarge.'); }
  return {
    /** Shows other pictures in the same window. */
    show(list, i) { views = list; at = Math.max(0, Math.min(list.length - 1, i)); if (list.length) start(); else d.close(); }
  };
}

export const image = (src, alt = '') => new Promise((ok, no) => { const i = h('img', { alt, draggable: 'false' }); i.onload = () => ok(i); i.onerror = () => no(new Error('This picture is no longer on the phone.')); i.src = src; });

/** A page as it was printed: its pieces beside each other, all in the same size. */
export const pagePicture = async (page, images) => {
  const parts = await Promise.all(Array.from({ length: images }, (_, i) => image(`pictures/p${page}_${i}.jpg`, images > 1 ? `Part ${i + 1} of the page` : 'The page')));
  parts.forEach(p => { p.style.flexGrow = p.naturalWidth; });
  return h('div.columns', parts);
};
