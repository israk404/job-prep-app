// Small helpers shared by all screens.
import { api } from './phone.js';

export const LETTERS = 'কখগঘঙচছজ';
export const STATE = { VERIFIED: 'Verified', AI_ANSWER: 'AI answer', NEEDS_REVIEW: 'AIs differ', INCOMPLETE: 'Part missing', NO_CORRECT_OPTION: 'No right option', WAITING: 'Not checked yet' };

export function h(tag, props, ...kids) {
  const [name, ...cls] = tag.split('.'), e = document.createElement(name || 'div');
  if (cls.length) e.className = cls.join(' ');
  if (props && (typeof props !== 'object' || props instanceof Node || Array.isArray(props))) { kids.unshift(props); props = null; }
  for (const [k, v] of Object.entries(props ?? {})) {
    if (v == null || v === false) continue;
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else if (k in e && k !== 'list' && typeof v !== 'string') e[k] = v; else e.setAttribute(k, v === true ? '' : v);
  }
  e.append(...kids.flat(9).filter(x => x != null && x !== false && x !== true));
  return e;
}
export const btn = (label, onclick, cls = '', more = {}) => h('button' + (cls ? '.' + cls : ''), { type: 'button', onclick, ...more }, label);

export const count = (n, one, many = one + 's') => `${n.toLocaleString('en')} ${n === 1 ? one : many}`;
export const money = x => x > 0 && x < .01 ? 'less than $0.01' : '$' + x.toFixed(2);
export const day = t => new Date(t).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
export const when = t => { const s = new Date(t).toLocaleTimeString('en', { hour: 'numeric', minute: '2-digit' }); return new Date(t).toDateString() === new Date().toDateString() ? 'today, ' + s : day(t) + ', ' + s; };
/** Days are numbered from 1970, as in the app's own code. */
export const dateOf = n => new Date(n * 86400000);
export const inDays = n => n <= 0 ? 'today' : n === 1 ? 'tomorrow' : n < 30 ? `in ${n} days` : n < 365 ? `in ${Math.round(n / 30.4)} ${Math.round(n / 30.4) === 1 ? 'month' : 'months'}` : `in ${(n / 365).toFixed(1).replace('.0', '')} years`;

const toast = document.getElementById('toast');
let toastTimer;
export function say(text, undo) {
  const t = toast, host = [...document.querySelectorAll('dialog[open]')].pop() ?? document.body;
  if (t.parentNode !== host) host.append(t);     // an open window would hide it otherwise
  t.replaceChildren(h('span', text), ...(undo ? [btn('Undo', () => { t.classList.remove('on'); undo(); })] : []));
  t.classList.add('on'); clearTimeout(toastTimer); toastTimer = setTimeout(() => t.classList.remove('on'), undo ? 7000 : 4200);
}
export const hush = () => toast.classList.remove('on');

/** Runs something from a button: no double taps, and problems are shown. */
export const act = (work, after) => async ev => { const b = ev?.currentTarget; if (b?.disabled) return; if (b) b.disabled = true; try { await work(ev); await after?.(); } catch (e) { say(e.message); } finally { if (b) b.disabled = false; } };

/** A question in a small window. buttons: [label, value, style]. */
export function ask(title, body, buttons) {
  return new Promise(done => {
    const d = h('dialog', { onclose: () => { d.remove(); done(d.returnValue || null); } }, h('h3', title), body && h('div', { style: 'margin-top:8px' }, body),
      h('div.actions', buttons.map(([label, value, cls]) => btn(label, () => d.close(value), cls))));
    document.body.append(d); d.showModal();
  });
}

/** The whole page a question came from, and the pages next to it in a PDF. A tap makes it larger. */
export function pageView(q) {
  const near = [q.before && { page: q.before, images: 1 }, { page: q.page, images: q.images }, q.after && { page: q.after, images: 1 }];
  let at = 1;
  const sheet = h('div.columns'), bar = h('div.photobar'), d = h('dialog.photo', { onclose: () => d.remove() }, h('div.roll', sheet), bar), roll = d.firstChild;
  const show = () => {
    const p = near[at];
    sheet.className = 'columns';
    sheet.replaceChildren(...Array.from({ length: p.images }, (_, i) => h('img', { src: `pictures/p${p.page}_${i}.jpg`, alt: p.images > 1 ? `Part ${i + 1} of the page` : 'The page' })));
    bar.replaceChildren(...[near.some((x, i) => x && i !== 1) && btn('‹', () => { at--; show(); }, '', { disabled: !near[at - 1], 'aria-label': 'Page before' }), btn('Close', () => d.close(), 'main'), near.some((x, i) => x && i !== 1) && btn('›', () => { at++; show(); }, '', { disabled: !near[at + 1], 'aria-label': 'Page after' })].filter(Boolean));
    roll.scrollTo(0, 0);
  };
  sheet.addEventListener('click', e => {
    const r = sheet.getBoundingClientRect(), x = (e.clientX - r.left) / r.width, y = (e.clientY - r.top) / r.height;
    sheet.classList.toggle('big');
    roll.scrollTo(x * sheet.offsetWidth - roll.clientWidth / 2, y * sheet.offsetHeight - roll.clientHeight / 2);
  });
  show(); document.body.append(d); d.showModal();
}
export const thumbs = (page, n) => page && n > 0 && h('div.thumbs', Array.from({ length: n }, (_, i) => btn(h('img', { src: `pictures/p${page}_${i}.jpg`, alt: '', loading: 'lazy' }), () => pageView({ page, images: n }), '', { 'aria-label': 'Open the page picture' })));

/** How much of the page's width to show: enough to read easily, never so little that the letters become huge. */
const across = (x0, x1) => { const w = Math.max(.62, x1 - x0 + .06); if (w > .8) return [0, 1]; const a = Math.min(1 - w, Math.max(0, x0 - .03)); return [a, a + w]; };

/** The part of the page where a question stands, drawn from the page's own picture. */
export function cutting(q, what = 'q') {
  const spots = q.place?.[what]?.length ? q.place[what] : null;
  if (!q.page || !q.images || !spots && what === 'x') return null;
  if (!spots) return h('div.cutting.whole', h('img', { src: `pictures/p${q.page}_0.jpg`, alt: 'The page this question came from', onclick: () => pageView(q) }));
  return h('div.cutting', spots.map(s => {
    const [i, y0, y1, x0 = 0, x1 = 1] = s;
    const img = h('img', { src: `pictures/p${q.page}_${i}.jpg`, alt: what === 'x' ? 'The printed explanation' : 'This question on its page' }), box = h('div.cut', { onclick: () => pageView(q) }, img);
    img.addEventListener('error', () => box.replaceChildren(h('p.gone', 'This picture is not on the phone. Backups hold the questions, not the page pictures.')));
    img.addEventListener('load', () => {
      const W = img.naturalWidth, H = img.naturalHeight, wide = across(x0, x1), room = 16 / H, top = Math.max(0, y0 - room), end = Math.min(1, y1 + room), k = 1 / (wide[1] - wide[0]);
      box.style.aspectRatio = `${(wide[1] - wide[0]) * W} / ${(end - top) * H}`;
      img.style.width = k * 100 + '%'; img.style.left = -wide[0] * k * 100 + '%';
      img.style.top = 0; img.style.transform = `translateY(${-top * 100}%)`;
    });
    return box;
  }));
}

/** Which company an AI comes from, by its model's name. */
export const maker = m => /gemini|google|gemma/i.test(m) ? 'Gemini' : /gpt|openai/i.test(m) ? 'GPT' : /claude|anthropic/i.test(m) ? 'Claude' : m.split('/').pop();
export const list = a => a.length < 2 ? a.join('') : a.slice(0, -1).join(', ') + ' and ' + a.at(-1);

export const field = (label, input) => h('label', label, input);
export const filePicker = (accept, multiple, use) => h('input', { type: 'file', accept, multiple, onchange: async e => { const f = [...e.target.files]; e.target.value = ''; if (f.length) await act(() => use(f))(); } });
export const grow = t => { const fit = () => { t.style.height = 'auto'; t.style.height = t.scrollHeight + 2 + 'px'; }; t.addEventListener('input', fit); requestAnimationFrame(fit); return t; };

export const longOptions = o => o.some(x => x.length > 17);
export const letters = (options, right) => h('ul.opts' + (longOptions(options) ? '.long' : ''), options.map((x, i) => h('li.opt' + (i === right ? '.right' : ''), h('span.dot', LETTERS[i] ?? '?'), h('span', x || '(missing)'))));
export const stateOf = q => q.checked || q.kind === 'written' ? q.status : 'WAITING';

/** Underlines words that no other reading could confirm: strongly when the word list does not know them either. */
export function doubtful(text, words, unknown = words) {
  if (!words?.length) return [text];
  const same = s => s.normalize('NFD').replace(/[\u200c\u200d]/g, '');
  return text.split(/([\u0980-\u09ff\u200c\u200d]+)/).map(w => words.includes(same(w)) ? h(unknown.includes(same(w)) ? 'mark' : 'mark.light', w) : w);
}
/** Underlines the words of [text] that [other] does not have. */
export function differences(text, other) {
  const words = new Set(other.normalize('NFC').split(/[\s,.;:?!।()‘’'"–-]+/));
  return text.normalize('NFC').split(/([\s,.;:?!।()‘’'"–-]+)/).map(w => w.trim() && !/^[\s,.;:?!।()‘’'"–-]+$/.test(w) && !words.has(w) ? h('mark', w) : w);
}

// ---- the import's progress, shown on several screens ----

const NAME = { 'Reading pages': 'pages', 'Reading pictures again': 'questions', 'Checking answers': 'questions', 'Sorting by subject': 'questions' };
const open = j => [j.queued && `${count(j.queued, 'page')} to read`, j.looks && `${count(j.looks, 'picture')} to read again`, j.unchecked && `${count(j.unchecked, 'question')} to check`, j.unsorted && `${count(j.unsorted, 'question')} without a subject`].filter(Boolean).join(', ');
/** A finished run is shown until it was closed, or until the person went on with the review. */
const sign = j => [j.added, j.known, j.message, j.next?.id, j.next?.left].join();
let latest = '', closed = '';
addEventListener('desk', () => { closed = latest; });
/** True when the AI has something to do, or just did something worth showing. */
export const busy = j => j.running || j.queued || j.looks || j.unchecked || j.unsorted || !!j.stage && sign(j) !== closed;
let watching = null, pausing = false;
/** A block that follows the running work. done() is called once it ends. */
export function jobCard(first, done) {
  const box = h('section.job');
  const go = label => btn(label, act(async () => { draw(await api('start')); follow(); }));
  const draw = j => {
    const left = j.queued || j.unchecked || j.looks || j.unsorted;
    latest = j.running ? '' : sign(j);
    if (!j.running) pausing = false;
    if (!j.running && left && !j.message && !j.added && !j.known) return box.replaceChildren(h('div.row', h('span.soft', open(j)), go(j.queued || j.unchecked || j.looks ? 'Start the AI' : 'Sort them')));
    box.replaceChildren(...[
      h('div.row', h('h3', j.running ? j.stage : left ? j.stage === 'Paused' ? 'Paused' : 'Work is waiting' : 'Finished'), !j.running && !left && btn('✕', () => { closed = sign(j); box.remove(); }, 'plain', { 'aria-label': 'Close' })),
      j.running && j.total > 0 && h('div.meter', h('i', { style: `width:${100 * j.done / j.total}%` })),
      j.running && j.total > 0 && h('p.soft.num', `${j.done} of ${j.total} ${NAME[j.stage] ?? ''}`),
      !j.running && left > 0 && h('p.soft', open(j)),
      (j.added > 0 || j.known > 0) && h('p', [j.added > 0 && count(j.added, 'new question'), j.known > 0 && `${j.known} already in your bank`].filter(Boolean).join(', ')),
      j.message && h('p', { style: 'white-space:pre-line' }, j.message),
      j.running ? btn(pausing ? 'Pausing after this step…' : 'Pause', act(async () => { pausing = true; draw(await api('pause')); }), '', { disabled: pausing })
        : j.trouble === 'NO_MODEL' ? h('div.actions', btn('Update the AI models', () => location.hash = 'settings/aiupdate', 'main'), left ? go('Try again') : null)
        : ['NO_KEY', 'BAD_KEY'].includes(j.trouble) ? h('div.actions', btn('Open AI keys', () => location.hash = 'settings/ai', 'main'), left ? go('Try again') : null)
        : left ? go('Continue') : null,
      !j.running && !left && j.next && [h('p.soft', `${j.next.name} has ${count(j.next.left, 'page')} left.`), btn('Do the next pages', () => location.hash = 'pdf/' + j.next.id)]
    ].flat().filter(Boolean));
  };
  async function follow() {
    const me = watching = {};
    try { while (watching === me) { const j = await api('status'); if (watching !== me) return; draw(j); if (!j.running) { if (box.isConnected) done?.(); return; } await new Promise(r => setTimeout(r, 900)); if (!box.isConnected) return; } } catch (e) { say(e.message); }
  }
  draw(first); if (first.running) setTimeout(follow, 300);
  return box;
}

/** A row of answer circles that fills up as the work is done, like an answer sheet. */
export function sheetRow(done, target, most = 15) {
  const n = Math.min(target, most), full = target ? Math.min(n, Math.floor(done / target * n + 1e-9)) : 0;
  return h('span.circles', { role: 'img', 'aria-label': `${done} of ${target} done` }, Array.from({ length: n }, (_, i) => h('i' + (i < full ? '.on' : ''))));
}
