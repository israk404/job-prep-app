// The written exam: questions are answered on paper, against the clock. Afterwards the person ticks the points that were there.
import { api, device } from './phone.js';
import { h, btn, act, ask, say, count, day, inDays, field, leaveTo, goBack, cutting, pageView, jobCard, FORM } from './ui.js';
import { readyApp, markButton, askButton } from './askai.js';
import { editor } from './review.js';

const MANY = { short: 'Short', sum: 'Maths', translate: 'Translation', long: 'Long' };
/** Minutes that one question of a kind usually gets. */
const USUAL = { short: 3, sum: 6, translate: 12, long: 25 };
const back = to => btn('‹ Back', () => location.hash = to, 'plain back');
const clock = s => { const m = Math.floor(s / 60), two = x => String(x).padStart(2, '0'); return m < 60 ? `${m}:${two(s % 60)}` : `${Math.floor(m / 60)}:${two(m % 60)}:${two(s % 60)}`; };
const half = x => String(+x.toFixed(1)), marksOf = n => count(n, 'mark'), points = q => q.options.filter(Boolean);
let form = '';

// ---- the overview ----

/** One written question in a list. */
export const paperLine = q => btn([h('span.grow', h('span.askline', q.text), h('span.small.soft', [FORM[q.form], marksOf(q.marks), q.percent != null ? `last time ${q.percent}%` : !q.answered && 'no answer yet'].filter(Boolean).join(', '))), h('span.soft', { 'aria-hidden': 'true' }, '›')], () => location.hash = 'write/' + q.id, 'folder tall');

export async function written(go) {
  const w = await api('written'), all = Object.values(w.forms).reduce((a, b) => a + b, 0), redo = () => go(true), s = await api('status');
  const review = w.waiting > 0 && h('div.lines', { style: 'margin-top:22px' }, btn([h('span', 'Written questions in Review'), h('span.soft.num', String(w.waiting))], () => location.hash = 'review/written', 'folder')), job = s.running && jobCard(s, redo);
  if (!all) return [back('today'), h('h1', 'Written exam'), job, h('div.empty', h('p', 'Add photos or a PDF of a written paper and choose “Written”. The questions are copied, and the AI writes a model answer for each.'), btn('Add a paper', () => location.hash = 'add', 'main')), review];
  if (form && !w.forms[form]) form = '';
  const want = { kind: 'written', ...(form ? { form } : {}) }, first = await api('list', want);
  const kinds = Object.entries(MANY).filter(([k]) => w.forms[k]), chips = kinds.length > 1 && h('div.chips.wrap', [['', `All ${all}`], ...kinds.map(([k, t]) => [k, `${t} ${w.forms[k]}`])].map(([k, t]) => btn(t, () => { form = k; redo(); }, 'chip', { 'aria-pressed': String(form === k) })));
  const box = h('div.lines', first.items.map(paperLine)), more = first.items.length < first.total && btn('Show more', act(async () => { const n = await api('list', { ...want, from: box.children.length }); box.append(...n.items.map(paperLine)); if (box.children.length >= n.total) more.remove(); }), 'wide');
  return [back('today'), h('h1', 'Written exam'), h('p.soft', 'Write on paper, then tick what you had.' + (w.due ? ` ${count(w.due, 'question')} ${w.due === 1 ? 'is' : 'are'} due again.` : '')), job,
    w.open && h('div.note', h('b', 'A paper is still open. '), btn('Go on', () => location.hash = 'paper/' + w.open, 'plain'), btn('Throw it away', act(() => api('testDrop', { id: w.open }), redo), 'plain')),
    chips, btn('Practise one now', act(() => next(null)), 'main wide'), btn('Write a whole paper', () => location.hash = 'paper', 'wide next'),
    w.bare > 0 && h('div.note', { style: 'margin-top:18px' }, h('p', `${count(w.bare, 'question')} ${w.bare === 1 ? 'has' : 'have'} no model answer yet. When the AI has written ${w.bare === 1 ? 'it, the question waits' : 'them, the questions wait'} in Review again.`), btn('Let the AI write them', act(async () => { await api('writtenAnswers'); say('The AI writes them now.'); }, redo))),
    h('h2', form ? FORM[form] : 'All questions'), box, more, review,
    w.past.length > 0 && [h('h2', 'Earlier papers'), h('div.lines', w.past.map(p => btn([h('span', p.title, h('br'), h('span.small.soft', day(p.time))), h('b.num', `${half(p.marks)}/${p.full}`)], () => location.hash = 'paper/' + p.id, 'folder')))]];
}

async function next(not) {
  const id = await api('writtenNext', { form, ...(not ? { not } : {}) });
  if (id) return location.hash.startsWith('#write/') ? location.replace('#write/' + id) : location.hash = 'write/' + id;
  say('You had all of them today.');
  if (not) goBack('written');
}

// ---- parts of both ways to practise ----

/** The points as a list to tick. changed(percent) is called with every tick. Without points the person judges as a whole. */
function ticks(q, changed, had) {
  const list = points(q), boxes = [];
  if (list.length < 2) { const seg = h('div.seg'), draw = now => seg.replaceChildren(...[[0, 'Not yet'], [50, 'Half of it'], [100, 'All of it']].map(([v, t]) => btn(t, () => { draw(v); changed(v); }, '', { 'aria-pressed': String(now === v) }))); draw(had); return seg; }
  const tell = () => changed(Math.round(100 * boxes.filter(b => b.checked).length / boxes.length));
  return h('div.ticks', list.map(t => { const b = h('input', { type: 'checkbox', onchange: tell }); boxes.push(b); return h('label.tick', b, h('span', t)); }));
}
const model = q => q.explanation ? h('div.model', h('h3', q.form === 'sum' ? 'The solution' : q.form === 'translate' ? 'A good translation' : 'A model answer'), h('p', q.explanation), q.tip && h('p.small.trick', h('b', 'How to remember it: '), q.tip)) : h('p.soft', 'There is no model answer yet.');
const asked = q => [h('p.ask.paperask' + (q.text.length > 220 ? '.passage' : ''), q.text), q.picture && q.page > 0 && cutting(q)];

let watch = 0;
/** Counts the time and keeps the screen on, until it is stopped or the page is left. */
function running(time, tick) {
  const mine = ++watch, stop = () => { clearInterval(timer); if (watch === mine) device('awake', { on: false }); };
  device('awake', { on: true });
  const timer = setInterval(() => { if (time.isConnected) time.dataset.on = 1; else if (time.dataset.on) return stop(); tick(); }, 500);
  tick();
  return stop;
}

// ---- one question ----

export async function write(go, id) {
  const [[q]] = await Promise.all([api('cards', { ids: [+id] }), readyApp()]);
  if (q?.kind !== 'written') return [back('written'), h('p', 'This no longer exists.')];
  document.body.classList.add('focus');
  // The phone lies beside the paper, so the clock is large enough to be read from there.
  const began = Date.now(), time = h('p.clock'), used = h('b.num.used'), body = h('div.judge'), foot = h('div.decide'), leave = () => goBack('written'), list = points(q).length > 1;
  const dial = h('div.center', time, h('p.soft', `${q.form === 'sum' ? 'Work it out on paper.' : 'Write your answer on paper.'} About ${count(q.minutes, 'minute')}.`));
  const stop = running(time, () => { const s = Math.round((Date.now() - began) / 1000); time.textContent = clock(s); time.classList.toggle('late', s > q.minutes * 60); });
  let percent = null, spent = 0;
  const save = async () => {
    if (percent == null) throw new Error(list ? 'Tick the points you had. If you had none, tap “I had none”.' : 'Choose how much of it you had.');
    const r = await api('answer', { id: q.id, chosen: percent, ms: spent, mode: 'session' });
    body.querySelectorAll('input, .seg button, .none').forEach(x => { x.disabled = true; });
    foot.replaceChildren(btn('Stop for now', leave), btn('Next one', act(() => next(q.id)), 'main'));
    say(`${percent}%. It comes back ${inDays(r.days)}.`);
  };
  const reveal = () => {
    stop(); spent = Date.now() - began; dial.remove(); used.textContent = clock(Math.round(spent / 1000));
    body.replaceChildren(...[h('h2', list ? 'Tick what you had' : 'How much of it did you have?'), ticks(q, p => { percent = p; }), list && btn('I had none', act(async () => { percent = 0; await save(); }), 'plain quiet none'), model(q),
      h('div.help', markButton(q), askButton(q), q.page > 0 && q.images > 0 && btn('See the page', () => pageView(q)), !q.explanation && btn('Let the AI write an answer', act(async () => { await api('writtenAnswers', { id: q.id }); say('The AI writes it now. The question waits in Review again.'); leave(); })), btn('Edit', act(async () => { if (!await editor(q.id)) return; const [n] = await api('cards', { ids: [q.id] }); if (n?.review === 1) go(); else leave(); })))].filter(Boolean));
    foot.replaceChildren(btn('Save', act(save), 'main')); body.scrollIntoView({ block: 'start', behavior: 'smooth' });
  };
  foot.append(btn('I have written it', reveal, 'main'));
  return [h('div.row.roundtop', btn('✕', leave, 'plain', { 'aria-label': 'Stop for now' }), h('span.small.soft', `${FORM[q.form]}, ${marksOf(q.marks)}`), used), h('div.round', h('article.ask-card', asked(q), dial, body, foot))];
}

// ---- a whole paper ----

const plan = { from: 'mixed', wish: null, minutes: '' };
/** Opens the page for a new paper with one past paper chosen. */
export const writePaper = id => { plan.from = String(id); location.hash = 'paper'; };

export async function paper(go, id) {
  if (id) return sitting(go, await api('testOpen', { id: +id }));
  document.body.classList.remove('focus');
  const w = await api('written'), forms = Object.entries(w.forms).filter(([, n]) => n), top = [back('written'), h('h1', 'A whole paper')];
  if (!forms.length) return [...top, h('p', 'A paper needs approved written questions.')];
  const exam = () => w.papers.find(p => String(p.id) === plan.from), wish = plan.wish ??= { short: 5, sum: 2, translate: 1, long: 1 };
  const from = h('select', { 'aria-label': 'Questions from', onchange: () => { plan.from = from.value; update(); } }, h('option', { value: 'mixed' }, 'A mixed paper'), w.papers.length > 0 && h('optgroup', { label: 'One past paper' }, w.papers.map(p => h('option', { value: String(p.id), selected: String(p.id) === plan.from }, `${p.title} (${p.count})`))));
  const nums = h('div.two', forms.map(([k, n]) => { wish[k] = Math.min(wish[k], n); return field(`${FORM[k]} (you have ${n})`, h('input', { type: 'number', inputmode: 'numeric', min: 0, max: n, value: String(wish[k]), oninput: e => { wish[k] = Math.max(0, Math.min(n, +e.target.value || 0)); update(); } })); }));
  const time = h('input', { type: 'number', inputmode: 'numeric', min: 1, max: 300, value: plan.minutes, 'aria-label': 'Minutes', oninput: () => { plan.minutes = time.value; update(); } }), sum = h('p.num'), start = btn('Start', null, 'main.wide');
  const update = () => {
    const e = exam(), n = e ? e.count : forms.reduce((a, [k]) => a + wish[k], 0), usual = e ? e.minutes : forms.reduce((a, [k]) => a + wish[k] * USUAL[k], 0);
    if (!e) plan.from = 'mixed';
    nums.hidden = !!e; time.placeholder = String(usual || ''); start.disabled = !n;
    sum.textContent = n ? `${count(n, 'question')}${e ? `, ${marksOf(e.marks)}` : ''}, ${plan.minutes ? '' : 'about '}${count(+plan.minutes || usual, 'minute')}.` : 'Choose at least one question.';
  };
  start.addEventListener('click', act(async () => { const t = await api('paper', { from: exam() ? plan.from : 'mixed', forms: Object.fromEntries(forms.map(([k]) => [k, wish[k]])), ...(+plan.minutes ? { minutes: +plan.minutes } : {}) }); location.replace('#paper/' + t.id); }));
  update();
  return [...top, h('p.soft', 'The app shows the questions and the time. You write on paper. At the end you tick the points and see your marks.'),
    w.open && h('div.note', h('b', 'A paper is still open. '), btn('Go on', () => location.hash = 'paper/' + w.open, 'plain'), btn('Throw it away', act(() => api('testDrop', { id: w.open }), () => go(true)), 'plain')),
    h('h2', 'Questions from'), from, nums, h('h2', 'Minutes'), time, h('div', { style: 'height:20px' }), sum, start];
}

async function sitting(go, t) {
  await readyApp();
  if (t.finished) return result(t);
  document.body.classList.add('focus');
  const off = Date.now() - t.now, end = t.created + t.minutes * 60000, time = h('b.num'), foot = h('div.decide'), box = h('div'), full = t.items.reduce((a, i) => a + i.marks, 0);
  const left = () => Math.max(0, Math.round((end - (Date.now() - off)) / 1000));
  const question = (i, n) => [h('div.row', h('b.num', `${n + 1}.`), h('span.small.soft', marksOf(i.marks))), asked(i)];
  const mark = () => {
    time.textContent = '';
    box.replaceChildren(h('p.soft', { style: 'margin-top:14px' }, 'Lay your paper beside the phone and tick what you had.'), ...t.items.map((i, n) => h('article.ask-card', question(i, n), ticks(i, p => { i.chosen = p; api('testMark', { id: t.id, position: i.position, chosen: p, flag: false }).catch(e => say(e.message)); }, i.chosen), h('details', h('summary', 'Model answer'), model(i)), h('div.help', markButton(i)))));
    foot.replaceChildren(btn('See my marks', act(async () => {
      const open = t.items.filter(i => i.chosen == null).length;
      if (open && await ask(`${count(open, 'question')} without a tick`, 'They count as not written.', [['See my marks', 'yes', 'main'], ['Go on', '']]) !== 'yes') return;
      await api('testFinish', { id: t.id }); go();
    }), 'main')); scrollTo(0, 0);
  };
  let marking = !left();
  if (marking) mark(); else {
    box.append(...t.items.map((i, n) => h('article.ask-card', question(i, n))));
    const over = () => { marking = true; stop(); mark(); };
    const stop = running(time, () => { const s = left(); time.textContent = clock(s); time.classList.toggle('late', s < 300); if (!s && !marking && time.isConnected) { say('Time is up. Now tick the points.'); over(); } });
    foot.append(btn('I have finished writing', act(async () => { if (await ask('Finished writing?', 'The clock stops, and the answers are shown.', [['Yes, show them', 'yes', 'main'], ['Go on writing', '']]) === 'yes') over(); }), 'main'));
  }
  const leave = async () => { if (await ask('Leave the paper?', marking ? 'Your ticks are kept.' : 'The clock keeps running. You can come back.', [['Leave', 'yes'], ['Stay', '', 'main']]) === 'yes') goBack('written'); };
  return [h('div.row.testtop', btn('✕', leave, 'plain', { 'aria-label': 'Leave the paper' }), h('div', h('b', t.title), h('br'), h('span.small.soft.num', `${count(t.items.length, 'question')}, ${marksOf(full)}`)), time), box, foot];
}

function result(t) {
  document.body.classList.remove('focus');
  const weak = t.items.filter(i => (i.chosen ?? 0) < 60);
  return [back('written'), h('h1', t.title), h('p.big.num', `${half(t.score.marks)} of ${t.score.full}`), h('p', `${Math.round(100 * t.score.marks / Math.max(1, t.score.full))}% of the marks by your own ticks. An examiner may be stricter.`),
    h('div.lines', t.items.map((i, n) => h('div.row.plainline', h('span.askline', `${n + 1}. ${i.text}`), h('b.num.of', `${half(i.marks * (i.chosen ?? 0) / 100)}/${i.marks}`)))),
    weak.length > 0 && [h('h2', 'Look at these again'), weak.map(i => h('article.ask-card', h('p.ask', i.text), points(i).length > 0 && h('ul.points', points(i).map(x => h('li', x))), model(i), h('div.help', markButton(i), askButton(i))))],
    h('div.actions', btn('Back to the written exam', () => leaveTo('written'), 'main'))];
}
