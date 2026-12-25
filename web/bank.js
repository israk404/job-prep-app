// The bank holds only questions the person has approved.
import { api } from './phone.js';
import { h, btn, act, count, inDays, letters, say, field, plain, brief } from './ui.js';
import { sheetOf, ready } from './review.js';

let by = 'subject';
const card = q => btn([h('p.ask', q.number != null ? q.number + '. ' : '', q.text), q.kind === 'mcq' ? letters(q.options, q.answer) : q.kind === 'word' ? h('span', brief(q)) : q.options.map(l => h('span.lineof', plain(l)))], () => location.hash = 'q/' + q.id, 'q');
const OWN = { note: 'Notes', word: 'Words', written: 'Written questions' };

export async function bank(go) {
  const f = await api('folders');
  const search = h('input', { type: 'search', placeholder: 'Search', 'aria-label': 'Search your bank', enterkeyhint: 'search', onkeydown: e => { if (e.key === 'Enter' && search.value.trim()) location.hash = 'folder/text/' + encodeURIComponent(search.value.trim()); } });
  const seg = h('div.seg', [['subject', 'Subjects'], ['exam', 'Exams']].map(([k, t]) => btn(t, () => { by = k; go(true); }, '', { 'aria-pressed': String(by === k) })));
  const row = (label, n, to) => btn([h('span', label), h('span.soft.num', String(n))], () => location.hash = to, 'folder');
  const lists = by === 'subject'
    ? [f.subjects.map(s => row(s.name, s.count, 'folder/subject/' + s.code)), f.unfiled > 0 && row('Without a subject', f.unfiled, 'folder/subject/')]
    : f.exams.map(e => row(e.named ? e.title : 'Exam without a name' + (e.first != null ? `, questions ${e.first} to ${e.last}` : ''), e.approved === e.count ? e.count : `${e.approved} of ${e.count} approved`, 'folder/exam/' + e.id));
  const own = Object.entries(OWN).filter(([k]) => f[k] > 0).map(([k, t]) => row(t, f[k], 'folder/kind/' + k)), some = lists.flat().filter(Boolean).length > 0;
  return [h('h1', 'Questions and notes'), search, own.length > 0 && h('div.lines', { style: 'margin:14px 0 20px' }, own), own.length === 0 && h('div', { style: 'height:14px' }), some && seg, some ? h('div.lines', lists) : own.length === 0 && h('div.empty', h('p', 'Approved questions, notes and words appear here, sorted by subject and exam.'), btn('Open Review', () => location.hash = 'review', 'main'))];
}

export async function folder(go, kind, value = '', topic) {
  const want = { [kind]: value, ...(topic !== undefined ? { topic } : {}) };
  const f = await api('folders'), first = await api('list', want), s = kind === 'subject' && f.subjects.find(x => x.code === value);
  const title = kind === 'subject' ? s?.name ?? 'Without a subject' : kind === 'exam' ? f.exams.find(e => String(e.id) === value)?.title || 'Exam without a name' : kind === 'text' ? `“${value}”` : OWN[value];
  const box = h('div.lines', first.items.map(card)), more = btn('Show more', null, 'wide');
  let have = first.items.length;
  more.addEventListener('click', act(async () => { const n = await api('list', { ...want, from: have }); have += n.items.length; box.append(...n.items.map(card)); if (have >= n.total) more.remove(); }));
  return [btn('‹ Back', () => history.back(), 'plain back'), h('h1', title), s && s.topics.length > 1 && field('Topic', h('select', { onchange: e => location.replace('#folder/subject/' + value + (e.target.value === '*' ? '' : '/' + encodeURIComponent(e.target.value))) }, h('option', { value: '*' }, `All topics (${s.count})`), s.topics.map(t => h('option', { value: t.name, selected: t.name === topic }, `${t.name || 'Other'} (${t.count})`)))),
    ['subject', 'kind'].includes(kind) && value && first.total > 0 && btn('Practise ten of these', () => location.hash = `learn/${value}/${encodeURIComponent(title)}`, 'wide'),
    kind === 'subject' && !value && first.total > 0 && h('div.note', h('p', 'The AI can sort these by subject. You can also open a question and choose the subject yourself.'), btn('Sort them', act(async () => { await api('start'); location.hash = 'review'; }), 'main')),
    h('p.soft.num', { style: 'margin-top:12px' }, first.total ? kind === 'kind' || kind === 'text' ? `${first.total.toLocaleString('en')} approved` : count(first.total, 'approved question') : kind === 'text' ? 'Nothing found.' : 'Nothing approved here yet.'), box, have < first.total && more];
}

/** One question from the bank, on the same sheet as in review, so everything can be corrected at any time. */
export async function question(go, id) {
  await ready();
  const q = (await api('cards', { ids: [+id] }))[0];
  if (!q) return [btn('‹ Back', () => history.back(), 'plain back'), h('p', 'This no longer exists.')];
  const c = q.card, state = !c ? 'Not learned yet.' : c.hold ? 'Resting.' : `You would likely remember it with ${Math.round(c.recall * 100)}% chance. It comes back ${inDays(c.due)}. Answered ${count(c.reps, 'time')}, missed ${c.lapses}.`;
  return [btn('‹ Back', () => history.back(), 'plain back'), h('p.small.soft', state), sheetOf(q, { place: '', done: (i, r, word) => { say(word, r.undo ? act(async () => { await api('undo', { token: r.undo }); say('Undone'); }) : null); history.back(); }, redo: () => go(true) })];
}
