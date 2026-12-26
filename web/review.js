// The review desk. One question at a time with its picture, or a list to choose many at once.
import { api } from './phone.js';
import { locate, cutOut } from './prepare.js';
import { h, btn, act, ask, say, hush, count, day, LETTERS, KIND, FORM, PARTS, STATE, stateOf, sourceButton, hostOf, cutting, pageView, thumbs, grow, doubtful, differences, pieces, brief, jobCard, busy, plainEnd, field, makers } from './ui.js';
import { askButton, readyApp } from './askai.js';
import { examField } from './exam.js';
import { practise } from './practice.js';

const GROUP = { look: 'Look closely', ready: 'Ready to approve' }, OTHER = { old: 'Answers that may be out of date', rejected: 'Rejected' }, MANY = { mcq: 'MCQ', written: 'Written questions', note: 'Notes', word: 'Words' };
/** Why something needs a look of its own. */
const WHY_LOOK = { open: 'No AI has checked this yet.', differ: 'The AIs do not agree.', missing: 'A part of it was not found.', none: 'No option seems to be right.', unread: 'Not compared with its picture yet.', word: 'It has a word the phone does not know.', time: 'The answer can change with time.', drawing: 'It needs its drawing.', written: 'Compare it with its picture.', news: 'This comes from the web. Open its source if you are not sure.', problem: 'Something may be wrong here.' };
let filter = null, exam = null, kind = null, listing = false, at = null, subjects = null, hide = false;
const chosen = new Set();

export async function review(go, want) {
  if (want) { filter = GROUP[want] || OTHER[want] ? want : null; kind = MANY[want] ? want : null; exam = null; at = null; listing = false; chosen.clear(); history.replaceState(null, '', '#review'); }
  const get = () => api('queue', { filter: filter ?? 'look', exam, kind });
  let [q, s] = await Promise.all([get(), api('status'), ready()]);
  const n = q.counts, redo = () => go(true);
  // Whatever became empty is left by itself.
  if (OTHER[filter] && !q.ids.length) { filter = null; return review(go); }
  if (!n.all && (kind || exam)) { kind = exam = null; return review(go); }
  if (!OTHER[filter]) { const to = filter && n[filter] ? filter : n.look ? 'look' : 'ready'; if (to !== (filter ?? 'look')) { filter = to; q = await get(); } filter = to; }
  const chips = h('div.seg.desk', { role: 'group', 'aria-label': 'Show' }, Object.entries(GROUP).map(([k, t]) => btn([t, h('br'), h('b.num', String(n[k]))], () => { filter = k; at = null; chosen.clear(); redo(); }, '', { 'aria-pressed': String(filter === k), 'data-k': k })));
  const only = [OTHER[filter], kind && MANY[kind], exam && (q.exams.find(e => e.id === exam)?.title ?? 'Exam without a name')].filter(Boolean), all = () => { filter = OTHER[filter] ? null : filter; exam = kind = null; at = null; chosen.clear(); redo(); };
  const head = h('div.row.top', h('h1', 'Review'), h('div.row', q.ids.length > 1 && btn(listing ? 'One by one' : 'Select', () => { listing = !listing; chosen.clear(); redo(); }, 'plain'), btn('Options', () => options(q, redo), 'plain')));
  const job = busy(s) && !plainEnd(s) && jobCard(s, redo), showing = only.length > 0 && h('div.row.only', h('span', 'Only: ', h('b', only.join(', '))), btn('Show all', all, 'plain'));
  const soon = n.checking > 0 && h('p.small.soft', `${n.checking.toLocaleString('en')} more ${n.checking === 1 ? 'is' : 'are'} being checked by the AI right now.`);
  if (!n.all && n.checking && !OTHER[filter]) return [head, job, soon];
  if (!n.all && !OTHER[filter]) return [head, job, h('div.empty', h('h2', 'The desk is clear'), h('p', 'Everything you have was seen by you. What is new waits here first.'), btn('Add', () => location.hash = 'add', 'main'))];
  const body = h('div');
  if (listing) list(body, q, redo); else one(body, q, redo);
  return [head, showing, job, !OTHER[filter] && chips, soon, filter === 'ready' && !listing && q.ids.length > 1 && together(q, redo), filter === 'look' && q.pages?.length > 0 && compare(q, redo), body];
}

/** Everything nothing speaks against, with one tap. */
const together = (q, redo) => h('section.note', h('p', h('b', `These ${q.ids.length.toLocaleString('en')} are clear. `), 'Their answers are confirmed and nothing looks wrong. Approve them together, or look at each one below.'), h('div.actions', btn(`Approve all ${q.ids.length.toLocaleString('en')}`, act(async () => approveMany(q.ids, redo)), 'main')));
/** Questions from older imports, whose pages the phone has read only in part. */
const compare = (q, redo) => h('section.note', h('p', `${count(q.held.unread, 'question')} not compared with ${q.held.unread === 1 ? 'its' : 'their'} picture yet. The phone can do that itself.`), btn(`Compare ${count(q.pages.length, 'page')} now`, act(async e => { const b = e.currentTarget; let i = 0; for (const p of q.pages) { b.textContent = `Reading page ${++i} of ${q.pages.length}…`; await locate(p.id, p.images).catch(() => {}); } }, redo)));
async function approveMany(ids, redo) {
  const r = await api('approveMany', { ids });
  chosen.clear(); listing = false; at = null;
  dispatchEvent(new CustomEvent('desk', { detail: r.left }));
  await redo();
  say(`${r.approved.toLocaleString('en')} approved` + (r.held ? `, ${r.held} left for you` : ''), act(async () => { await api('undo', { token: r.undo }); await redo(); say('Undone'); }));
}

async function options(q, redo) {
  const n = q.counts, some = Object.entries(MANY).filter(([k]) => n.kinds[k] || k === kind);
  const what = h('select', h('option', { value: '' }, 'Everything'), some.map(([k, t]) => h('option', { value: k, selected: k === kind }, `${t} (${n.kinds[k]})`)));
  const pick = h('select', h('option', { value: '' }, 'All exams'), q.exams.map(e => h('option', { value: e.id, selected: e.id === exam }, `${e.title ?? 'Exam without a name'} (${e.count})`)));
  const cover = h('input', { type: 'checkbox', checked: hide }), more = Object.entries(OTHER).filter(([k]) => n[k] > 0);
  const r = await ask('Review options', [some.length > 1 && field('Show', what), q.exams.length > 1 && field('Only from', pick), h('label.tick', { style: 'margin-top:16px' }, cover, h('span', h('b', 'Let me answer first'), h('br'), h('span.small.soft', 'Hides the answer and the AIs’ opinions until you tap your own answer. Slower, but you catch more mistakes and already practise.'))),
    more.length > 0 && h('div.lines', { style: 'margin-top:16px' }, more.map(([k, t]) => h('button.folder', { type: 'button', onclick: e => e.currentTarget.closest('dialog').close(k) }, h('span', t), h('span.soft.num', String(n[k])))))].filter(Boolean), [['Done', 'ok', 'main']]);
  if (!r) return;
  if (OTHER[r]) { filter = r; kind = exam = null; } else { kind = what.value || null; exam = pick.value ? +pick.value : null; }
  at = null;
  if (hide !== cover.checked) { hide = cover.checked; await api('set', { name: 'review.hide', value: hide ? '1' : '' }); }
  redo();
}

/** The form that gives a name to an exam whose heading was not on any page. */
function nameForm(e, redo) {
  const w = { way: null, exam: null };
  return h('section', h('p.soft', `${count(e.count, 'question')}, ` + (e.first != null ? `number ${e.first} to ${e.last}, ` : '') + `from ${e.file}`), thumbs(e.page, e.images), examField(w, { find: false, none: false }),
    h('div.actions', btn('Save name', act(async () => { if (!w.exam) throw new Error('Choose the exam first.'); await api('nameExam', { id: e.id, ...(w.exam.id ? { into: w.exam.id } : { name: w.exam.name, year: w.exam.year }) }); say('Exam name saved'); await redo(); }), 'main')));
}
export async function names(go) {
  const r = await api('unnamed');
  return [btn('‹ Back', () => history.back(), 'plain back'), h('h1', 'Exams without a name'), r.exams.length ? r.exams.map(e => nameForm(e, () => go(true))) : h('p', 'Every exam has a name.')];
}
async function askName(id, redo) {
  const r = await api('unnamed'), e = r.exams.find(x => x.id === id);
  if (!e) return redo();
  const d = h('dialog', { onclose: () => d.remove() }, h('h3', 'Which exam is this?'), nameForm(e, () => { d.close(); redo(); }), btn('Cancel', () => d.close(), 'plain'));
  document.body.append(d); d.showModal();
}

// ---- one by one ----

function one(body, q, redo) {
  let ids = q.ids, i = Math.max(0, ids.indexOf(at));
  const ready = new Map();
  const fetchOne = id => { if (!ready.has(id)) ready.set(id, api('cards', { ids: [id] }).then(r => r[0])); return ready.get(id); };
  const show = async () => {
    if (!ids.length) return redo();
    i = Math.min(i, ids.length - 1); at = ids[i];
    const mine = at, card = await fetchOne(mine);
    if (at !== mine || !body.isConnected && body.childNodes.length) return;
    if (!card) { ids = ids.filter(x => x !== mine); return show(); }
    body.replaceChildren(sheetOf(card, { place: `${i + 1} of ${ids.length}`, prev: i > 0 && (() => { i--; show(); }), next: i < ids.length - 1 && (() => { i++; show(); }), stale: filter === 'old', done, reload: () => { ready.delete(mine); return show(); }, redo }));
    ids.slice(i + 1, i + 3).forEach(fetchOne);
  };
  const done = (id, r, word) => {
    ids = ids.filter(x => x !== id); ready.delete(id);
    dispatchEvent(new CustomEvent('desk', { detail: r.left }));
    if (r.undo) say(word, act(async () => { const back = await api('undo', { token: r.undo }); ids = [...ids.slice(0, i), back, ...ids.slice(i)]; ready.delete(back); at = back; i = ids.indexOf(back); await show(); }));
    if (!ids.length) return redo();
    recount();
    show(); scrollTo({ top: Math.min(scrollY, body.offsetTop - 8) });
  };
  const recount = async () => { const n = (await api('queue', { filter, exam, kind })).counts; document.querySelectorAll('.desk button').forEach(b => { b.querySelector('b').textContent = String(n[b.dataset.k]); }); };
  show();
}

const WHY = { printed: 'From the source', fixed: 'Corrected by AI', ai: 'Written by AI', user: 'Your words' };

/** Text that turns into a writing field when tapped. busy(true) is called while it is written in. */
function writing(get, set, look, label, tag = 'div', busy = () => {}) {
  const box = h(tag + '.writable', { tabIndex: 0, role: 'button', 'aria-label': 'Edit ' + label });
  const rest = () => box.replaceChildren(...[look(get())].flat(5));
  const start = () => {
    if (box.querySelector('textarea')) return;
    const t = grow(h('textarea', { rows: 1, 'aria-label': label })); t.value = get();
    t.addEventListener('input', () => set(t.value)); t.addEventListener('blur', () => { set(t.value.trim()); rest(); busy(false); });
    box.replaceChildren(t); busy(true); t.focus(); t.setSelectionRange(t.value.length, t.value.length);
  };
  box.addEventListener('click', start); box.addEventListener('keydown', e => { if (e.key === 'Enter' && e.target === box) { e.preventDefault(); start(); } });
  box.start = start; rest(); return box;
}

/** Subject, topic, and whether it can change with time. */
function folders(q, edit) {
  const topics = h('select', { 'aria-label': 'Topic', onchange: () => { edit.topic = topics.value; } }), subject = h('select', { 'aria-label': 'Subject', onchange: () => { edit.subject = subject.value; edit.topic = ''; fill(); } }, !edit.subject && h('option', { value: '' }, 'Choose a subject'), subjects.map(x => h('option', { value: x.code, selected: x.code === edit.subject }, x.name)));
  const fill = () => topics.replaceChildren(h('option', { value: '' }, 'No topic'), ...(subjects.find(x => x.code === edit.subject)?.topics ?? []).map(t => h('option', { value: t, selected: t === edit.topic }, t)));
  fill();
  const lasting = h('input', { type: 'checkbox', checked: q.changes === true, onchange: () => { edit.changes = lasting.checked; } });
  return [h('div.two', subject, topics), h('label.tick.lasting', lasting, h('span', q.kind === 'mcq' ? 'The answer can change with time' : 'This can change with time'))];
}

/** Where something comes from, in a few words. */
const origin = (q, seen) => q.link ? seen?.file ?? 'From the web' : seen?.title ?? (q.facts ? 'From questions in your bank' : q.own != null ? 'From your text' : seen?.exam ? 'Exam without a name' : seen?.file ? 'From ' + seen.file.replace(/\.pdf$/i, '') : q.made ? 'Made by AI' : 'Not from an exam');
const pager = nav => h('span.row.pager', nav.prev && btn('‹', nav.prev, 'plain', { 'aria-label': 'Previous one' }), h('span.num', nav.place), nav.next && btn('›', nav.next, 'plain', { 'aria-label': 'Next one' }));
/** The row that decides. body() gives what is saved. */
const decision = (q, nav, body, check = () => {}) => q.review === 2 ? [btn('Bring back to review', act(async () => { await api('reopen', { ids: [q.id] }); say('It waits for review again'); nav.redo(); }), 'main')] : [
  btn(q.review === 1 ? 'Remove' : 'Reject', act(async () => nav.done(q.id, await api('reject', { ids: [q.id] }), q.review === 1 ? 'Removed from the bank' : 'Rejected')), 'danger'),
  btn(nav.stale ? 'Still right' : q.review === 1 ? 'Save' : 'Approve', act(async () => { document.activeElement?.blur?.(); check(); hush(); nav.done(q.id, await api('approve', body()), nav.stale ? 'Confirmed for now' : q.review === 1 ? 'Saved' : 'Approved'); }), 'main', { 'data-do': 'approve' })];

/** Two AIs have read the question differently, and the phone cannot tell who is right. take() uses the other reading, draw() shows what is left. */
const otherReading = (q, take, draw) => q.other && h('div.note.warn', h('b', 'Another reading of this question differs'), h('p.small.soft', 'Compare the underlined words with the picture.'), h('p', { style: 'font-weight:600' }, differences(q.other.text, q.text)),
  q.other.options.map((o, i) => h('p', { style: 'margin:0 0 2px' }, LETTERS[i] + ') ', differences(o, q.options.join(' ')))),
  h('div.actions', btn('Use this one', e => { take(); q.doubt = null; q.other = null; draw(); e.currentTarget.closest('.note').remove(); say('Taken over. Approve when it matches the picture.'); }), btn('Keep mine', e => { q.other = null; draw(); e.currentTarget.closest('.note').remove(); }, 'plain')));

export const sheetOf = (q, nav) => q.kind === 'mcq' ? paper(q, nav) : cardPaper(q, nav);

function paper(q, nav) {
  const edit = { text: q.text, options: [...q.options], explanation: q.explanation ?? '', subject: q.subject ?? '', topic: q.topic ?? '', changes: q.changes };
  // When the checks disagree, no answer is chosen beforehand: the person decides, not the machine.
  const open = q.kind === 'mcq' && (q.status === 'NEEDS_REVIEW' || (q.answer == null && q.status !== 'NO_CORRECT_OPTION'));
  let answer = open || (hide && q.review === 0) ? null : q.status === 'NO_CORRECT_OPTION' ? -1 : q.answer, covered = hide && q.review === 0 && q.kind === 'mcq' && !open;
  const seen = q.seen.find(s => s.page === q.page) ?? q.seen[0];

  const picture = h('div.picture');
  const showPicture = () => { const c = cutting(q); picture.replaceChildren(...[c ?? h('p.soft', 'There is no picture for this question.'), c && !q.place?.q?.length && h('p.small.soft', q.lined ? 'The exact spot was not found. This is the start of its page.' : 'Finding the question on its page…'), c && h('div.pictools', btn('Whole page', () => pageView(q), 'plain'))].filter(Boolean)); };
  showPicture();
  if (q.page && q.images && !q.lined) locate(q.page, q.images).then(async () => { const n = (await api('cards', { ids: [q.id] }))[0]; if (n && picture.isConnected) { q.place = n.place; q.lined = true; showPicture(); drawReason(); } }).catch(e => { if (picture.isConnected) { q.lined = true; showPicture(); if (!/no longer on the phone/.test(e.message)) say(e.message); } });

  const writable = (get, set, look, label, tag) => writing(get, set, look, label, tag, on => picture.classList.toggle('stick', on));

  const sheet = h('div.answers'), opinions = h('div'), letters = h('div.says', { 'aria-label': 'Opinions' }), bar = h('div.decide.wrap', letters);
  const circle = (i, label) => btn(h('span.dot', i < 0 ? '✕' : LETTERS[i] ?? '?'), () => { answer = i; if (covered) covered = false; draw(); }, 'pick-one' + (answer === i ? '.right' : ''), { 'aria-label': label, 'aria-pressed': String(answer === i) });
  const draw = () => {
    sheet.replaceChildren(...(q.kind !== 'mcq' ? [] : [...edit.options.map((o, i) => h('div.line' + (answer === i ? '.right' : ''), circle(i, `${LETTERS[i]} is the right answer`), writable(() => edit.options[i], v => { edit.options[i] = v; }, v => !v ? h('span.soft', 'Tap to write this option') : q.other ? differences(v, q.other.options.join(' ')) : doubtful(v, q.doubt, q.unclear), `option ${LETTERS[i]}`))),
      h('div.line' + (answer === -1 ? '.right' : ''), circle(-1, 'No option is right'), h('span.soft', 'No option is right')),
      edit.options.length < 5 && (q.status === 'INCOMPLETE' || edit.options.length < 4) && btn('Add an option', () => { edit.options.push(''); draw(); }, 'plain')].filter(Boolean)));
    const o = covered ? { says: [h('span.small.soft', 'Tap your own answer first. Then you see the opinions.')] } : opinion(q, answer, open);
    letters.replaceChildren(...(o.says ?? [])); letters.hidden = !o.says?.length; opinions.replaceChildren(...[o.why].flat().filter(Boolean));
  };
  draw();

  const filed = folders(q, edit);
  const asked = Math.max(0, ...q.seen.map(s => +(/\b(19|20)\d\d\b/.exec(s.title ?? '')?.[0] ?? 0))), stale = nav.stale;
  const time = q.changes && (stale ? `This answer can change with time. ${q.confirmed ? `You last confirmed it on ${day(q.confirmed)}.` : ''} Is it still right?` : q.review === 0 && asked && asked < new Date().getFullYear() ? `This answer can change with time, and the paper is from ${asked}. Is it still right today?` : null);

  const other = otherReading(q, () => { edit.text = q.other.text; edit.options = [...q.other.options]; }, () => { words.replaceWith(words = question()); draw(); });

  const question = () => writable(() => edit.text, v => { edit.text = v; }, v => !v ? h('span.soft', 'Tap to write the question') : q.other ? differences(v, q.other.text) : doubtful(v, q.doubt, q.unclear), 'the question', 'div.ask');
  let words = question();

  let why = q.source;
  const reason = h('div');
  const drawReason = () => reason.replaceChildren(...[h('div.row', h('b', 'Explanation'), h('span.small.soft', edit.explanation ? WHY[why] ?? '' : '')),
    ['printed', 'fixed'].includes(q.source) && cutting(q, 'x'),
    writable(() => edit.explanation, v => { if (v !== edit.explanation) why = 'user'; edit.explanation = v; }, v => v || h('span.soft', 'None yet. Tap to write one.'), 'the explanation'),
    q.source === 'fixed' && q.old && h('details', h('summary', 'What the source printed'), h('p', q.old), btn('Use the printed one', () => { edit.explanation = q.old; why = 'printed'; drawReason(); }))].filter(Boolean));
  drawReason();

  const body = () => ({ id: q.id, text: edit.text, options: edit.options.filter((o, i) => o.trim() || i < q.options.length), answer: answer === -1 || answer == null ? null : answer, none: answer === -1, explanation: edit.explanation, subject: edit.subject, topic: edit.topic, changes: edit.changes });
  bar.append(...decision(q, nav, body, () => { if (answer == null) throw new Error('Tap the circle of the right answer first.'); }));

  return h('article.paper',
    h('div.row.small.soft', h('span', !seen?.title && seen?.exam ? btn('Name this exam', () => askName(seen.exam, () => nav.reload ? nav.reload() : nav.redo()), 'inline') : origin(q, seen), seen?.number != null && `, question ${seen.number}`), pager(nav)),
    q.link && h('div.note', h('p.small', WHY_LOOK.news), sourceButton(q, 'Open ' + hostOf(q))),
    q.made && !q.link && h('p.small.soft', { style: 'margin:0 0 6px' }, h('b', 'Made by AI'), ` ${q.own ? 'from your text' : 'from this page'}. Check the answer and the other options.`), q.why && !['missing', 'word', 'news', time && 'time', q.other && 'differ'].includes(q.why) && h('p.small.state.NEEDS_REVIEW', { style: 'margin:0 0 6px' }, WHY_LOOK[q.why]),
    q.own || q.link ? null : picture, q.own && h('details.source', h('summary', 'Your text'), h('p', q.own)), time && h('p.note.warn', time), q.status === 'INCOMPLETE' && h('div.note.warn', h('p', 'A part of this question was not found. ', q.page && q.images ? 'Let the AI read its picture again, or fill it in yourself.' : 'Fill it in yourself, or reject it.'), q.page && q.images > 0 && btn('Read it again', act(() => again([q], nav.redo, 'reading')))), other, !other && q.unclear.length > 0 && h('p.small.soft', { style: 'margin:4px 0 0' }, 'Compare the underlined words with the picture.'), words, sheet, opinions,
    h('hr'), reason, h('hr'), filed,
    q.seen.filter(s => s !== seen && s.title).length > 0 && h('p.small.soft', 'Also asked in ' + q.seen.filter(s => s !== seen && s.title).map(s => s.title).join(', ')),
    q.similar && h('details', h('summary', 'A similar question is in your bank'), h('p', q.similar.text), h('p.soft', q.similar.options.map((o, i) => `${LETTERS[i]}) ${o}`).join('  '))),
    h('div.help', askButton(q), q.review === 1 && q.sum && btn('Same type, new numbers', act(async e => { const b = e.currentTarget; b.textContent = 'Making new ones…'; try { await practise(q); } finally { b.textContent = 'Same type, new numbers'; } })), !q.link && btn('Ask the AI again', act(() => again([q], nav.redo)))), bar);
}

// ---- notes, words and written questions ----

/** A line as single words, so each can be hidden with a tap. Signs and spaces stand alone. */
const tokens = line => pieces(line).flatMap(([t, hid]) => t.split(/(\s+|[।,;:!?()"“”‘’]+)/).filter(Boolean).map(x => ({ t: x, hid, gap: /^[\s।,;:!?()"“”‘’]+$/.test(x) })));
const joined = list => {
  let out = '', open = false;
  list.forEach((w, i) => {
    const hid = w.gap && !w.hid ? /^\s+$/.test(w.t) && !!list[i - 1]?.hid && !!list[i + 1]?.hid : w.hid && !(w.gap && (!list[i - 1]?.hid || !list[i + 1]?.hid));
    if (hid !== open) { out += hid ? '[[' : ']]'; open = hid; }
    out += w.t;
  });
  return out + (open ? ']]' : '');
};
/** After the text of a line was changed, the same words are hidden again where they still stand. */
const hideAgain = (text, before) => pieces(before).filter(([, hid]) => hid).reduce((t, [w]) => { const at = t.indexOf(w); return at < 0 || t.lastIndexOf('[[', at) > t.lastIndexOf(']]', at) ? t : `${t.slice(0, at)}[[${w}]]${t.slice(at + w.length)}`; }, text);

/** What the AI added from its own knowledge stands apart, because it is not in the source. [from], [n]: where these lines are. */
function noteLines(edit, from, n) {
  const box = h('div.notelines');
  const line = i => {
    const row = h('div.noteline');
    const rest = () => {
      const list = tokens(edit.lines[i]), words = h('p'), change = () => { edit.lines[i] = joined(list); rest(); };
      for (let k = 0; k < list.length; k++) {
        const w = list[k];
        if (!w.hid) { words.append(w.gap ? w.t : h('span.w', { onclick: () => { w.hid = true; change(); } }, w.t)); continue; }
        const from = k; while (list[k + 1]?.hid) k++;
        words.append(btn(list.slice(from, k + 1).map(x => x.t).join(''), () => { list.slice(from, k + 1).forEach(x => { x.hid = false; }); change(); }, 'hid', { 'aria-label': `${list.slice(from, k + 1).map(x => x.t).join('')}, hidden. Tap to show it.` }));
      }
      row.replaceChildren(words, btn('Edit', write, 'plain.small'));
    };
    const write = () => {
      const was = edit.lines[i], t = grow(h('textarea', { rows: 1, 'aria-label': 'This line' })); t.value = pieces(was).map(([x]) => x).join('');
      t.addEventListener('input', () => { edit.lines[i] = hideAgain(t.value, was); });
      t.addEventListener('blur', () => { if (!t.value.trim()) { edit.lines.splice(i, 1); if (i < from) from--; else if (i < from + n) n--; draw(); } else { edit.lines[i] = hideAgain(t.value.trim(), was); rest(); } });
      row.replaceChildren(t); t.focus();
    };
    edit.lines[i] ? rest() : setTimeout(write);
    if (!edit.lines[i]) row.replaceChildren(h('p.soft', '…'));
    return row;
  };
  const draw = () => {
    const rows = edit.lines.map((_, i) => line(i));
    box.replaceChildren(...[rows.slice(0, from), n > 0 && h('div.added', h('p.small.soft', 'Added by the AI from its own knowledge:'), rows.slice(from, from + n)), rows.slice(from + n), btn('Add a line', () => { edit.lines.push(''); draw(); }, 'plain')].flat().filter(Boolean));
  };
  draw();
  return box;
}

function cardPaper(q, nav) {
  const edit = { text: q.text, lines: [...q.options], explanation: q.explanation ?? '', tip: q.tip ?? '', subject: q.subject ?? '', topic: q.topic ?? '', changes: q.changes, form: q.form, marks: q.printedMarks ?? '' }, seen = q.seen.find(s => s.page === q.page) ?? q.seen[0], paper = q.kind === 'written';
  const heading = () => writing(() => edit.text, v => { edit.text = v; }, v => !v ? h('span.soft', 'Tap to write') : paper ? q.other ? differences(v, q.other.text) : doubtful(v, q.doubt, q.unclear) : v, { note: 'the heading', word: 'the word' }[q.kind] ?? 'the question', 'div.ask');
  let head = heading();
  const other = paper && otherReading(q, () => { edit.text = q.other.text; }, () => head.replaceWith(head = heading()));
  const small = (label, i) => h('div.part', h('span.small.soft', label), writing(() => edit.lines[i] ?? '', v => { edit.lines[i] = v; }, v => v || h('span.soft', '–'), label.toLowerCase()));
  const points = h('div.notelines'), drawPoints = () => points.replaceChildren(...edit.lines.map((_, i) => h('div.noteline', writing(() => edit.lines[i], v => { edit.lines[i] = v; }, v => v || h('span.soft', '(empty, will be left out)'), 'this point'))), btn('Add a point', () => { edit.lines.push(''); drawPoints(); points.querySelectorAll('.writable')[edit.lines.length - 1].start(); }, 'plain'));
  if (paper) drawPoints();
  // The kind and the marks decide how long the answer should be and how much time it gets.
  const marks = h('input', { type: 'number', inputmode: 'numeric', min: 1, max: 200, value: String(edit.marks), placeholder: `usually ${q.marks}`, oninput: () => { edit.marks = marks.value; } }), sort = paper && h('div.two', { style: 'margin-bottom:14px' }, field('Kind', h('select', { onchange: e => { edit.form = e.target.value; } }, Object.entries(FORM).map(([k, t]) => h('option', { value: k, selected: k === q.form }, t)))), field('Marks', marks));
  const trick = writing(() => edit.tip, v => { edit.tip = v; }, v => v || h('span.soft', 'Tap to write your own trick.'), 'how to remember it');
  const answer = h('div'), drawAnswer = () => answer.replaceChildren(writing(() => edit.explanation, v => { edit.explanation = v; }, v => v || h('span.soft', 'None yet. Tap to write one.'), 'the model answer'));
  drawAnswer();
  const middle = [...(q.kind === 'note' ? [h('p.small.soft', { style: 'margin:0 0 4px' }, 'Tap a word to hide it for learning, or to show it again.'), noteLines(edit, q.added?.[0] ?? 0, q.added?.length ?? 0)]
    : q.kind === 'word' ? PARTS.map(small)
    : [h('h4', 'Points of a full answer'), points, h('h4', 'Model answer'), answer,
      q.old && q.old !== q.explanation && h('details', h('summary', 'What the source printed'), h('p', { style: 'white-space:pre-line' }, q.old), btn('Use the printed one', e => { edit.explanation = q.old; drawAnswer(); e.currentTarget.closest('details').open = false; }))]), h('h4', 'How to remember it'), trick];
  // The AI writes it new. Until then the present one stays, and what was approved waits in Review again.
  const better = btn(paper && !q.explanation ? 'Let the AI write it' : 'Let the AI write it better', act(async () => {
    if (q.note === 'You wrote this.' && await ask('Let the AI write it new?', 'What you wrote yourself is replaced.', [['Yes, write it new', 'yes', 'main'], ['Cancel', '']]) !== 'yes') return;
    await api('improve', { ids: [q.id] }); say('The AI writes it now. It waits in Review.'); nav.redo();
  }));
  const body = () => ({ id: q.id, text: edit.text, options: edit.lines, explanation: edit.explanation, tip: edit.tip, subject: edit.subject, topic: edit.topic, changes: edit.changes, ...(paper ? { form: edit.form, marks: +edit.marks || null } : {}) });
  const why = paper && q.why === 'open' && !q.explanation ? 'There is no model answer yet.' : paper && q.why === 'written' && !q.explanation ? 'The AI wrote no answer for this one. Write it yourself, or approve it as it is.' : WHY_LOOK[q.why];
  const short = q.own && q.own.length < 400, picture = q.page && q.images ? cutting(q) : null;
  return h('article.paper',
    h('div.row.small.soft', h('span', h('b', KIND[q.kind]), ', ' + origin(q, seen).replace(/^./, c => c.toLowerCase()), seen?.number != null && `, question ${seen.number}`), pager(nav)),
    q.why === 'differ' && other ? null : q.why === 'problem' ? h('div.note.warn', !q.note?.startsWith('No second AI') && h('b', WHY_LOOK.problem), h('p', q.note)) : q.why ? h('p.small.state.NEEDS_REVIEW', { style: 'margin:0 0 6px' }, why) : null,
    paper && picture, other, head, paper && q.unclear.length > 0 && picture && h('p.small.soft', 'Compare the underlined words with the picture.'), middle,
    q.own && h('details.source', { open: !!short }, h('summary', q.facts ? 'The questions it was made from' : 'Your text'), h('p', q.own)), !paper && picture && h('details.source', h('summary', 'The page it comes from'), picture),
    h('div.help', askButton(q), q.review !== 2 && better), h('hr'), sort, folders(q, edit), h('div.decide.wrap', decision(q, nav, body)));
}

/** What the source and each AI say, side by side. */
function opinion(q, answer, open) {
  if (q.kind !== 'mcq' || q.link) return {};
  const says = [q.printed != null && { who: q.made ? 'Maker' : 'Source', option: q.printed === 'none' ? null : +q.printed, none: q.printed === 'none' }, ...makers(q.votes).map((who, i) => ({ who, option: q.votes[i].option, none: q.votes[i].option == null, why: q.votes[i].reason }))].filter(Boolean);
  if (!says.length) return { says: q.checked ? [] : [h('span.small.soft', 'The AI has not checked this answer yet.')] };
  const same = says.every(s => s.option === says[0].option && s.none === says[0].none);
  return {
    says: [open && !same && h('b.small', 'You decide'), ...says.map(s => h('span.says-one' + (answer != null && (s.none ? answer !== -1 : s.option !== answer) ? '.off' : ''), h('span', s.who), h('span.dot', s.none ? '✕' : LETTERS[s.option] ?? '?')))].filter(Boolean),
    why: (says.some(s => s.why) || q.note) && h('details', { open: open && !same }, h('summary', 'What each AI thinks'), q.note && h('p.soft', q.note), says.filter(s => s.why).map(s => h('p', h('b', `${s.who}, ${s.none ? 'no option' : LETTERS[s.option]}: `), s.why)))
  };
}

// ---- asking the AI again ----

async function again(cards, redo, want) {
  const n = cards.length, can = cards.filter(q => q.page && q.images).length;
  const how = want ?? await ask(n === 1 ? 'Ask the AI again' : `Check ${n} questions again`, h('div', h('p', h('b', 'Answer: '), 'the AIs solve it once more and check the explanation.'), can > 0 && h('p', h('b', 'Picture: '), 'a second AI copies the text again from an enlarged picture. Use it when you doubt the spelling.')),
    [['Answer', 'answers', 'main'], can > 0 && ['Picture', 'reading'], can > 0 && ['Both', 'both']].filter(Boolean));
  if (!how) return;
  const ids = cards.map(q => q.id), reading = how !== 'answers';
  if (reading) {
    let done = 0;
    for (const q of cards) {
      if (!q.page || !q.images) continue;
      say(`Cutting out pictures, ${++done} of ${can}`);
      if (!q.lined) { await locate(q.page, q.images); Object.assign(q, (await api('cards', { ids: [q.id] }))[0]); }
      const blob = await cutOut(q), r = new Uint8Array(await blob.arrayBuffer());
      let s = ''; for (let i = 0; i < r.length; i += 32768) s += String.fromCharCode(...r.subarray(i, i + 32768));
      await api('crop', { id: q.id, data: btoa(s) });
    }
  }
  await api('recheck', { ids, answers: how !== 'reading', reading });
  await api('start');
  chosen.clear(); listing = false;
  say(n === 1 ? 'The AI is looking at it again' : `The AI is looking at ${n} questions again`);
  redo();
}

// ---- the list, for choosing many ----

function list(body, q, redo) {
  const rows = h('div.picks'), more = h('div'), bar = h('div.decide.wrap'), clear = filter === 'ready', seen = new Map();
  let shown = 0;
  const update = () => {
    const n = chosen.size, mcq = [...chosen].some(id => (seen.get(id)?.kind ?? 'mcq') === 'mcq');
    bar.hidden = !n;
    bar.replaceChildren(...[h('span.num.whole', `${n} chosen`),
      btn('Reject', act(async () => { const r = await api('reject', { ids: [...chosen] }); chosen.clear(); dispatchEvent(new CustomEvent('desk', { detail: r.left })); await redo(); say(`${n} rejected`, act(async () => { await api('undo', { token: r.undo }); await redo(); say('Undone'); })); }), 'danger'),
      mcq && filter !== 'rejected' && btn('Ask the AI', act(async () => { const ids = [...chosen], cards = []; for (let i = 0; i < ids.length; i += 40) cards.push(...await api('cards', { ids: ids.slice(i, i + 40) })); await again(cards.filter(c => c.kind === 'mcq'), redo); }), clear ? '' : 'main'),
      clear && btn(`Approve ${n}`, act(() => approveMany([...chosen], redo)), 'main')].filter(Boolean));
  };
  const load = async () => {
    const part = await api('cards', { ids: q.ids.slice(shown, shown + 25) });
    shown += 25;
    rows.append(...part.map(c => {
      seen.set(c.id, c);
      const t = h('input', { type: 'checkbox', checked: chosen.has(c.id), 'aria-label': 'Choose this one', onchange: () => { t.checked ? chosen.add(c.id) : chosen.delete(c.id); update(); } }); t.dataset.id = c.id;
      const why = c.why ? c.why === 'word' ? `Look at: ${c.unclear.join(', ')}` : c.why === 'problem' ? c.note : c.other ? 'Two readings differ.' : WHY_LOOK[c.why] : c.kind === 'mcq' ? (c.made ? 'Made by AI, ' : '') + STATE[stateOf(c)].toLowerCase() : KIND[c.kind];
      return h('div.pickrow', h('label', t), btn([h('span.askline', c.text || '(no text)', c.kind !== 'mcq' && h('span.soft', { style: 'font-weight:400' }, ' ' + brief(c))), h('span.small.state.' + (c.why ? 'NEEDS_REVIEW' : 'VERIFIED'), why.replace(/^./, x => x.toUpperCase()))], () => { at = c.id; listing = false; redo(); }, 'plain'));
    }));
    more.replaceChildren(...(shown < q.ids.length ? [btn('Show more', act(load), 'wide')] : []));
  };
  const all = h('input', { type: 'checkbox', disabled: !q.ids.length, onchange: () => { chosen.clear(); if (all.checked) q.ids.forEach(id => chosen.add(id)); rows.querySelectorAll('input').forEach(x => { x.checked = chosen.has(+x.dataset.id); }); update(); } });
  body.replaceChildren(h('p.soft', 'Tap one to open it, or tick several.' + (clear || OTHER[filter] ? '' : ' These are approved one by one, so each is really seen.')), h('label.tick', all, h('span', `All ${q.ids.length.toLocaleString('en')}`)), rows, more, bar);
  update(); act(load)();
}

/** Opens one question for correction over the present screen. Gives true when something was saved or removed. */
export async function editor(id) {
  await ready();
  const load = async () => (await api('cards', { ids: [id] }))[0];
  const q = await load();
  if (!q) throw new Error('This question no longer exists.');
  return new Promise(done => {
    let changed = false;
    const box = h('div'), d = h('dialog.page', { onclose: () => { d.remove(); done(changed); } }, h('div.row.top', h('h2', q.kind === 'mcq' ? 'Edit this question' : 'Edit this'), btn('Close', () => d.close(), 'plain')), box);
    const draw = q => box.replaceChildren(sheetOf(q, { place: '', done: (i, r, word) => { changed = true; d.close(); dispatchEvent(new CustomEvent('desk', { detail: r.left })); say(word); }, reload: async () => draw(await load()), redo: async () => { changed = true; d.close(); } }));
    draw(q); document.body.append(d); d.showModal(); d.scrollTo(0, 0);
  });
}

export async function ready() { await readyApp(); if (!subjects) { const x = await api('settings'); subjects = x.subjects; hide = x.own['review.hide'] === '1'; } }
