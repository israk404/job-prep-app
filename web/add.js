// Adding photos, PDFs and texts. The person says what they become and which exam they are from. The rest happens in the background.
import { api, device, base64, onPhone } from './phone.js';
import { sha256, thumb } from './prepare.js';
import { openPdf } from './pdf.js';
import { examField } from './exam.js';
import { viewer, image } from './viewer.js';
import { h, btn, act, ask, say, count, money, day, field, filePicker, jobCard, busy, grow, pageView } from './ui.js';

let goTo = () => {};
let getting = null;      // a PDF that is being taken over right now
let problems = [];
let photos = [];         // chosen photos that wait for Start: {file, sha, name, id, picture, saving}
let written = '';        // a text that is not added yet
export const preparing = () => !!getting;

const bare = name => name.replace(/\.pdf$/i, '');
const isPdf = f => f.type === 'application/pdf' || /\.pdf$/i.test(f.name);
const back = (to = 'add') => btn('‹ Back', () => location.hash = to, 'plain back');

// ---- the first page ----

const ICON = { photo: 'M4 5h16v14H4zM8.5 10a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3zM4 16l5-5 4 4 3-3 4 4', camera: 'M3 8h4l2-3h6l2 3h4v11H3zM12 17a4 4 0 1 0 0-8 4 4 0 0 0 0 8z', pdf: 'M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6', text: 'M5 6h14M5 11h14M5 16h9' };
const icon = name => { const s = h('span.icon'); s.innerHTML = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${ICON[name]}"/></svg>`; return s; };

export async function add(go, page) {
  goTo = go;
  if (getting) return [h('h1', getting.title), getting.box];
  if (page === 'photos' && photos.length) return photosPage();
  if (page === 'text') return textPage();
  if (page === 'left') return leftPage(() => go(true));
  const [s, papers] = await Promise.all([api('status'), api('pdfs')]);
  const tile = (name, title, sub, input) => h(input ? 'label.tile' : 'button.tile', input ? null : { type: 'button', onclick: () => location.hash = 'add/' + name }, icon(name), h('b', title), h('span.small.soft', sub), input);
  const shoot = h('input', { type: 'file', accept: 'image/*', capture: 'environment', onchange: async e => { const f = [...e.target.files]; e.target.value = ''; if (f.length) await act(() => take(f))(); } });
  const line = (label, side, to) => btn([h('span', label), h('span.soft.num', side)], () => location.hash = to, 'folder');
  const left = [photos.length > 0 && line('Photos you have chosen', `${photos.length}, not started`, 'add/photos'), s.undecided > 0 && line('Pages you may already have', `${s.undecided}, not read`, 'add/left'), s.omitted > 0 && line('Questions that were left out', `on ${count(s.omitted, 'page')}`, 'add/left'), s.failed > 0 && line('Pages that could not be read', String(s.failed), 'add/left')].filter(Boolean);
  return [h('h1', 'Add'),
    h('div.tiles', tile('photo', 'Photos', 'Pages, screenshots', filePicker('image/*', true, take)), tile('camera', 'Camera', 'Take a photo now', shoot), tile('pdf', 'PDF', 'Whole or in parts', filePicker('application/pdf', true, take)), tile('text', 'Text', 'Write or paste')),
    problems.length > 0 && h('div.note.warn', h('b', 'Some files had problems'), problems.map(p => h('p.small', p))),
    busy(s) && jobCard(s, () => goTo(true)), left.length > 0 && h('nav.more', left),
    h('nav.more', { 'aria-label': 'More to add' }, line('Current affairs', 'from the web', 'news')),
    papers.length > 0 && [h('h2', 'PDFs with pages left'), h('div.lines', papers.map(p => btn([h('span.grow', bare(p.name), h('div.meter', h('i', { style: `width:${100 * p.done / p.pages}%` }))), h('span.soft.num', `${p.done} of ${p.pages}`)], () => location.hash = 'pdf/' + p.id, 'folder')))],
    h('p.small.soft', { style: 'margin-top:22px' }, 'You choose what it becomes: MCQ, written questions, notes or words. Everything waits in Review for your approval. In other apps, share a photo, a PDF or some text with Job Prep.')];
}

/** Files from the phone, the camera or another app. */
export async function take(files) {
  problems = [];
  const pictures = files.filter(f => !isPdf(f)), papers = [];
  if (pictures.length) await takePhotos(pictures);
  for (const file of files.filter(isPdf)) {
    const fill = h('i', { style: 'width:4%' });
    getting = { title: 'Opening the PDF', box: h('div.card', h('p', file.name), h('div.meter', fill), h('p.soft.small', 'The app keeps a copy until all pages are done, so you can go on at any time.')) };
    await goTo();
    try { papers.push(await takePdf(file, x => { fill.style.width = 4 + 96 * x + '%'; })); } catch (e) { problems.push(`${file.name}: ${e.message}`); }
    getting = null;
  }
  const to = photos.length && pictures.length ? 'add/photos' : papers.length === 1 ? 'pdf/' + papers[0].id : 'add';
  if (location.hash === '#' + to) await goTo(); else location.hash = to;
}

// ---- what shall it become? ----

const SAYS = {
  mcq: s => s === 'text' ? 'MCQ: questions with options are copied. From any other text the AI makes some.' : 'MCQ: questions are copied exactly as printed.',
  written: () => 'Written: questions without options. The AI writes an easy, full answer.',
  note: () => 'Note: easy lines with the key words hidden. The AI adds what exams often ask with it.',
  word: () => 'Words: one card for each, with meaning, synonyms, opposite and an example.'
};
/** What the person chose last, for each source, until the app is closed. */
const wishes = {};
const wishOf = (source, last) => ({ makes: new Set(last?.makes ?? (source === 'text' ? ['note'] : ['mcq', 'written'])), way: last?.way && last.way !== 'find' ? last.way : null, exam: last?.exam ? { ...last.exam } : null, single: last?.single ?? true, low: '', high: '', wish: last?.wish ?? '' });

/**
 * The questions every import begins with. source: photo, pdf or text. key: under which name the choice is kept.
 * size() gives {pages, questions, images, letters, unknown}. begin(wish) hands the files over.
 */
function wishForm({ source, key, last, size, begin, ready = () => true }) {
  const w = wishes[key] ??= wishOf(source, last), says = h('div.says-lines'), sum = h('p.num'), start = btn('Start', null, 'main.wide');
  const chips = h('div.chips.wrap.makes', { role: 'group', 'aria-label': 'What it becomes' }), exam = h('div'), more = h('div');
  const questions = () => w.makes.has('mcq') || w.makes.has('written');
  const drawChips = () => {
    chips.replaceChildren(...['mcq', 'written', 'note', 'word'].map(k => btn({ mcq: 'MCQ', written: 'Written', note: 'Note', word: 'Words' }[k], () => { w.makes.has(k) ? w.makes.delete(k) : w.makes.add(k); drawChips(); update(); }, 'chip', { 'aria-pressed': String(w.makes.has(k)) })));
    says.replaceChildren(...Object.keys(SAYS).filter(k => w.makes.has(k)).map(k => h('p.small.soft', SAYS[k](source))), ...(source !== 'text' && w.way === 'none' && questions() ? [h('p.small.soft', 'If a page shows no question, the AI makes some from it.')] : []));
    exam.hidden = more.hidden = !questions();
  };
  const single = h('input', { type: 'checkbox', checked: w.single, onchange: () => { w.single = single.checked; } }), only = h('label.tick', single, h('span', 'Only this exam', h('br'), h('span.small.soft', 'Questions of other exams on the pages are left out.')));
  const tip = h('p.small.soft'), num = (k, label) => h('input', { type: 'number', inputmode: 'numeric', min: 1, value: w[k], 'aria-label': label, placeholder: k === 'low' ? '1' : '100', oninput: e => { w[k] = e.target.value; update(); } });
  const examChanged = () => { only.hidden = w.way !== 'one'; tip.textContent = w.way ? '' : source === 'text' ? 'Only if it comes from an exam.' : 'Left empty, the app looks for the name on the pages.'; tip.hidden = !!w.way; drawChips(); };
  exam.append(examField(w, { empty: source === 'text' ? 'Not from an exam' : 'Choose the exam', changed: () => { examChanged(); update(); } }), tip, only);
  more.append(h('div.numbers', h('span', 'Question numbers'), num('low', 'From question'), h('span', 'to'), num('high', 'To question')));
  const tell = grow(h('textarea.tell', { rows: 1, placeholder: source === 'text' ? 'For example: only the dates' : 'For example: only 1 to 100, skip the other year', oninput: () => { w.wish = tell.value; } })); tell.value = w.wish;
  let turn = 0;
  const update = async () => {
    const mine = ++turn, s = size(), cards = !questions();
    start.disabled = !w.makes.size || !ready() || !s.pages;
    if (!w.makes.size) return sum.textContent = 'Choose at least one.';
    if (!s.pages) return sum.textContent = '';
    const e = await api('estimate', { questions: Math.max(1, Math.round(cards ? s.pages * 5 : s.questions || s.pages * 15)), images: s.images, letters: s.letters ?? 0, make: cards || w.way === 'none' || source === 'text', write: w.makes.has('written') && !w.makes.has('mcq') }).catch(() => null);
    if (mine !== turn || !e) return;
    w.estimate = e;
    const much = !cards && source !== 'text' && `About ${count(Math.max(1, Math.round(s.questions || s.pages * 15)), 'question')}`, cost = !e.hasKey ? '' : e.free ? 'free with your Gemini key' : e.cost < .01 ? 'less than $0.01' : `about ${money(e.cost)}`;
    sum.textContent = [much, cost].filter(Boolean).join(', ').replace(/^./, c => c.toUpperCase()) + (much || cost ? '.' : '');
  };
  start.addEventListener('click', act(async () => {
    if (w.estimate && !w.estimate.hasKey) { location.hash = 'settings/ai'; throw new Error('Add an AI key first. What you chose is kept.'); }
    const was = start.textContent; start.textContent = 'One moment…';
    try {
      const went = await begin({ makes: [...w.makes], way: questions() ? w.way ?? (source === 'text' ? 'none' : 'find') : 'none', exam: w.exam, single: w.single, low: questions() ? w.low : '', high: questions() ? w.high : '', wish: w.wish });
      if (went === false) return;
      // The exam stays chosen for the next pages, the numbers and the words for the AI do not.
      wishes[key] = { ...w, low: '', high: '', wish: source === 'pdf' ? w.wish : '' };
      await api('start');
    } finally { start.textContent = was; }
    if (location.hash === '#add') await goTo(); else location.hash = 'add';
    say('Started. You can close the app.');
  }));
  drawChips(); examChanged(); update();
  return { update, view: [h('h2', 'What shall it become?'), chips, says, exam, more, h('label', { style: 'margin-top:18px' }, 'Tell the AI (optional)', tell), h('div.startrow', sum, start)] };
}

// ---- photos ----

let line = Promise.resolve();
/** Copies a file into the app, piece by piece. */
async function keep(id, file, tell = () => {}) {
  const STEP = 1 << 20;
  for (let at = 0; at < file.size; at += STEP) { tell(at / file.size); await api('pdfPart', { id, at, data: await base64(file.slice(at, at + STEP)), last: at + STEP >= file.size }); }
}

async function takePhotos(files) {
  const had = [], fresh = [];
  for (const file of files) {
    const sha = await sha256(await file.arrayBuffer());
    if ([...photos, ...had, ...fresh].some(x => x.sha === sha)) continue;
    const picture = await thumb(file).catch(() => null);
    if (!picture) { problems.push(`${file.name} could not be opened as a picture.`); continue; }
    const known = await api('known', { sha });
    (known ? had : fresh).push({ file, sha, name: file.name, picture, known });
  }
  if (had.length) {
    const lines = had.slice(0, 4).map(k => `${k.name}: ${count(k.known.questions, 'question')}, added ${day(k.known.time)}`).join('\n') + (had.length > 4 ? `\nand ${had.length - 4} more` : '');
    const a = await ask(had.length === 1 ? 'You already added this photo' : `You already added ${had.length} of these photos`, h('span', { style: 'white-space:pre-line' }, lines), [['Leave out', 'no', 'main'], ['Add again anyway', 'yes']]);
    if (a === 'yes') fresh.push(...had);
  }
  for (const p of fresh) { photos.push(p); store(p); }
}
/** Photos are copied into the app one after the other while the person fills in the form, so nothing is lost when the app closes after Start. */
function store(p) {
  p.saving = line = line.catch(() => {}).then(async () => { p.id ??= await api('file', { sha: p.sha, name: p.name, kind: 'image', pages: 1 }); await keep(p.id, p.file); p.file = null; });
  p.saving.catch(() => {});
  return p.saving;
}

function photosPage() {
  const strip = h('div.strip'), title = h('h1'), more = h('label.add', '+', filePicker('image/*', true, take));
  more.setAttribute('aria-label', 'More photos');
  const form = wishForm({
    source: 'photo', key: 'photo', size: () => ({ pages: photos.length, questions: photos.length * 20, images: photos.length * 2 }),
    begin: async w => { for (const p of photos) await p.saving.catch(() => store(p)); await api('add', { ...w, items: photos.map(p => ({ file: p.id, anyway: !!p.known })) }); photos.forEach(p => URL.revokeObjectURL(p.picture)); photos = []; }
  });
  const takeOut = p => { photos = photos.filter(x => x !== p); if (photos.length) { draw(); form.update(); } else location.hash = 'add'; };
  const large = () => photos.map((p, i) => ({ label: `${i + 1} of ${photos.length}`, make: () => original(p) }));
  const open = p => {
    const v = viewer(large(), photos.indexOf(p), { foot: i => btn('Take out', () => { takeOut(photos[i]); v.show(large(), i); }) });
  };
  const draw = () => {
    title.textContent = count(photos.length, 'photo');
    strip.replaceChildren(...photos.map(p => h('div', h('img', { src: p.picture, alt: `Open ${p.name}`, role: 'button', tabIndex: 0, onclick: () => open(p), onkeydown: e => { if (e.key === 'Enter') open(p); } }), btn('✕', () => takeOut(p), '', { 'aria-label': `Take out ${p.name}` }))), more);
  };
  draw();
  return [back(), title, strip, h('p.small.soft', 'Tap a photo to see it large.'), form.view];
}
/** The photo itself: from the file as long as it is copied, then from the app's own copy. */
async function original(p) {
  if (!p.file) return image(`papers/${p.id}.img`, p.name);
  const url = URL.createObjectURL(p.file);
  try { return await image(url, p.name); } finally { URL.revokeObjectURL(url); }
}

// ---- a text ----

function textPage() {
  const text = grow(h('textarea.own', { rows: 5, placeholder: 'A good line, a paragraph, a list of words, or only a question: the AI answers it', 'aria-label': 'Your text' })); text.value = written;
  const letters = () => text.value.trim().length;
  const form = wishForm({
    source: 'text', key: 'text', ready: () => letters() > 1, size: () => ({ pages: letters() > 1 ? 1 : 0, questions: Math.max(3, letters() / 250), images: 0, letters: letters() }),
    begin: async w => {
      let r = await api('addText', { ...w, text: text.value });
      if (r.had) {
        if (await ask('You already added this text', `On ${day(r.had)}, for the same purpose.`, [['Leave it', '', 'main'], ['Add again anyway', 'yes']]) !== 'yes') return false;
        r = await api('addText', { ...w, text: text.value, anyway: true });
      }
      written = '';
    }
  });
  text.addEventListener('input', () => { written = text.value; form.update(); });
  const paste = btn('Paste', act(async () => {
    const t = onPhone ? await device('paste') : await navigator.clipboard.readText();
    if (!t?.trim()) throw new Error('Nothing is copied yet.');
    text.value = (text.value.trim() ? text.value.trimEnd() + '\n' : '') + t; text.dispatchEvent(new Event('input'));
  }), 'plain');
  return [back(), h('div.row', h('h1', 'Text'), paste), text, form.view];
}

// ---- PDFs in parts ----

const held = { id: null, doc: null };
function hold(id, doc) { if (held.doc && held.doc !== doc) held.doc.close(); held.id = id; held.doc = doc; return doc; }
async function docOf(id) {
  if (held.id === id) return held.doc;
  const r = await fetch(`papers/${id}.pdf`);
  if (!r.ok) throw new Error('Choose this PDF again.');
  return hold(id, await openPdf(new Uint8Array(await r.arrayBuffer())));
}

/** Takes a PDF into the app: it is known by its content, and a copy is kept until its pages are done. */
async function takePdf(file, tell) {
  const bytes = new Uint8Array(await file.arrayBuffer()), sha = await sha256(bytes);
  const doc = await openPdf(bytes).catch(e => { throw new Error(e.message === 'locked' ? 'It is locked with a password.' : e.message === 'damaged' ? 'It could not be opened.' : e.message); });
  const p = await api('pdf', { sha, name: file.name, pages: doc.pages });
  hold(p.id, doc);
  if (!p.kept) await keep(p.id, file, tell).catch(e => { throw new Error(`It could not be kept in the app. ${e.message}`); });
  return p;
}

/** 11, 12, 13, 20 becomes "11 to 13 and 20". */
function spans(pages) {
  const out = [];
  for (const n of pages) { const l = out.at(-1); if (l && l[1] === n - 1) l[1] = n; else out.push([n, n]); }
  const said = out.map(([a, b]) => a === b ? String(a) : `${a} to ${b}`);
  return said.length > 4 ? `${said.slice(0, 3).join(', ')} and more` : said.length < 2 ? said.join('') : said.slice(0, -1).join(', ') + ' and ' + said.at(-1);
}

const SMALL = 12;        // a PDF with no more pages than this is offered as a whole
let part = 10;
/** One PDF: what is done, which pages come next, and what they become. */
export async function pdf(go, id) {
  goTo = go;
  if (getting) return [h('h1', getting.title), getting.box];
  const p = await api('pdfInfo', { id: +id }), marks = [...p.marks], left = marks.flatMap((m, i) => m === '-' ? [i + 1] : []), queue = marks.filter(m => m === 'q').length;
  const head = [back(), h('h1', bare(p.name)), h('div.meter', h('i', { style: `width:${100 * p.done / p.pages}%` })),
    h('p.soft', left.length || queue ? `${p.done} of ${p.pages} pages done` : `All ${p.pages} pages are done`, p.questions > 0 && `, ${count(p.questions, 'question')} found`), queue > 0 && h('p.soft', `${count(queue, 'page')} ${queue === 1 ? 'waits' : 'wait'} to be read.`)];
  if (!p.kept) return [head, h('p', left.length ? 'The PDF itself is not in the app any more. Choose it once more to go on with the other pages.' : 'To read some pages again, choose the PDF once more.'), h('label.button.wide', 'Choose this PDF again', filePicker('application/pdf', false, async ([f]) => {
    const q = await takePdf(f, () => {});
    if (q.id !== p.id) { say('This is another PDF.'); location.hash = 'pdf/' + q.id; } else await go(true);
  }))];

  const all = left.length <= SMALL;
  let chosen = new Set(left.slice(0, part === 0 || all ? left.length : part)), turn = 0, found = 0, blind = 0;
  const known = new Map(), seg = h('div.seg'), sum = h('p.pages'), guess = h('p.soft.small'), map = h('div.leaves');
  const from = h('input', { type: 'number', inputmode: 'numeric', min: 1, max: p.pages, 'aria-label': 'From page' }), to = h('input', { type: 'number', inputmode: 'numeric', min: 1, max: p.pages, 'aria-label': 'To page' });
  const sizes = [...[10, 25, 50].filter(n => n < left.length), 0];
  const pages = () => [...chosen].sort((a, b) => a - b);
  const form = wishForm({
    source: 'pdf', key: 'pdf' + p.id, last: p.last, size: () => ({ pages: chosen.size, questions: found + blind * (p.perPage ?? 12), images: chosen.size }),
    begin: async w => { await api('add', { ...w, items: [{ file: p.id, pages: pages() }] }); hold(null, null); }
  });
  const update = (by, typed) => {
    const list = pages();
    seg.replaceChildren(...sizes.map(n => btn(n ? String(n) : `All ${left.length}`, () => { part = n; chosen = new Set(left.slice(0, n || left.length)); update(n); }, '', { 'aria-pressed': String(by === n) })));
    if (!typed) { from.value = list[0] ?? ''; to.value = list.at(-1) ?? ''; }
    sum.textContent = list.length ? `Page${list.length > 1 ? 's' : ''} ${spans(list)}` : 'No page is chosen.';
    [...map.children].forEach((b, i) => b.setAttribute('aria-pressed', String(chosen.has(i + 1))));
    estimate(list);
  };
  /** Counts the questions in the PDF's own text; for scanned pages the usual number per page is taken. */
  const estimate = async list => {
    const mine = ++turn; let n = 0, scans = 0;
    guess.textContent = '';
    try {
      const doc = await docOf(p.id);
      for (const no of list) {
        if (mine !== turn) return;
        if (!known.has(no)) { known.set(no, (await api('guess', { texts: [doc.text(no)] }))[0]); await new Promise(r => setTimeout(r)); }
        n += known.get(no); if (!known.get(no)) scans++;
      }
    } catch { scans = list.length; }
    if (mine !== turn) return;
    found = n; blind = scans; form.update();
    if (scans > list.length / 2 && list.length) guess.textContent = 'These pages are pictures. Your phone reads them itself before the AI does.';
  };
  const range = () => { const a = +from.value, b = +to.value || a; if (!a) return; const every = Array.from({ length: Math.max(0, Math.min(b, p.pages) - a + 1) }, (_, i) => a + i), fresh = every.filter(n => '-oef'.includes(marks[n - 1])); chosen = new Set(fresh.length ? fresh : every); update(null, true); };
  from.addEventListener('input', range); to.addEventListener('input', range);
  const LOOK = { d: 'done', w: 'waiting', q: 'waiting', f: 'failed', o: 'out', e: 'out', '-': '' }, SAY = { d: 'done', w: 'left out, you may have it', q: 'waiting to be read', f: 'could not be read', o: 'left out', e: 'empty', '-': 'not read yet' };
  map.append(...marks.map((m, i) => btn(String(i + 1), () => { chosen.has(i + 1) ? chosen.delete(i + 1) : chosen.add(i + 1); update(null); }, LOOK[m], { 'aria-label': `Page ${i + 1}, ${SAY[m]}` })));
  /** Every page of the PDF in large, beginning with the first that is chosen. Each can be taken or left out there. */
  const open = () => {
    const views = marks.map((m, i) => ({ label: `Page ${i + 1}`, make: async () => (await docOf(p.id)).draw(i + 1, 1400) }));
    viewer(views, (pages()[0] ?? left[0] ?? 1) - 1, {
      foot: i => { const c = h('input', { type: 'checkbox', checked: chosen.has(i + 1), onchange: () => { c.checked ? chosen.add(i + 1) : chosen.delete(i + 1); } }); return h('label.tick', c, h('span', 'Read this page', LOOK[marks[i]] && h('span.small', ` (${SAY[marks[i]]})`))); },
      closed: () => update(null)
    });
  };
  update(left.length ? all ? 0 : sizes.includes(part) ? part : sizes[0] : null);
  return [head, left.length > 0 && [h('h2', 'Which pages now?'), sizes.length > 1 && seg], h('div', h('div.row', sum, btn('See the pages', open, 'plain')), guess),
    h('details', { open: !left.length }, h('summary', 'Choose the pages yourself'), h('div.two', field('From page', from), field('To page', to)), h('p.small.soft', { style: 'margin-top:14px' }, 'Or tap single pages. Dark: done. Dashed: left out or empty.'), map),
    form.view,
    left.length > 0 && btn('I do not need the other pages', act(async () => { if (await ask('Finish this PDF?', `The other ${count(left.length, 'page')} will not be asked for again. What was read stays in the app.`, [['Finish it', 'yes', 'main'], ['Cancel', '']]) !== 'yes') return; await api('pdfForget', { id: p.id }); if (held.id === p.id) hold(null, null); location.hash = 'add'; }), 'plain quiet')];
}

// ---- what was left out, and what went wrong ----

const pageName = p => bare(p.name ?? 'A page') + (p.no != null ? `, page ${p.no}` : '');

async function leftPage(redo) {
  const [plan, omitted, failed] = await Promise.all([api('plan'), api('omitted'), api('failed')]);
  const restart = async () => { await api('start'); location.hash = 'add'; say('Started. You can close the app.'); };
  const twice = plan.pages.length > 0 && waitingView(plan, restart, redo);
  const files = new Map(), tidy = n => n.replace(/(\d+)\s*[-–]\s*(\d+)/g, (m, x, y) => x === y ? x : `${x} to ${y}`);
  for (const p of omitted) files.set(p.name, [...files.get(p.name) ?? [], p]);
  const out = omitted.length > 0 && [h('h2', 'Questions that were left out'), h('p.small.soft', 'As you wished, or because they belong to another exam. Bringing them back reads the page once more. Nothing is added twice.'),
    [...files].map(([name, pages]) => [h('h4', bare(name ?? 'A page')), h('div.lines', pages.map(p => h('div.omitted', h('div', p.no != null && h('b', p.to > p.no ? `Pages ${p.no} to ${p.to}` : `Page ${p.no}`), p.what.map(x => h('p.small', x.n && h('span.num', tidy(x.n) + ': '), tidy(x.why)))), btn('Bring back', act(async () => { await api('bringBack', { ids: [p.id] }); await restart(); })))))]),
    h('div.actions', omitted.length > 1 && btn('Bring all back', act(async () => { await api('bringBack', { ids: omitted.map(p => p.id) }); await restart(); })), btn('I do not need them', act(async () => { await api('omittedOk', { ids: omitted.map(p => p.id) }); }, redo), 'plain'))];
  const bad = failed.length > 0 && [h('h2', 'Pages that could not be read'), h('div.lines', failed.map(p => h('div.plainline', h('b', pageName(p)), h('br'), h('span.small.soft', p.problem)))),
    h('div.actions', btn('Try again', act(async () => { await api('retry'); await restart(); }), 'main'), btn('Leave them out', act(() => api('failedDrop'), redo), 'plain'))];
  return [back(), h('h1', 'Left out'), twice, out, bad, !twice && !out && !bad && h('p', 'Nothing is waiting here.')];
}

/** Pages that look like some in the bank cost nothing until the person wants them. */
function waitingView(plan, restart, redo) {
  const boxes = new Map(), total = h('p.num'), start = btn('', null, 'main.wide');
  const chosen = () => plan.pages.filter(p => boxes.get(p.id).checked);
  const update = () => {
    const c = chosen(), cost = c.reduce((a, p) => a + p.cost, 0), n = c.reduce((a, p) => a + p.questions, 0);
    const twice = c.some(p => p.match); total.textContent = c.length ? `About ${count(n, 'question')}, ` + (cost === 0 ? 'free with your Gemini key.' : cost < .01 ? 'less than $0.01.' : `about ${money(cost)}.`) : 'Tick a page to read it anyway.';
    start.textContent = c.length ? `Read ${count(c.length, 'page')}` + (twice ? ' anyway' : '') : 'Leave them all out';
    start.className = c.length ? 'main wide' : 'wide';
  };
  start.addEventListener('click', act(async () => {
    const c = chosen();
    if (c.length && !plan.hasKey) { location.hash = 'settings/ai'; throw new Error('Add an AI key first. Your pages are kept.'); }
    await api('decide', { read: c.map(p => p.id), skip: plan.pages.filter(p => !c.includes(p)).map(p => p.id) });
    if (c.length) await restart(); else await redo();
  }));
  const several = p => plan.pages.some(o => o !== p && o.file === p.file && o.no === p.no) || p.part > 0;
  const rows = plan.pages.map(p => {
    const m = p.match, fresh = !m && !p.empty, c = h('input', { type: 'checkbox', checked: fresh, onchange: update }); boxes.set(p.id, c);
    const why = fresh ? `New, about ${count(p.questions, 'question')}` : !m ? 'Almost no text' : m.twin ? 'The same page is in this list already' : (m.known ? `${m.known} of about ${Math.max(m.known, p.questions)} questions are in your bank` : m.same ? 'Same page' : 'Looks like a page you have') + (m.where && m.where !== p.file ? `, ${m.where}` : '');
    return h('label.sheetline', p.images ? h('img', { src: `pictures/p${p.id}_0.jpg`, alt: 'See this page', loading: 'lazy', onclick: e => { e.preventDefault(); pageView({ page: p.id, images: p.images }); } }) : h('span.noimg'), h('span.grow', h('span', pageName(/\.pdf$/i.test(p.file) || p.no > 1 ? { name: p.file, no: p.no } : { name: p.file }) + (several(p) ? p.part ? ', right side' : ', left side' : '')), h('br'), h('span.small.soft', why)), c);
  });
  update();
  const news = plan.pages.some(p => !p.match && !p.empty);
  return [h('h2', news ? 'Pages that wait for you' : 'Pages you may already have'), h('p.small.soft', 'They were not read, so they cost nothing. If you read one you already have, only new questions and missing answers are added.'), h('div.card', rows), total, start];
}
