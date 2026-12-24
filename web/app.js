import { api, device, base64, onPhone } from './phone.js';
import { prepare, sha256 } from './prepare.js';

const LETTERS = 'কখগঘঙচছজ';
const STATE = { VERIFIED: 'Verified', AI_ANSWER: 'AI answer', NEEDS_REVIEW: 'Needs your check', INCOMPLETE: 'Incomplete', NO_CORRECT_OPTION: 'No right option', WAITING: 'Not checked yet' };
const PROVIDER = { gemini: 'Gemini (free key)', gemini_paid: 'Gemini (paid key)', openrouter: 'OpenRouter', openai: 'OpenAI', anthropic: 'Anthropic' };
const ROLE = { READ: 'Reads the pages', LOOK: 'Reads doubtful questions again', FIRST: 'Solves first', SECOND: 'Solves second', JUDGE: 'Settles disagreements' };
const screen = document.getElementById('screen'), tabs = document.getElementById('tabs');

// ---- small helpers ----

function h(tag, props, ...kids) {
  const [name, ...cls] = tag.split('.'), e = document.createElement(name || 'div');
  if (cls.length) e.className = cls.join(' ');
  if (props && (typeof props !== 'object' || props instanceof Node || Array.isArray(props))) { kids.unshift(props); props = null; }
  for (const [k, v] of Object.entries(props ?? {})) {
    if (v == null || v === false) continue;
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else if (k in e && k !== 'list' && typeof v !== 'string') e[k] = v; else e.setAttribute(k, v === true ? '' : v);
  }
  e.append(...kids.flat(9).filter(x => x != null && x !== false));
  return e;
}
const count = (n, one, many = one + 's') => `${n.toLocaleString('en')} ${n === 1 ? one : many}`;
const money = x => x > 0 && x < .01 ? 'less than $0.01' : '$' + x.toFixed(2);
const day = t => new Date(t).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
const when = t => { const s = new Date(t).toLocaleTimeString('en', { hour: 'numeric', minute: '2-digit' }); return new Date(t).toDateString() === new Date().toDateString() ? 'today, ' + s : day(t) + ', ' + s; };
let toastTimer;
function say(text) { const t = document.getElementById('toast'); t.textContent = text; t.classList.add('on'); clearTimeout(toastTimer); toastTimer = setTimeout(() => t.classList.remove('on'), 4200); }
/** Runs something from a button: no double taps, and problems are shown. */
const act = (work, after) => async ev => { const b = ev?.currentTarget; if (b) b.disabled = true; try { await work(ev); await after?.(); } catch (e) { say(e.message); } finally { if (b) b.disabled = false; } };
function ask(title, text, buttons) {
  return new Promise(done => {
    const d = h('dialog', { onclose: () => { d.remove(); done(d.returnValue || null); } }, h('h3', title), text && h('p', { style: 'margin-top:8px' }, text),
      h('div.actions', buttons.map(([label, value, cls]) => h('button' + (cls ? '.' + cls : ''), { type: 'button', onclick: () => d.close(value) }, label))));
    document.body.append(d); d.showModal();
  });
}
function photo(page, i) {
  const img = h('img', { src: `pictures/p${page}_${i}.jpg`, alt: 'The page this question came from', onclick: () => img.classList.toggle('big') });
  const d = h('dialog.photo', { onclose: () => d.remove() }, img, h('button', { type: 'button', onclick: () => d.close() }, 'Close'));
  document.body.append(d); d.showModal();
}
const thumbs = (page, n) => page && n > 0 && h('div.thumbs', Array.from({ length: n }, (_, i) => h('button', { type: 'button', 'aria-label': 'Open the page picture', onclick: () => photo(page, i) }, h('img', { src: `pictures/p${page}_${i}.jpg`, alt: '', loading: 'lazy' }))));
const field = (label, input) => h('label', label, input);
const filePicker = (accept, multiple, use) => h('input', { type: 'file', accept, multiple, onchange: async e => { const f = [...e.target.files]; e.target.value = ''; if (f.length) await act(() => use(f))(); } });

// ---- moving between screens ----

const ICON = {
  home: 'M4 11l8-7 8 7v9h-5v-6H9v6H4z', bank: 'M5 4h11l3 3v13H5zM8 9h8M8 13h8M8 17h5', add: 'M12 5v14M5 12h14',
  review: 'M4 12.5l5 5L20 6.5', settings: 'M4 7h9M17 7h3M4 17h3M11 17h9M15 4.5v5M9 14.5v5'
};
let badge = 0;
function drawTabs(now) {
  tabs.replaceChildren(...[['home', 'Home'], ['bank', 'Questions'], ['add', 'Add'], ['review', 'Review'], ['settings', 'Settings']].map(([id, label]) => {
    const a = h('a', { href: '#' + id, 'aria-current': id === now ? 'page' : null });
    a.innerHTML = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${ICON[id]}"/></svg>`;
    a.append(label); if (id === 'review' && badge) a.append(h('b', { 'aria-label': badge + ' waiting' }, badge > 99 ? '99+' : String(badge)));
    return a;
  }));
}
const screens = { home, bank, add, review, settings, folder, q: questionScreen, edit };
let shown = 0;
async function go(keep) {
  const [id, ...rest] = (location.hash.slice(1) || 'home').split('/').map(decodeURIComponent), mine = ++shown;
  const tab = { folder: 'bank', q: 'bank', edit: 'bank' }[id] ?? id;
  drawTabs(tab);
  try {
    const parts = await (screens[id] ?? home)(...rest);
    if (mine !== shown) return;
    const y = scrollY;
    screen.replaceChildren(...[parts].flat(9).filter(Boolean));
    scrollTo(0, keep === true ? y : 0);
  } catch (e) { if (mine === shown) screen.replaceChildren(h('h1', 'This screen could not open'), h('p', e.message), h('button', { type: 'button', onclick: () => go() }, 'Try again')); }
}
addEventListener('hashchange', () => go());
const back = () => h('button.plain.back', { type: 'button', onclick: () => history.back() }, '‹ Back');

// ---- home ----

async function home() {
  const s = await api('home');
  badge = s.review; drawTabs('home');
  const order = ['VERIFIED', 'AI_ANSWER', 'NEEDS_REVIEW', 'INCOMPLETE', 'NO_CORRECT_OPTION', 'WAITING'], n = { ...s.statuses, WAITING: s.unchecked };
  const has = order.filter(k => n[k] > 0);
  const todo = [];
  if (!s.hasKey) todo.push(h('div.card', h('h3', 'Add your AI key first'), h('p.soft', 'The app needs one key to read pages. Your free Gemini key works.'), h('button.main', { type: 'button', onclick: () => location.hash = 'settings' }, 'Add key')));
  if (s.job.stage || s.queued || (s.unchecked && s.hasKey)) todo.push(jobCard(s.job));
  if (s.undecided) todo.push(h('div.card', h('h3', `${count(s.undecided, 'page')} ready to read`), h('p.soft', 'Choose which ones the AI should read.'), h('button.main', { type: 'button', onclick: () => location.hash = 'add' }, 'Choose pages')));
  if (s.failed && !s.job.running) todo.push(h('div.card', h('h3', `${count(s.failed, 'page')} could not be read`), h('p.soft', 'You can try them again.'), h('button', { type: 'button', onclick: act(() => api('retry').then(() => api('start')), () => go(true)) }, 'Try again')));
  if (s.review) todo.push(h('div.card', h('h3', `${count(s.review, 'item')} need your check`), h('p.soft', 'An answer the checks disagree on, a missing part, or an exam without a name.'), h('button', { type: 'button', onclick: () => location.hash = 'review' }, 'Open review')));
  return [
    h('h1', 'Job Prep'),
    h('div.card', h('div.total.num', s.questions.toLocaleString('en')), h('p.soft', s.questions ? `${s.questions === 1 ? 'question' : 'questions'} from ${count(s.exams, 'exam')}` : 'questions so far. Add a photo or PDF of a question paper to begin.'),
      has.length > 0 && [h('div.bar', { role: 'img', 'aria-label': has.map(k => `${STATE[k]}: ${n[k]}`).join(', ') }, has.map(k => h('i.bg-' + k, { style: `flex:${n[k]}` }))), h('div.key', has.map(k => [h('i.bg-' + k), h('span', STATE[k]), h('span.num', String(n[k]))]))]),
    todo,
    h('div.card', h('div.row', h('span', 'AI cost this month'), h('b.num', `${money(s.spent)} of ${money(s.limit)}`)), h('div.meter', h('i', { style: `width:${Math.min(100, 100 * s.spent / Math.max(s.limit, .0001))}%` })),
      h('div.row', h('span', 'Last backup'), h('b', s.lastBackup ? when(s.lastBackup) : 'none yet')))
  ];
}

let watching = false;
function jobCard(first) {
  const box = h('div.card');
  const draw = j => {
    const left = j.queued || j.unchecked;
    box.replaceChildren(...[
      h('h3', j.running ? j.stage : left ? 'Work is waiting' : 'Finished'),
      j.running && j.total > 0 && h('div.meter', h('i', { style: `width:${100 * j.done / j.total}%` })),
      j.running && j.total > 0 && h('p.soft.num', `${j.done} of ${j.total} ${j.stage === 'Reading pages' ? 'pages' : 'questions'}`),
      !j.running && left > 0 && h('p.soft', [j.queued && `${count(j.queued, 'page')} to read`, j.unchecked && `${count(j.unchecked, 'question')} to check`].filter(Boolean).join(', ')),
      (j.added > 0 || j.known > 0) && h('p', `${count(j.added, 'new question')}, ${j.known} already in your bank`),
      j.message && h('p', { style: 'white-space:pre-line' }, j.message),
      j.running ? h('button', { type: 'button', onclick: act(() => api('pause')) }, 'Pause') : left ? h('button.main', { type: 'button', onclick: act(async () => { draw(await api('start')); watch(); }) }, 'Continue') : null
    ].filter(Boolean));
  };
  async function watch() {
    if (watching) return; watching = true;
    try { while (box.isConnected || !box.dataset.seen) { box.dataset.seen = 1; const j = await api('status'); draw(j); if (!j.running) { if (location.hash === '#home' || !location.hash) go(true); break; } await new Promise(r => setTimeout(r, 900)); } } catch (e) { say(e.message); } finally { watching = false; }
  }
  draw(first); if (first.running) setTimeout(watch, 300);
  return box;
}

// ---- adding ----

let getting = null;      // progress while pages are being prepared
let problems = [];
async function add() {
  const s = await api('home'), plan = getting ? null : await api('plan');
  if (getting) return [h('h1', 'Getting pages ready'), getting.box];
  const pick = h('label.pick', 'Choose photos or PDFs', h('span', 'Any layout: book pages, screenshots, scanned papers'), filePicker('image/*,application/pdf', true, take));
  const trouble = problems.length > 0 && h('div.card', h('h3', 'Some files had problems'), problems.map(p => h('p.small', p)));
  if (!plan.pages.length) return [h('h1', 'Add questions'), pick, h('label.button.wide', 'Take a photo', h('input', { type: 'file', accept: 'image/*', capture: 'environment', onchange: async e => { const f = [...e.target.files]; e.target.value = ''; if (f.length) await act(() => take(f))(); } })), trouble,
    (s.job.running || s.queued || s.unchecked > 0) && [h('h2', 'In progress'), jobCard(s.job)],
    h('h2', 'How it works'), h('p', 'Your phone first cuts and reads the pages by itself, without AI. If you already have a page, it tells you before anything is spent.')];
  return [h('h1', 'Choose what to read'), trouble, planView(plan), h('h2', 'Add more'), pick];
}

async function take(files) {
  const list = [], known = [];
  for (const file of files) {
    const sha = await sha256(await file.arrayBuffer()), had = list.some(x => x.sha === sha) ? 'twice' : await api('known', { sha });
    if (had === 'twice') continue;
    (had ? known : list).push({ file, sha, had });
  }
  if (known.length) {
    const lines = known.slice(0, 4).map(k => `${k.file.name}: ${count(k.had.questions, 'question')}, added ${day(k.had.time)}`).join('\n') + (known.length > 4 ? `\nand ${known.length - 4} more` : '');
    const a = await ask(known.length === 1 ? 'You already added this file' : `You already added ${known.length} of these files`, h('span', { style: 'white-space:pre-line' }, lines), [['Leave out', 'no', 'main'], ['Add again anyway', 'yes']]);
    if (a === 'yes') list.push(...known); else if (a === null) return;
  }
  if (!list.length) return;
  const note = h('p.soft.num', 'Opening…'), fill = h('i', { style: 'width:0' }), started = Date.now();
  getting = { stop: false, box: h('div.card', h('p', 'Your phone is reading the pages itself. No AI is used yet.'), h('div.meter', fill), note, h('button', { type: 'button', onclick: () => { getting.stop = true; note.textContent = 'Stopping after this page…'; } }, 'Stop')) };
  await go();
  await device('awake', { on: true });
  try {
    problems = await prepare(list, ({ done, total }) => {
      fill.style.width = 100 * done / total + '%';
      const left = done ? (Date.now() - started) / done * (total - done) / 60000 : 0;
      note.textContent = `${done} of ${total} pages` + (done > 1 && done < total ? left < 1 ? ', under a minute left' : `, about ${Math.ceil(left)} min left` : '');
    }, () => getting.stop);
  } finally { getting = null; await device('awake', { on: false }); }
  if (location.hash === '#add') await go(); else say('Your pages are ready. Open Add to continue.');
}

function planView(plan) {
  const groups = [['Already in your bank', p => p.match?.same, false], ['Maybe already in your bank', p => p.match && !p.match.same, false], ['New pages', p => !p.match && !p.empty, true], ['Pages with almost no text', p => !p.match && p.empty, false]];
  const boxes = new Map(), total = h('p.num'), start = h('button.main.wide', { type: 'button' });
  const name = p => p.file + (p.mode === 'text' || p.no > 1 || plan.pages.some(o => o !== p && o.file === p.file && o.no > 1) ? `, page ${p.no}` : p.part || plan.pages.some(o => o !== p && o.file === p.file && o.no === p.no) ? (p.part ? ', right page' : ', left page') : '');
  const chosen = () => plan.pages.filter(p => boxes.get(p.id).checked);
  const update = () => {
    const c = chosen(), cost = c.reduce((a, p) => a + p.cost, 0), n = c.reduce((a, p) => a + p.questions, 0);
    total.textContent = c.length ? `About ${count(n, 'question')}, ` + (cost === 0 ? 'free with your Gemini key.' : cost < .01 ? 'less than $0.01.' : `about ${money(cost)}.`) : 'Nothing is chosen.';
    start.textContent = c.length ? `Read ${count(c.length, 'page')} with AI` : 'Leave all pages out';
  };
  start.addEventListener('click', act(async () => {
    const c = chosen();
    if (c.length && !plan.hasKey) { location.hash = 'settings'; throw new Error('Add an AI key first. Your pages are kept.'); }
    await api('decide', { read: c.map(p => p.id), skip: plan.pages.filter(p => !c.includes(p)).map(p => p.id) });
    problems = [];
    if (c.length) { await api('start'); location.hash = 'home'; } else await go();
  }));
  const view = [
    plan.exams.map(e => h('div.card', h('h3', `You may already have this exam`), h('p', `${e.file} looks like ${e.exam}. You have ${count(e.questions, 'question')} from it.`), h('p.soft', 'Reading it again adds only new questions and missing answers.'))),
    groups.map(([title, test, on]) => {
      const mine = plan.pages.filter(test);
      if (!mine.length) return null;
      const rows = mine.map(p => {
        const c = h('input', { type: 'checkbox', checked: on, onchange: update }); boxes.set(p.id, c);
        const m = p.match;
        return h('label.sheet', p.images ? h('img', { src: `pictures/p${p.id}_0.jpg`, alt: '', loading: 'lazy' }) : h('span.noimg'),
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

// ---- questions ----

const longOptions = o => o.some(x => x.length > 17);
const state = q => q.checked || q.kind === 'written' ? q.status : 'WAITING';
const letters = o => h('ul.opts' + (longOptions(o.options) ? '.long' : ''), o.options.map((x, i) => h('li.opt' + (i === o.answer ? '.right' : ''), h('span.dot', LETTERS[i] ?? '?'), h('span', x || '(missing)'))));
const card = q => h('button.card.q', { type: 'button', onclick: () => location.hash = 'q/' + q.id }, h('p.ask', q.number != null ? q.number + '. ' : '', q.text), q.options.length > 0 && letters(q), q.kind === 'mcq' && h('span.state.' + state(q), STATE[state(q)]));

let by = 'subject';
async function bank() {
  const f = await api('folders');
  const search = h('input', { type: 'search', placeholder: 'Search questions', 'aria-label': 'Search questions', enterkeyhint: 'search', onkeydown: e => { if (e.key === 'Enter' && search.value.trim()) location.hash = 'folder/text/' + encodeURIComponent(search.value.trim()); } });
  const seg = h('div.seg', [['subject', 'Subjects'], ['exam', 'Exams']].map(([k, t]) => h('button', { type: 'button', 'aria-pressed': String(by === k), onclick: () => { by = k; go(); } }, t)));
  const row = (label, n, to) => h('button.folder', { type: 'button', onclick: () => location.hash = to }, h('span', label), h('span.num', String(n)));
  const empty = h('p.soft', 'Nothing here yet. Add a photo or PDF of a question paper to begin.');
  const lists = by === 'subject'
    ? [f.subjects.map(s => row(s.name, s.count, 'folder/subject/' + s.code)), f.unfiled > 0 && row('Not filed yet', f.unfiled, 'folder/subject/'), f.written > 0 && row('Written questions', f.written, 'folder/kind/written')]
    : f.exams.map(e => row(e.named ? e.title : 'Exam without a name' + (e.first != null ? `, questions ${e.first} to ${e.last}` : ''), e.count, 'folder/exam/' + e.id));
  return [h('h1', 'Questions'), search, h('div', { style: 'height:14px' }), seg, lists.flat().filter(Boolean).length ? h('div.list', lists) : empty];
}

async function folder(kind, value = '', topic) {
  const want = { [kind]: value, ...(topic !== undefined ? { topic } : {}) };
  const f = await api('folders'), first = await api('list', want), s = kind === 'subject' && f.subjects.find(x => x.code === value);
  const title = kind === 'subject' ? s?.name ?? 'Not filed yet' : kind === 'exam' ? f.exams.find(e => String(e.id) === value)?.title || 'Exam without a name' : kind === 'text' ? `“${value}”` : 'Written questions';
  const box = h('div.list', first.items.map(card)), more = h('button.wide', { type: 'button', style: 'margin-top:12px' }, 'Show more');
  let have = first.items.length;
  more.addEventListener('click', act(async () => { const n = await api('list', { ...want, from: have }); have += n.items.length; box.append(...n.items.map(card)); if (have >= n.total) more.remove(); }));
  return [back(), h('h1', title), s && s.topics.length > 1 && field('Topic', h('select', { onchange: e => location.replace('#folder/subject/' + value + (e.target.value === '*' ? '' : '/' + encodeURIComponent(e.target.value))) }, h('option', { value: '*' }, `All topics (${s.count})`), s.topics.map(t => h('option', { value: t.name, selected: t.name === topic }, `${t.name || 'Other'} (${t.count})`)))),
    h('p.soft.num', { style: 'margin-top:12px' }, first.total ? count(first.total, 'question') : 'Nothing found.'), box, have < first.total && more];
}

/** Underlines words that no other reading could confirm. */
function doubtful(text, words) {
  if (!words?.length) return text;
  const same = s => s.normalize('NFD').replace(/[\u200c\u200d]/g, '');
  return text.split(/([\u0980-\u09ff\u200c\u200d]+)/).map(w => words.includes(same(w)) ? h('mark', w) : w);
}

const SOURCE = { printed: 'Explanation from the source, checked', fixed: 'Explanation, corrected by AI', ai: 'Explanation written by AI', user: 'Your explanation' };
async function questionScreen(id) {
  const q = await api('question', { id: +id });
  const none = q.status === 'NO_CORRECT_OPTION';
  return [back(),
    h('div.card', h('p.ask', { style: 'font-size:19px;font-weight:600' }, doubtful(q.text, q.doubt)), q.options.length > 0 && letters({ ...q, options: q.options }), q.kind === 'mcq' && h('span.state.' + state(q), STATE[state(q)]), q.note && h('p.soft.small', { style: 'margin-top:6px' }, q.note)),
    q.status === 'NEEDS_REVIEW' && q.checked && reviewTools(q, () => go(true)),
    q.explanation && !(none && q.source === 'ai') && h('div.card', h('p.small.soft', q.source === 'printed' && !['VERIFIED', 'AI_ANSWER'].includes(q.status) ? 'Explanation from the source, not checked' : SOURCE[q.source]), h('p', { style: 'white-space:pre-line' }, q.explanation), q.old && q.source === 'fixed' && h('details', h('summary', 'What the source printed'), h('p', q.old))),
    q.similar && [h('h2', 'A similar question'), card(q.similar)],
    h('h2', 'Where it came from'),
    h('div.card', q.seen.length ? q.seen.map(s => h('div', { style: 'margin-bottom:12px' }, h('b', s.title ?? 'Exam without a name'), s.number != null && `, question ${s.number}`, h('div.small.soft', [s.book, s.bookPage && `page ${s.bookPage}`, s.file].filter(Boolean).join(', ')), thumbs(s.page, s.images))) : h('p.soft', 'Unknown'),
      q.subjectName && h('p.small', [q.subjectName, q.topic].filter(Boolean).join(' › '))),
    q.votes.length > 0 && h('details', h('summary', 'What each AI answered'), q.votes.map(v => h('p', h('b', v.option == null ? 'No option' : LETTERS[v.option]), ` ${v.model}`, h('br'), h('span.soft', v.reason)))),
    h('div.actions', h('button', { type: 'button', onclick: () => location.hash = 'edit/' + q.id }, 'Edit'), h('button.danger', { type: 'button', onclick: act(async () => { if (await ask('Delete this question?', 'It leaves your bank for good.', [['Keep', '', 'main'], ['Delete', 'yes', 'danger']]) === 'yes') { await api('delete', { id: q.id }); history.back(); } }) }, 'Delete'))
  ];
}

async function edit(id) {
  const q = await api('question', { id: +id }), s = await api('settings');
  let answer = q.status === 'NO_CORRECT_OPTION' ? -1 : q.answer;
  const text = h('textarea', q.text), why = h('textarea', q.explanation ?? ''), options = (q.options.length || q.kind === 'written' ? q.options : ['', '', '', '']).map(o => h('input', { value: o }));
  const rows = h('div'), topics = h('select'), subject = h('select', { onchange: () => fill('') }, s.subjects.map(x => h('option', { value: x.code, selected: x.code === (q.subject ?? 'other') }, x.name)));
  const fill = t => topics.replaceChildren(h('option', { value: '' }, 'Other'), ...s.subjects.find(x => x.code === subject.value).topics.map(x => h('option', { value: x, selected: x === t }, x)));
  const draw = () => rows.replaceChildren(...options.map((o, i) => h('div.row', { style: 'margin-top:8px' }, h('button.opt' + (answer === i ? '.right' : ''), { type: 'button', style: 'width:auto', 'aria-label': `${LETTERS[i]} is the right answer`, 'aria-pressed': String(answer === i), onclick: () => { answer = i; draw(); } }, h('span.dot', LETTERS[i])), o)),
    h('button.opt' + (answer === -1 ? '.right' : ''), { type: 'button', 'aria-pressed': String(answer === -1), onclick: () => { answer = -1; draw(); } }, h('span.dot', '✕'), 'No option is right'));
  fill(q.topic); draw();
  return [back(), h('h1', 'Edit question'), field('Question', text), options.length > 0 && [h('label', 'Options. Tap the circle of the right answer.'), rows], field('Explanation', why), field('Subject', subject), field('Topic', topics), q.seen.map(x => thumbs(x.page, x.images)),
    h('div.actions', h('button.main', { type: 'button', onclick: act(async () => { await api('save', { id: q.id, text: text.value, options: options.map(o => o.value), answer: answer === -1 ? null : answer, none: answer === -1, explanation: why.value, subject: subject.value, topic: topics.value }); history.back(); }) }, 'Save'))];
}

// ---- review ----

/** Tapping an option settles it. */
function reviewTools(q, after) {
  const other = q.other;
  return h('div.card', other && [h('p', h('b', 'Another reading of the same question')), h('p', other.text), letters({ options: other.options, answer: -9 }),
      h('p.small.soft', { style: 'margin-top:10px' }, 'Compare them with the page picture below.'),
      h('div.actions', [['The first is right', false], ['The second is right', true]].map(([t, second]) => h('button.main', { type: 'button', onclick: act(async () => { await api('accept', { id: q.id, second }); say('Kept. The AI checks its answer next time it works.'); }, after) }, t)), h('button', { type: 'button', onclick: () => location.hash = 'edit/' + q.id }, 'Fix it myself'))],
    !other && [h('p', h('b', 'Which answer is right?')), q.options.map((o, i) => h('button.opt', { type: 'button', onclick: act(async () => { await api('save', { id: q.id, answer: i }); say(`Saved: ${LETTERS[i]}`); }, after) }, h('span.dot', LETTERS[i]), h('span', o))),
      h('button.opt', { type: 'button', onclick: act(async () => { await api('save', { id: q.id, none: true }); say('Saved: no right option'); }, after) }, h('span.dot', '✕'), h('span', 'No option is right'))]);
}

async function review() {
  const r = await api('review');
  badge = r.items.length + r.exams.length; drawTabs('review');
  if (!badge) return [h('h1', 'Review'), h('p', 'Nothing needs your check.')];
  const again = () => go(true);
  return [h('h1', 'Review'),
    r.exams.map(e => {
      const name = h('input', { placeholder: 'Food Inspector, Food Department' }), year = h('input', { type: 'number', inputmode: 'numeric', min: 1971, max: 2100 }), known = h('select', h('option', { value: '' }, 'A new exam'), r.known.map(k => h('option', { value: k.id }, [k.name, k.year].filter(Boolean).join(', '))));
      const write = h('div', field('Exam name', name), field('Year', year));
      known.addEventListener('change', () => { write.hidden = !!known.value; });
      return h('div.card', h('h3', 'Which exam is this?'), h('p.soft', `${count(e.count, 'question')}` + (e.first != null ? `, number ${e.first} to ${e.last}` : '') + `, from ${e.book ?? e.file}`), thumbs(e.page, e.images), r.known.length > 0 && field('These questions belong to', known), write,
        h('div.actions', h('button.main', { type: 'button', onclick: act(async () => { await api('nameExam', { id: e.id, ...(known.value ? { into: +known.value } : { name: name.value, year: year.value || null }) }); say('Saved'); }, again) }, 'Save name')));
    }),
    r.items.length > 0 && h('h2', `Questions (${r.items.length})`),
    r.items.map(q => h('div.card', h('p.ask', { style: 'font-size:17px;font-weight:600' }, q.text), letters(q), h('span.state.' + q.status, STATE[q.status]), h('p.small', { style: 'margin-top:6px' }, q.note), h('button', { type: 'button', onclick: () => location.hash = q.status === 'INCOMPLETE' ? 'edit/' + q.id : 'q/' + q.id }, q.status === 'INCOMPLETE' ? 'Fill in the missing part' : 'Decide')))
  ];
}

// ---- settings ----

async function settings() {
  const [s, backups, folderName] = await Promise.all([api('settings'), api('backups'), device('folder')]);
  const again = () => go(true);
  const keyRow = k => {
    const input = h('input', { type: 'password', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', placeholder: k.end ? `Saved, ends in ${k.end}` : 'Paste key' });
    return h('div', { style: 'margin-bottom:14px' }, field(PROVIDER[k.provider], input), h('div.actions', { style: 'margin-top:8px' },
      h('button', { type: 'button', onclick: act(async () => { if (!input.value.trim()) throw new Error('Paste the key first.'); await api('setKey', { provider: k.provider, key: input.value }); say('Key saved on this phone'); }, again) }, 'Save'),
      k.end && h('button', { type: 'button', onclick: act(async () => { const r = await api('testKey', { provider: k.provider }); say(`Works: ${r.model} answered`); }) }, 'Test'),
      k.end && h('button.danger', { type: 'button', onclick: act(async () => { await api('setKey', { provider: k.provider, key: null }); say('Key removed'); }, again) }, 'Remove')));
  };
  const limit = h('input', { type: 'number', step: '0.5', min: 0, value: s.limit, inputmode: 'decimal' });
  const modelRow = role => {
    const own = s.models[role + '.own'], now = s.models[role]?.split('|') ?? [], p = h('select', Object.entries(PROVIDER).map(([v, t]) => h('option', { value: v, selected: v === now[0] }, t))), m = h('input', { value: now[1] ?? '', autocapitalize: 'off', spellcheck: 'false' });
    return h('div', { style: 'margin-bottom:16px' }, h('b', ROLE[role]), !now.length && h('p.small.soft', 'Not used: add a second key, for example OpenRouter.'), p, h('div', { style: 'height:8px' }), m, h('div.actions', { style: 'margin-top:8px' }, h('button', { type: 'button', onclick: act(async () => { await api('set', { name: 'model.' + role, value: p.value + '|' + m.value }); say('Saved'); }, again) }, 'Save'), own && h('button', { type: 'button', onclick: act(() => api('set', { name: 'model.' + role, value: '' }), again) }, 'Use the usual one')));
  };
  async function restore(offer) {
    const i = await offer(), s = await api('home');
    const how = s.questions === 0 ? 'replace' : await ask(`Backup from ${when(i.time)}`, `It holds ${count(i.questions, 'question')} from ${count(i.exams, 'exam')}. Your phone has ${count(s.questions, 'question')} now, and they are backed up first.`, [['Add to what I have', 'merge', 'main'], ['Replace everything', 'replace', 'danger'], ['Cancel', '']]);
    if (!how) return;
    say(`Done. You now have ${count(await api('restore', { merge: how === 'merge' }), 'question')}.`); await go(true);
  }
  return [h('h1', 'Settings'),
    h('h2', { style: 'margin-top:0' }, 'AI keys'),
    h('div.card', h('p', 'Keys stay on this phone, locked by Android. They are never put in a backup.'), h('label.button.wide', 'Import keys from a JSON file', filePicker('.json,application/json,text/plain', false, async ([f]) => { const r = await api('importKeys', { text: await f.text() }); say(`Saved: ${r.saved.map(p => PROVIDER[p]).join(', ')}` + (r.extra ? '. Only one key per company is used.' : '')); await again(); })), h('div', { style: 'height:14px' }), s.keys.slice(0, 3).map(keyRow), h('details', { open: s.keys.slice(3).some(k => k.end) }, h('summary', 'Other companies'), s.keys.slice(3).map(keyRow))),
    h('h2', 'Cost'),
    h('div.card', h('div.row', h('span', 'Spent this month'), h('b.num', money(s.spent))), field('Stop when a month reaches (US dollars)', limit), h('div.actions', { style: 'margin-top:8px' }, h('button', { type: 'button', onclick: act(async () => { await api('set', { name: 'limit', value: limit.value }); say('Limit saved'); }, again) }, 'Save limit')),
      s.freeToday > 0 && h('p.small.soft', { style: 'margin-top:12px' }, `${count(s.freeToday, 'free Gemini request')} used today`),
      s.usage.length > 0 && h('details', h('summary', 'Last 30 days'), s.usage.map(u => h('div.row.small', h('span', `${u.model} (${count(u.requests, 'request')})`), h('span.num', u.cost ? money(u.cost) : 'free'))))),
    h('h2', 'Backup'),
    h('div.card', h('p', s.lastBackup ? `Last backup: ${when(s.lastBackup)}.` : 'No backup yet.', ' One is made after every import and once a day. The last 15 are kept.'),
      onPhone && h('p.small.soft', folderName ? `Also copied to your folder “${folderName}”.` : 'Choose a folder too. Backups kept only inside the app are lost if you uninstall it.'),
      h('div.actions', h('button.main', { type: 'button', onclick: act(async () => say(await api('backupNow') ?? 'Backup made and checked'), again) }, 'Back up now'),
        onPhone && h('button', { type: 'button', onclick: act(async () => { if (await device('saveCopy')) say('Copy saved'); }) }, 'Save a copy to Google Drive'),
        onPhone && h('button', { type: 'button', onclick: act(async () => { if (await device('pickFolder')) say('Folder chosen. Backups go there too.'); }, again) }, folderName ? 'Change folder' : 'Choose a folder')),
      h('details', h('summary', 'Restore'), h('label.button.wide', { style: 'margin-bottom:12px' }, 'Choose a backup file', filePicker('.zip,application/zip,application/octet-stream', false, async ([f]) => restore(async () => api('offer', { data: await base64(f) })))),
        backups.map(b => h('div.row', { style: 'margin-bottom:8px' }, h('span', when(b.time), h('br'), h('span.small.soft', count(b.questions, 'question'))), h('button', { type: 'button', onclick: act(() => restore(() => api('offerOwn', { name: b.name }))) }, 'Restore'))))),
    h('details', h('summary', 'Which AI does what'), h('p.small.soft', 'The app chooses by itself from your keys. Change this only if a model stops working.'), Object.keys(ROLE).map(modelRow)),
    h('p.small.soft', { style: 'margin-top:20px' }, 'Job Prep ', (await device('version')) ?? 'on a computer')
  ];
}

// ---- start ----

async function fromOtherApps() {
  const names = await device('inbox');
  if (!names?.length || getting) return;
  const files = await Promise.all(names.map(async n => { const b = await (await fetch('inbox/' + encodeURIComponent(n))).blob(); return new File([b], n, { type: b.type }); }));
  await device('inboxClear');
  location.hash = 'add';
  await act(() => take(files))();
}
window.phoneShared = () => fromOtherApps();
/** Android's back button. Returns false when the app should close. */
window.phoneBack = () => {
  const d = [...document.querySelectorAll('dialog[open]')].pop();
  if (d) { d.close(); return true; }
  if (!location.hash || location.hash === '#home') return false;
  if (['#bank', '#add', '#review', '#settings'].includes(location.hash)) location.hash = 'home'; else history.back();
  return true;
};
addEventListener('unhandledrejection', e => say(e.reason?.message ?? 'Something went wrong'));
await go();
api('backupDue').then(w => w && say(w)).catch(e => say(e.message));
fromOtherApps();
