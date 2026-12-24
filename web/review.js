// The review desk. One question at a time with its picture, or a list to choose many for another AI check.
import { api } from './phone.js';
import { locate, cutOut } from './prepare.js';
import { h, btn, act, ask, say, hush, count, LETTERS, STATE, stateOf, cutting, photo, grow, doubtful, differences, jobCard, thumbs, field } from './ui.js';

const FILTER = { all: 'All', differ: 'AIs differ', missing: 'Part missing', ready: 'AIs agree', waiting: 'Not checked', written: 'Written', rejected: 'Rejected' };
let filter = 'all', exam = null, listing = false, at = null, subjects = null, hide = false;
const chosen = new Set();

export async function review(go) {
  const [q, s] = await Promise.all([api('queue', { filter, exam }), api('home')]);
  if (!subjects) { const x = await api('settings'); subjects = x.subjects; hide = x.own['review.hide'] === '1'; }
  if (filter !== 'all' && !q.counts[filter]) { filter = 'all'; return review(go); }
  if (exam && !q.exams.some(e => e.id === exam)) { exam = null; return review(go); }
  const redo = () => go(true);
  const chips = h('div.chips.desk', { role: 'group', 'aria-label': 'Show' }, Object.entries(FILTER).filter(([k]) => k === 'all' || q.counts[k]).map(([k, t]) => btn(`${t} ${q.counts[k]}`, () => { filter = k; at = null; chosen.clear(); redo(); }, 'chip', { 'aria-pressed': String(filter === k), 'data-k': k })));
  const head = h('div.row.top', h('h1', 'Review'), h('div.row', q.ids.length > 1 && btn(listing ? 'One by one' : 'Select', () => { listing = !listing; chosen.clear(); redo(); }, 'plain'), btn('Options', () => options(q, redo), 'plain')));
  const job = (s.job.running || s.job.queued || s.job.looks || (s.job.unchecked && s.hasKey)) && jobCard(s.job, redo);
  if (!q.counts.all && filter !== 'rejected') return [head, q.counts.rejected > 0 && chips, job, h('div.empty', h('h2', 'The desk is clear'), h('p', 'Every question you have was seen by you. New ones wait here after each import.'), btn('Add questions', () => location.hash = 'add', 'main'), h('p'))];
  const body = h('div');
  if (listing) list(body, q, redo); else one(body, q, redo);
  return [head, chips, job, body];
}

async function options(q, redo) {
  const pick = h('select', h('option', { value: '' }, 'All exams'), q.exams.map(e => h('option', { value: e.id, selected: e.id === exam }, `${e.title ?? 'Exam without a name'} (${e.count})`)));
  const cover = h('input', { type: 'checkbox', checked: hide });
  const r = await ask('Review options', [field('Only questions from', pick), h('label.tick', cover, h('span', h('b', 'Let me answer first'), h('br'), h('span.soft', 'Hides the answer and the AIs’ opinions until you tap your own answer. Slower, but you catch more mistakes and already practise.')))], [['Done', 'ok', 'main']]);
  if (!r) return;
  exam = pick.value ? +pick.value : null;
  if (hide !== cover.checked) { hide = cover.checked; await api('set', { name: 'review.hide', value: hide ? '1' : '' }); }
  redo();
}

/** The form that gives a name to an exam whose heading was not on any page. */
function nameForm(e, known, redo) {
  const name = h('input', { placeholder: 'Food Inspector, Food Department' }), year = h('input', { type: 'number', inputmode: 'numeric', min: 1971, max: 2100 }), into = h('select', h('option', { value: '' }, 'A new exam'), known.map(k => h('option', { value: k.id }, [k.name, k.year].filter(Boolean).join(', '))));
  const write = h('div', field('Exam name', name), field('Year', year));
  into.addEventListener('change', () => { write.hidden = !!into.value; });
  return h('section', h('p.soft', `${count(e.count, 'question')}, ` + (e.first != null ? `number ${e.first} to ${e.last}, ` : '') + `from ${e.book ?? e.file}`), thumbs(e.page, e.images), known.length > 0 && field('They belong to', into), write,
    h('div.actions', btn('Save name', act(async () => { await api('nameExam', { id: e.id, ...(into.value ? { into: +into.value } : { name: name.value, year: year.value || null }) }); say('Exam name saved'); }, redo), 'main')));
}
export async function names(go) {
  const r = await api('unnamed');
  return [btn('‹ Back', () => history.back(), 'plain back'), h('h1', 'Exams without a name'), r.exams.length ? r.exams.map(e => nameForm(e, r.known, () => go(true))) : h('p', 'Every exam has a name.')];
}
async function askName(id, redo) {
  const r = await api('unnamed'), e = r.exams.find(x => x.id === id);
  if (!e) return redo();
  const d = h('dialog', { onclose: () => d.remove() }, h('h3', 'Which exam is this?'), nameForm(e, r.known, () => { d.close(); redo(); }), btn('Cancel', () => d.close(), 'plain'));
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
    body.replaceChildren(paper(card, { place: `${i + 1} of ${ids.length}`, prev: i > 0 && (() => { i--; show(); }), next: i < ids.length - 1 && (() => { i++; show(); }), done, reload: () => { ready.delete(mine); return show(); }, redo }));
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
  const recount = async () => { const n = (await api('queue', { filter, exam })).counts; document.querySelectorAll('.desk .chip').forEach(b => { const k = b.dataset.k; b.textContent = `${FILTER[k]} ${n[k]}`; b.hidden = !n[k] && k !== 'all'; }); };
  show();
}

const WHO = m => /gemini|google/.test(m) ? 'Gemini' : /gpt|luna/.test(m) ? 'GPT' : /claude|haiku|sonnet|opus/.test(m) ? 'Claude' : m;
const WHY = { printed: 'From the source', fixed: 'Corrected by AI', ai: 'Written by AI', user: 'Your words' };

function paper(q, nav) {
  const edit = { text: q.text, options: [...q.options], explanation: q.explanation ?? '', subject: q.subject ?? 'other', topic: q.topic ?? '' };
  // When the checks disagree, no answer is chosen beforehand: the person decides, not the machine.
  const open = q.kind === 'mcq' && (q.status === 'NEEDS_REVIEW' || (q.answer == null && q.status !== 'NO_CORRECT_OPTION'));
  let answer = open || (hide && q.review === 0) ? null : q.status === 'NO_CORRECT_OPTION' ? -1 : q.answer, covered = hide && q.review === 0 && q.kind === 'mcq' && !open;
  const seen = q.seen.find(s => s.page === q.page) ?? q.seen[0];

  const picture = h('div.picture');
  const showPicture = () => { const c = cutting(q); picture.replaceChildren(...[c ?? h('p.soft', 'There is no picture for this question.'), c && !q.place?.q?.length && h('p.small.soft', q.lined ? 'The exact spot was not found. This is the start of its page.' : 'Finding the question on its page…'), c && h('div.pictools', btn('Zoom', () => photo(q.page, q.place?.q?.[0]?.[0] ?? 0, q.place?.q?.[0]), 'plain'), q.before && btn('Page before', () => photo(q.before, 0), 'plain'), q.after && btn('Page after', () => photo(q.after, 0), 'plain'), q.images > 1 && btn('Whole page', () => wholePage(q), 'plain'))].filter(Boolean)); };
  showPicture();
  if (q.page && q.images && !q.lined) locate(q.page, q.images).then(async () => { const n = (await api('cards', { ids: [q.id] }))[0]; if (n && picture.isConnected) { q.place = n.place; q.lined = true; showPicture(); drawReason(); } }).catch(e => { if (picture.isConnected) { q.lined = true; showPicture(); if (!/no longer on the phone/.test(e.message)) say(e.message); } });

  /** Text that turns into a writing field when tapped. */
  const writable = (get, set, look, label, tag = 'div') => {
    const box = h(tag + '.writable', { tabIndex: 0, role: 'button', 'aria-label': 'Edit ' + label });
    const rest = () => box.replaceChildren(...[look(get())].flat(5));
    const start = () => {
      if (box.querySelector('textarea')) return;
      const t = grow(h('textarea', { rows: 1, 'aria-label': label })); t.value = get();
      t.addEventListener('input', () => set(t.value)); t.addEventListener('blur', () => { set(t.value.trim()); rest(); picture.classList.remove('stick'); });
      box.replaceChildren(t); picture.classList.add('stick'); t.focus(); t.setSelectionRange(t.value.length, t.value.length);
    };
    box.addEventListener('click', start); box.addEventListener('keydown', e => { if (e.key === 'Enter' && e.target === box) { e.preventDefault(); start(); } });
    rest(); return box;
  };

  const sheet = h('div.answers'), opinions = h('div'), letters = h('div.says', { 'aria-label': 'Opinions' }), bar = h('div.decide.wrap', letters);
  const circle = (i, label) => btn(h('span.dot', i < 0 ? '✕' : LETTERS[i] ?? '?'), () => { answer = i; if (covered) covered = false; draw(); }, 'pick-one' + (answer === i ? '.right' : ''), { 'aria-label': label, 'aria-pressed': String(answer === i) });
  const draw = () => {
    sheet.replaceChildren(...(q.kind !== 'mcq' ? [] : [...edit.options.map((o, i) => h('div.line' + (answer === i ? '.right' : ''), circle(i, `${LETTERS[i]} is the right answer`), writable(() => edit.options[i], v => { edit.options[i] = v; }, v => !v ? h('span.soft', 'Tap to write this option') : q.other ? differences(v, q.other.options.join(' ')) : doubtful(v, q.doubt), `option ${LETTERS[i]}`))),
      h('div.line' + (answer === -1 ? '.right' : ''), circle(-1, 'No option is right'), h('span.soft', 'No option is right')),
      edit.options.length < 5 && (q.status === 'INCOMPLETE' || edit.options.length < 4) && btn('Add an option', () => { edit.options.push(''); draw(); }, 'plain')].filter(Boolean)));
    const o = covered ? { says: [h('span.small.soft', 'Tap your own answer first. Then you see the opinions.')] } : opinion(q, answer, open);
    letters.replaceChildren(...(o.says ?? [])); letters.hidden = !o.says?.length; opinions.replaceChildren(...[o.why].flat().filter(Boolean));
  };
  draw();

  const topics = h('select', { 'aria-label': 'Topic', onchange: () => { edit.topic = topics.value; } }), subject = h('select', { 'aria-label': 'Subject', onchange: () => { edit.subject = subject.value; edit.topic = ''; fill(); } }, subjects.map(x => h('option', { value: x.code, selected: x.code === edit.subject }, x.name)));
  const fill = () => topics.replaceChildren(h('option', { value: '' }, 'No topic'), ...subjects.find(x => x.code === edit.subject).topics.map(t => h('option', { value: t, selected: t === edit.topic }, t)));
  fill();

  const other = q.other && h('div.note.warn', h('b', 'Another reading of this question differs'), h('p.small.soft', 'Compare the underlined words with the picture.'), h('p', { style: 'font-weight:600' }, differences(q.other.text, q.text)),
    q.other.options.map((o, i) => h('p', { style: 'margin:0 0 2px' }, LETTERS[i] + ') ', differences(o, q.options.join(' ')))),
    h('div.actions', btn('Use this one', e => { edit.text = q.other.text; edit.options = [...q.other.options]; q.doubt = null; q.other = null; words.replaceWith(words = question()); draw(); e.currentTarget.closest('.note').remove(); say('Taken over. Approve when it matches the picture.'); }), btn('Keep mine', e => { q.other = null; words.replaceWith(words = question()); draw(); e.currentTarget.closest('.note').remove(); }, 'plain')));

  const question = () => writable(() => edit.text, v => { edit.text = v; }, v => !v ? h('span.soft', 'Tap to write the question') : q.other ? differences(v, q.other.text) : doubtful(v, q.doubt), 'the question', 'div.ask');
  let words = question();

  let why = q.source;
  const reason = h('div');
  const drawReason = () => reason.replaceChildren(...[h('div.row', h('b', 'Explanation'), h('span.small.soft', edit.explanation ? WHY[why] ?? '' : '')),
    ['printed', 'fixed'].includes(q.source) && cutting(q, 'x'),
    writable(() => edit.explanation, v => { if (v !== edit.explanation) why = 'user'; edit.explanation = v; }, v => v || h('span.soft', 'None yet. Tap to write one.'), 'the explanation'),
    q.source === 'fixed' && q.old && h('details', h('summary', 'What the source printed'), h('p', q.old), btn('Use the printed one', () => { edit.explanation = q.old; why = 'printed'; drawReason(); }))].filter(Boolean));
  drawReason();

  const body = () => ({ id: q.id, text: edit.text, options: edit.options.filter((o, i) => o.trim() || i < q.options.length), answer: answer === -1 || answer == null ? null : answer, none: answer === -1, explanation: edit.explanation, subject: edit.subject, topic: edit.topic });
  bar.append(...(q.review === 2 ? [btn('Bring back to review', act(async () => { await api('reopen', { ids: [q.id] }); say('It waits for review again'); nav.redo(); }), 'main')] : [
    btn(q.review === 1 ? 'Remove' : 'Reject', act(async () => nav.done(q.id, await api('reject', { ids: [q.id] }), q.review === 1 ? 'Removed from the bank' : 'Rejected')), 'danger'),
    btn(q.review === 1 ? 'Save' : 'Approve', act(async () => { document.activeElement?.blur?.(); if (q.kind === 'mcq' && answer == null) throw new Error('Tap the circle of the right answer first.'); hush(); nav.done(q.id, await api('approve', body()), q.review === 1 ? 'Saved' : 'Approved'); }), 'main', { 'data-do': 'approve' })]));

  return h('article.paper',
    h('div.row.small.soft', h('span', !seen?.title && seen?.exam ? btn('Name this exam', () => askName(seen.exam, () => nav.reload ? nav.reload() : nav.redo()), 'inline') : seen?.title ?? 'Exam without a name', seen?.number != null && `, question ${seen.number}`), h('span.row.pager', nav.prev && btn('‹', nav.prev, 'plain', { 'aria-label': 'Previous question' }), h('span.num', nav.place), nav.next && btn('›', nav.next, 'plain', { 'aria-label': 'Next question' }))),
    picture, q.status === 'INCOMPLETE' && h('p.note.warn', 'Part of this question is missing on the page. Fill it in from the picture, or reject it.'), other, words, sheet, opinions,
    h('hr'), reason, h('hr'), h('div.two', subject, topics),
    q.seen.length > 1 && h('p.small.soft', 'Also asked in ' + q.seen.filter(s => s !== seen).map(s => s.title ?? 'an exam without a name').join(', ')),
    q.similar && h('details', h('summary', 'A similar question is in your bank'), h('p', q.similar.text), h('p.soft', q.similar.options.map((o, i) => `${LETTERS[i]}) ${o}`).join('  '))),
    q.kind === 'mcq' && btn('Ask the AI again', act(() => again([q], nav.redo)), 'plain'), bar);
}

/** What the source and each AI say, side by side. */
function opinion(q, answer, open) {
  if (q.kind !== 'mcq') return {};
  const says = [q.printed != null && { who: 'Source', option: q.printed === 'none' ? null : +q.printed, none: q.printed === 'none' }, ...q.votes.map(v => ({ who: WHO(v.model), option: v.option, none: v.option == null, why: v.reason }))].filter(Boolean);
  if (!says.length) return { says: q.checked ? [] : [h('span.small.soft', 'The AI has not checked this answer yet.')] };
  const same = says.every(s => s.option === says[0].option && s.none === says[0].none);
  return {
    says: [open && !same && h('b.small', 'You decide'), ...says.map(s => h('span.says-one' + (answer != null && (s.none ? answer !== -1 : s.option !== answer) ? '.off' : ''), h('span', s.who), h('span.dot', s.none ? '✕' : LETTERS[s.option] ?? '?')))].filter(Boolean),
    why: (says.some(s => s.why) || q.note) && h('details', { open: open && !same }, h('summary', 'What each AI thinks'), q.note && h('p.soft', q.note), says.filter(s => s.why).map(s => h('p', h('b', `${s.who}, ${s.none ? 'no option' : LETTERS[s.option]}: `), s.why)))
  };
}

function wholePage(q) {
  const d = h('dialog.photo', { onclose: () => d.remove() }, h('div.columns', Array.from({ length: q.images }, (_, i) => h('img', { src: `pictures/p${q.page}_${i}.jpg`, alt: `Part ${i + 1} of the page`, onclick: () => photo(q.page, i) }))), btn('Close', () => d.close()));
  document.body.append(d); d.showModal();
}

// ---- asking the AI again ----

async function again(cards, redo) {
  const n = cards.length, can = cards.filter(q => q.page && q.images).length;
  const how = await ask(n === 1 ? 'Ask the AI again' : `Check ${n} questions again`, h('div', h('p', h('b', 'Answer: '), 'the AIs solve it once more and check the explanation.'), can > 0 && h('p', h('b', 'Picture: '), 'a second AI copies the text again from an enlarged picture. Use it when you doubt the spelling.')),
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
  const rows = h('div.picks'), more = h('div'), bar = h('div.decide');
  const known = new Map();
  let shown = 0;
  const update = () => {
    const n = chosen.size;
    bar.hidden = !n;
    bar.replaceChildren(h('span.num', `${n} chosen`), btn('Reject', act(async () => { if (await ask(`Reject ${count(n, 'question')}?`, 'You can bring them back from “Rejected”.', [['Reject', 'yes', 'danger'], ['Cancel', '']]) !== 'yes') return; const r = await api('reject', { ids: [...chosen] }); chosen.clear(); dispatchEvent(new CustomEvent('desk', { detail: r.left })); redo(); }), 'danger'),
      btn('Ask the AI again', act(async () => { const ids = [...chosen], cards = []; for (let i = 0; i < ids.length; i += 40) cards.push(...await api('cards', { ids: ids.slice(i, i + 40) })); await again(cards.filter(c => c.kind === 'mcq'), redo); }), 'main'));
  };
  const load = async () => {
    const part = await api('cards', { ids: q.ids.slice(shown, shown + 25) });
    shown += 25;
    rows.append(...part.map(c => {
      known.set(c.id, c);
      const t = h('input', { type: 'checkbox', checked: chosen.has(c.id), 'aria-label': 'Choose this question', onchange: () => { t.checked ? chosen.add(c.id) : chosen.delete(c.id); update(); } });
      return h('div.pickrow', h('label', t), btn([h('span.askline', c.text || '(no text)'), h('span.small.state.' + stateOf(c), STATE[stateOf(c)] + (c.other ? ', two readings' : ''))], () => { at = c.id; listing = false; redo(); }, 'plain'));
    }));
    more.replaceChildren(...(shown < q.ids.length ? [btn('Show more', act(load), 'wide')] : []));
  };
  const all = h('input', { type: 'checkbox', onchange: () => { chosen.clear(); if (all.checked) q.ids.forEach(id => chosen.add(id)); rows.querySelectorAll('input').forEach(x => { x.checked = all.checked; }); update(); } });
  body.replaceChildren(h('p.soft', 'Choose questions for another AI check. Tap a question to open it. Approving is done one by one, so each one is really seen.'), h('label.tick', all, h('span', `All ${q.ids.length}`)), rows, more, bar);
  update(); act(load)();
}

export { paper };
export async function ready() { if (!subjects) { const x = await api('settings'); subjects = x.subjects; hide = x.own['review.hide'] === '1'; } }
