// Adding photos and PDFs: the phone prepares the pages, then the person chooses what the AI may read.
import { api, device, base64 } from './phone.js';
import { prepare, sha256 } from './prepare.js';
import { openPdf } from './pdf.js';
import { h, btn, act, ask, say, count, money, day, field, filePicker, jobCard, busy } from './ui.js';

const SMALL = 10;        // a new PDF with no more pages than this is taken whole, without asking
let goTo = () => {};
let getting = null;      // what the phone is doing with new files right now
let problems = [];
let later = [];          // photos and pages that wait because the person pressed Pause
export const preparing = () => !!getting;

export async function add(go) {
  goTo = go;
  if (getting) return [h('h1', getting.title), getting.box];
  const [s, plan, papers] = await Promise.all([api('home'), api('plan'), api('pdfs')]);
  const pick = h('label.pick', 'Choose photos or PDFs', h('span', 'Any layout: book pages, screenshots, scanned papers'), filePicker('image/*,application/pdf', true, take));
  const trouble = problems.length > 0 && h('div.card', h('h3', 'Some files had problems'), problems.map(p => h('p.small', p)));
  const mine = papers.length > 0 && [h('h2', 'PDFs with pages left'), h('div.lines', papers.map(p => btn([h('span.grow', bare(p.name), h('div.meter', h('i', { style: `width:${100 * p.done / p.pages}%` }))), h('span.soft.num', `${p.done} of ${p.pages}`)], () => location.hash = 'pdf/' + p.id, 'folder')))];
  const n = later.reduce((a, w) => a + (w.pages?.length ?? 1), 0);
  const waiting = n > 0 && h('div.note', h('p', h('b', 'Paused. '), `${count(n, 'page')} ${n === 1 ? 'is' : 'are'} not ready yet.`), h('div.actions', btn('Go on', act(() => run(later)), 'main'), btn('Leave them for now', () => { later = []; goTo(); }, 'plain')));
  if (plan.pages.length) return [h('h1', 'Choose what to read'), trouble, waiting, planView(plan), h('h2', 'Add more'), pick, mine];
  return [h('h1', 'Add questions'), waiting, pick, h('label.button.wide', 'Take a photo', h('input', { type: 'file', accept: 'image/*', capture: 'environment', onchange: async e => { const f = [...e.target.files]; e.target.value = ''; if (f.length) await act(() => take(f))(); } })), trouble, mine,
    busy(s.job) && [h('h2', 'In progress'), jobCard(s.job, () => location.hash = 'review')],
    h('h2', 'How it works'), h('p', 'Your phone first cuts and reads the pages by itself, without AI. If you already have a page, it tells you before anything is spent. After the AI has read them, every question waits in Review for your approval.')];
}

const bare = name => name.replace(/\.pdf$/i, '');
const isPdf = f => f.type === 'application/pdf' || /\.pdf$/i.test(f.name);

/** Shows what the phone is busy with, on whatever screen comes next. */
async function working(title, box) { getting = { title, box, stop: false }; await goTo(); }

export async function take(files) {
  problems = [];
  const photos = [], had = [], work = [], big = [];
  for (const file of files.filter(f => !isPdf(f))) {
    const sha = await sha256(await file.arrayBuffer());
    if ([...photos, ...had].some(x => x.sha === sha)) continue;
    const known = await api('known', { sha });
    (known ? had : photos).push({ file, sha, known });
  }
  if (had.length) {
    const lines = had.slice(0, 4).map(k => `${k.file.name}: ${count(k.known.questions, 'question')}, added ${day(k.known.time)}`).join('\n') + (had.length > 4 ? `\nand ${had.length - 4} more` : '');
    const a = await ask(had.length === 1 ? 'You already added this file' : `You already added ${had.length} of these files`, h('span', { style: 'white-space:pre-line' }, lines), [['Leave out', 'no', 'main'], ['Add again anyway', 'yes']]);
    if (a === null) return;
    if (a === 'yes') photos.push(...had);
  }
  work.push(...photos);
  for (const file of files.filter(isPdf)) {
    const fill = h('i', { style: 'width:4%' });
    await working('Opening the PDF', h('div.card', h('p', file.name), h('div.meter', fill), h('p.soft.small', 'The app keeps a copy until all pages are done, so you can go on at any time.')));
    try {
      const p = await takePdf(file, x => { fill.style.width = 4 + 96 * x + '%'; });
      if (!p.known && p.pages <= SMALL) work.push(part(p, p.marks.split('').map((_, i) => i + 1))); else if (!big.some(b => b.id === p.id)) big.push(p);
    } catch (e) { problems.push(`${file.name}: ${e.message}`); }
    getting = null;
  }
  if (work.length) return run(work);
  if (big.length === 1) location.hash = 'pdf/' + big[0].id; else if (location.hash === '#add') await goTo(); else location.hash = 'add';
}

async function run(work) {
  later = [];
  const note = h('p.soft.num', 'Opening…'), fill = h('i', { style: 'width:0' }), started = Date.now();
  const pause = btn('Pause', () => { getting.stop = true; pause.disabled = true; note.textContent = 'Stopping after this page…'; });
  await working('Getting pages ready', h('div.card', h('p', 'Your phone is reading the pages itself. No AI is used yet.'), h('div.meter', fill), note, pause));
  await device('awake', { on: true });
  try {
    const r = await prepare(work, x => {
      fill.style.width = 100 * x.done / x.total + '%';
      const left = x.done ? (Date.now() - started) / x.done * (x.total - x.done) / 60000 : 0;
      if (!getting.stop) note.textContent = `${x.done} of ${x.total} pages` + (x.done > 1 && x.done < x.total ? left < 1 ? ', under a minute left' : `, about ${Math.ceil(left)} min left` : '');
    }, () => getting.stop);
    problems.push(...r.problems); later = r.left;
  } finally { getting = null; await device('awake', { on: false }); }
  if (['#add'].includes(location.hash)) await goTo(); else if (/^#(pdf|add)/.test(location.hash)) location.hash = 'add'; else say('Your pages are ready. Open Add to continue.');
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
const part = (p, pages) => ({ pdf: p.id, name: p.name, pages, open: () => docOf(p.id) });

/** Takes a PDF into the app: it is known by its content, and a copy is kept until its pages are done. */
async function takePdf(file, tell) {
  const bytes = new Uint8Array(await file.arrayBuffer()), sha = await sha256(bytes);
  const doc = await openPdf(bytes).catch(e => { throw new Error(e.message === 'locked' ? 'It is locked with a password.' : e.message === 'damaged' ? 'It could not be opened.' : e.message); });
  const p = await api('pdf', { sha, name: file.name, pages: doc.pages }), STEP = 1 << 20;
  hold(p.id, doc);
  if (!p.kept && p.left > 0) try {
    for (let at = 0; at < bytes.length; at += STEP) { tell(at / bytes.length); await api('pdfPart', { id: p.id, at, data: await base64(new Blob([bytes.subarray(at, at + STEP)])), last: at + STEP >= bytes.length }); }
  } catch (e) { problems.push(`${file.name} could not be kept in the app: ${e.message} You can work with it now. For the next pages, choose it again.`); }
  return p;
}

/** 11, 12, 13, 20 becomes "11 to 13 and 20". */
function spans(pages) {
  const out = [];
  for (const n of pages) { const l = out.at(-1); if (l && l[1] === n - 1) l[1] = n; else out.push([n, n]); }
  const said = out.map(([a, b]) => a === b ? String(a) : `${a} to ${b}`);
  return said.length > 4 ? `${said.slice(0, 3).join(', ')} and more` : said.length < 2 ? said.join('') : said.slice(0, -1).join(', ') + ' and ' + said.at(-1);
}

let size = 10;
/** One PDF: what is done, and how many pages come next. */
export async function pdf(go, id) {
  goTo = go;
  if (getting) return [h('h1', getting.title), getting.box];
  const p = await api('pdfInfo', { id: +id }), marks = [...p.marks], left = marks.flatMap((m, i) => m === '-' ? [i + 1] : []), wait = marks.filter(m => m === 'w').length, queue = marks.filter(m => m === 'q').length;
  const head = [btn('‹ Back', () => location.hash = 'add', 'plain back'), h('h1', bare(p.name)), h('div.meter', h('i', { style: `width:${100 * p.done / p.pages}%` })),
    h('p.soft', left.length ? `${p.done} of ${p.pages} pages done` : `All ${p.pages} pages are done`, p.questions > 0 && `, ${count(p.questions, 'question')} found`)];
  const open = [wait > 0 && h('div.note', h('p', `${count(wait, 'page')} of this PDF ${wait === 1 ? 'is' : 'are'} ready. Choose what the AI may read.`), btn('Go on with them', () => location.hash = 'add', 'main')), queue > 0 && h('div.note', h('p', `${count(queue, 'page')} of this PDF ${queue === 1 ? 'waits' : 'wait'} for the AI.`), btn('Open Review', () => location.hash = 'review'))];
  if (!p.kept && held.id !== p.id) return [head, open, h('p', left.length ? 'The PDF itself is not in the app any more. Choose it once more to go on with the other pages.' : 'To read some pages again, choose the PDF once more.'), h('label.button.wide', 'Choose this PDF again', filePicker('application/pdf', false, async ([f]) => {
    const q = await takePdf(f, () => {});
    if (q.id !== p.id) { say('This is another PDF.'); location.hash = 'pdf/' + q.id; } else await go(true);
  }))];

  let chosen = new Set(left.slice(0, size === 0 ? left.length : size)), turn = 0;
  const known = new Map(), seg = h('div.seg'), sum = h('p.pages'), guess = h('p.soft.small'), start = btn('', null, 'main wide'), map = h('div.leaves');
  const from = h('input', { type: 'number', inputmode: 'numeric', min: 1, max: p.pages, 'aria-label': 'From page' }), to = h('input', { type: 'number', inputmode: 'numeric', min: 1, max: p.pages, 'aria-label': 'To page' });
  const sizes = [...[10, 25, 50].filter(n => n < left.length), 0];
  const pages = () => [...chosen].sort((a, b) => a - b);
  const update = (by, typed) => {
    const list = pages();
    seg.replaceChildren(...sizes.map(n => btn(n ? String(n) : `All ${left.length}`, () => { size = n; chosen = new Set(left.slice(0, n || left.length)); update(n); }, '', { 'aria-pressed': String(by === n) })));
    if (!typed) { from.value = list[0] ?? ''; to.value = list.at(-1) ?? ''; }
    sum.textContent = list.length ? `Page${list.length > 1 ? 's' : ''} ${spans(list)}` : 'No page is chosen.';
    start.textContent = list.length ? `Get ${count(list.length, 'page')} ready` : 'Choose pages first'; start.disabled = !list.length;
    [...map.children].forEach((b, i) => b.setAttribute('aria-pressed', String(chosen.has(i + 1))));
    estimate(list);
  };
  /** Counts the questions in the PDF's own text; for scanned pages the usual number per page is taken. */
  const estimate = async list => {
    const mine = ++turn; let n = 0, blind = 0;
    guess.textContent = list.length ? 'Counting the questions…' : '';
    try {
      const doc = await docOf(p.id);
      for (const no of list) {
        if (mine !== turn) return;
        if (!known.has(no)) { known.set(no, (await api('guess', { texts: [doc.text(no)] }))[0]); await new Promise(r => setTimeout(r)); }
        n += known.get(no); if (!known.get(no)) blind++;
      }
      if (mine !== turn || !list.length) return;
      if (blind && p.perPage) { n += blind * p.perPage; blind = 0; }
      guess.textContent = n ? `About ${count(Math.max(1, Math.round(n)), 'question')}` + (blind > list.length * .3 ? `, without ${count(blind, 'scanned page')}` : '') : 'These pages are pictures. The number of questions shows once your phone has read them.';
    } catch { guess.textContent = ''; }
  };
  const range = () => { const a = +from.value, b = +to.value || a; if (!a) return; const all = Array.from({ length: Math.max(0, Math.min(b, p.pages) - a + 1) }, (_, i) => a + i), fresh = all.filter(n => '-oef'.includes(marks[n - 1])); chosen = new Set(fresh.length ? fresh : all); update(null, true); };
  from.addEventListener('input', range); to.addEventListener('input', range);
  const LOOK = { d: 'done', w: 'waiting', q: 'waiting', f: 'failed', o: 'out', e: 'out', '-': '' }, SAY = { d: 'done', w: 'ready', q: 'waiting for the AI', f: 'could not be read', o: 'left out', e: 'empty', '-': 'not read yet' };
  map.append(...marks.map((m, i) => btn(String(i + 1), () => { chosen.has(i + 1) ? chosen.delete(i + 1) : chosen.add(i + 1); update(null); }, LOOK[m], { 'aria-label': `Page ${i + 1}, ${SAY[m]}` })));
  start.addEventListener('click', act(() => run([part(p, pages())])));
  update(left.length ? sizes.includes(size) ? size : sizes[0] : null);
  return [head, open, left.length > 0 && [h('h2', 'How many pages now?'), sizes.length > 1 && seg], left.length > 0 && h('div.card', sum, guess, start, h('p.small.soft.under', 'Your phone reads them first, without AI. Then you choose what the AI may read.')),
    h('details', { open: !left.length }, h('summary', 'Choose the pages yourself'), h('div.two', field('From page', from), field('To page', to)), h('p.small.soft', { style: 'margin-top:14px' }, 'Or tap single pages. Dark: done. Dashed: left out or empty.'), map, !left.length && h('div', sum, guess, start)),
    left.length > 0 && btn('I do not need the other pages', act(async () => { if (await ask('Finish this PDF?', `The other ${count(left.length, 'page')} will not be asked for again. What was read stays in the app.`, [['Finish it', 'yes', 'main'], ['Cancel', '']]) !== 'yes') return; await api('pdfForget', { id: p.id }); if (held.id === p.id) hold(null, null); location.hash = 'add'; }), 'plain quiet')];
}

// ---- choosing what the AI may read ----

function planView(plan) {
  const groups = [['Already in your bank', p => p.match?.same, false], ['Maybe already in your bank', p => p.match && !p.match.same, false], ['New pages', p => !p.match && !p.empty, true], ['Pages with almost no text', p => !p.match && p.empty, false]];
  const boxes = new Map(), total = h('p.num'), start = btn('', null, 'main.wide');
  const single = plan.pages.every(p => p.file === plan.pages[0].file) && plan.pages.length > 1;
  const side = p => p.part ? 'right' : plan.pages.some(o => o !== p && o.file === p.file && o.no === p.no) ? 'left' : '';
  const name = p => single ? plan.pages.some(o => o.no > 1) ? `Page ${p.no}` + (side(p) && `, ${side(p)} side`) : side(p) === 'right' ? 'Right page' : 'Left page' : p.file + (p.mode === 'text' || p.no > 1 || plan.pages.some(o => o !== p && o.file === p.file && o.no > 1) ? `, page ${p.no}` : p.part || plan.pages.some(o => o !== p && o.file === p.file && o.no === p.no) ? (p.part ? ', right page' : ', left page') : '');
  const chosen = () => plan.pages.filter(p => boxes.get(p.id).checked);
  const update = () => {
    const c = chosen(), cost = c.reduce((a, p) => a + p.cost, 0), n = c.reduce((a, p) => a + p.questions, 0);
    total.textContent = c.length ? `About ${count(n, 'question')}, ` + (cost === 0 ? 'free with your Gemini key.' : cost < .01 ? 'less than $0.01.' : `about ${money(cost)}.`) : 'Nothing is chosen.';
    start.textContent = c.length ? `Read ${count(c.length, 'page')} with AI` : 'Leave all pages out';
  };
  start.addEventListener('click', act(async () => {
    const c = chosen();
    if (c.length && !plan.hasKey) { location.hash = 'settings/ai'; throw new Error('Add an AI key first. Your pages are kept.'); }
    await api('decide', { read: c.map(p => p.id), skip: plan.pages.filter(p => !c.includes(p)).map(p => p.id) });
    problems = [];
    if (c.length) { await api('start'); location.hash = 'review'; } else await goTo();
  }));
  const view = [
    single && h('p.soft', bare(plan.pages[0].file)),
    plan.exams.map(e => h('div.card', h('h3', `You may already have this exam`), h('p', `${e.file} looks like ${e.exam}. You have ${count(e.questions, 'question')} from it.`), h('p.soft', 'Reading it again adds only new questions and missing answers.'))),
    groups.map(([title, test, on]) => {
      const mine = plan.pages.filter(test);
      if (!mine.length) return null;
      const rows = mine.map(p => {
        const c = h('input', { type: 'checkbox', checked: on, onchange: update }); boxes.set(p.id, c);
        const m = p.match;
        return h('label.sheetline', p.images ? h('img', { src: `pictures/p${p.id}_0.jpg`, alt: '', loading: 'lazy' }) : h('span.noimg'),
          h('span.grow', h('span', name(p)), h('br'), h('span.small.soft', m ? m.twin ? 'The same page is in this list already' : (m.known ? `${m.known} of about ${Math.max(m.known, p.questions)} questions found in your bank` : m.same ? 'Same page' : 'Looks like a page you have') + (m.where ? `, ${m.where}` : '') : `About ${count(p.questions, 'question')}`)), c);
      });
      const all = h('button.plain.small', { type: 'button', onclick: () => { const v = !mine.every(p => boxes.get(p.id).checked); mine.forEach(p => { boxes.get(p.id).checked = v; }); update(); } }, 'All / none');
      return [h('div.row', h('h2', `${title} (${mine.length})`), mine.length > 1 && all), !on && h('p.small.soft', mine[0].match ? 'Not chosen, so no AI is spent on them. Tick one to read it again: only new questions and missing answers are added.' : 'Not chosen, so no AI is spent on them.'), h('div.card', rows)];
    }),
    h('div.foot', total, start)
  ];
  update();
  return view;
}
