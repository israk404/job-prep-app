// A topic is a chapter: its notes to read, its questions, and how much of it is known already. Also two lists to read through: the last seven days, and the mistakes.
import { api } from './phone.js';
import { h, btn, act, say, count, dateOf, inDays, pieces, jobCard } from './ui.js';
import { readyApp, lessonButton } from './askai.js';
import { cards } from './bank.js';
import { listenButton } from './listen.js';
import { paperLine } from './write.js';

const enc = encodeURIComponent, back = () => btn('‹ Back', () => history.back(), 'plain back');
const known = x => x.met ? `You would likely remember ${x.known} of ${x.all} now.` : `${x.all.toLocaleString('en')} to learn. Nothing started yet.`;
const bar = x => h('div.track', { role: 'img', 'aria-label': `${x.known} remembered, ${x.met} learned, ${x.all} in all` }, h('i.met', { style: `width:${100 * x.met / Math.max(1, x.all)}%` }), h('i', { style: `width:${100 * x.known / Math.max(1, x.all)}%` }));

/** One line for a topic, with its bar. */
export const topicRow = (t, label = t.topic || 'Without a topic', side) => btn([h('span.grow', label, side && [h('br'), h('span.small.soft', side)], bar(t)), h('span.soft.num.of', t.met ? `${t.known} of ${t.all}` : String(t.all))], () => location.hash = `topic/${t.subject}/${enc(t.topic)}`, 'folder tall');

export async function subject(go, code) {
  const s = await api('subject', { code }), mine = s.topics.filter(t => t.topic);
  if (!s.all) return [back(), h('h1', s.name), h('div.empty', h('p', 'Nothing approved here yet.'), btn('Open Review', () => location.hash = 'review', 'main'))];
  return [back(), h('h1', s.name), h('p.soft', known(s)), bar(s), btn('Learn ten', () => location.hash = 'learn/' + code, 'main wide gap'),
    mine.length > 0 && [h('h2', 'Topics'), h('div.lines', s.topics.map(t => topicRow(t)))], h('div.lines', { style: 'margin-top:22px' }, btn([h('span', 'All questions of this subject'), h('span.soft', { 'aria-hidden': 'true' }, '›')], () => location.hash = 'folder/subject/' + code, 'folder'))];
}

/** A note as it is read: the words that are asked in learning stand out. */
const leaf = n => h('article.leaf', { onclick: () => location.hash = 'q/' + n.id }, h('h3', n.text), n.options.map(l => h('p', pieces(l).map(([t, key]) => key ? h('b', t) : t))), n.tip && h('p.small.soft', 'How to remember it: ', n.tip));

export async function topic(go, code, name = '') {
  const want = { subject: code, topic: name, order: 'asked' }, [t, first, job] = await Promise.all([api('topic', { subject: code, topic: name }), api('list', want), api('status'), readyApp()]), redo = () => go(true);
  const words = t.makes === 'word', todo = [t.due && `${t.due} to repeat`, t.new && `${t.new} new`].filter(Boolean).join(', '), n = Math.min(60, t.loose), working = job.running && (t.making > 0 || !name) && jobCard(job, redo);
  const make = n >= 3 && h('div', { style: 'margin:12px 0' }, btn(`Make ${words ? 'word cards' : 'notes'} from ${count(n, t[t.makes].length ? 'more question' : 'question')}`, act(async () => { await api('topicNote', { subject: code, topic: name }); await api('start'); say('The AI writes them now. They will wait in Review.'); }, redo)),
    h('p.small.soft', { style: 'margin:8px 0 0' }, words ? 'The AI writes one card for each word: meaning, same meaning, opposite and an example.' : code === 'math' ? 'The AI writes down the rules and formulas these questions need.' : 'The AI puts the facts of these questions together in a few short notes.'));
  const soon = working || t.waiting > 0 && h('div.lines', btn([h('span', `${count(t.waiting, words ? 'card' : 'note')} ${t.waiting === 1 ? 'waits' : 'wait'} in Review`), h('span.soft', { 'aria-hidden': 'true' }, '›')], () => location.hash = 'review/' + t.makes, 'folder'));
  // New notes and cards are made in the part of the page where they will stand.
  const part = (title, list, own) => (list || own && (soon || make)) && [h('h2', title), list, own && [soon, make]];
  const cardList = t.word.length > 0 && h('div.lines', t.word.map(w => h('div.wordline', { onclick: () => location.hash = 'q/' + w.id }, h('b', w.text), h('span', w.options[0]))));
  return [back(), h('p.small.soft', { style: 'margin:0' }, btn(t.name, () => location.hash = 'subject/' + code, 'inline')), h('h1', { style: 'margin-top:0' }, name || 'Without a topic'),
    t.all > 0 && [h('p.soft', known(t)), bar(t), h('div.pair', btn('Learn ten', () => location.hash = `learn/topic/${code}/${enc(name)}`, 'main'), code !== 'math' && code !== 'mental' && listenButton('topic', code, name)), h('p.small.soft.center', { style: 'margin:8px 0 0' }, todo || 'Everything is learned. Ten more keep it fresh.')],
    ['সাম্প্রতিক বাংলাদেশ', 'সাম্প্রতিক বিশ্ব'].includes(name) && btn('Get the newest facts', () => location.hash = 'news', 'wide next'),
    t.now && h('div.center', btn('Suggest another topic', act(async () => { const x = await api('topicNext'); if (!x || x.topic === name && x.subject === code) return say('There is no other topic right now.'); location.replace(`#topic/${x.subject}/${enc(x.topic)}`); }), 'plain')),
    !name && t.all > 0 && h('div', { style: 'margin-top:20px' }, working || h('div.note', h('p', 'The AI can look for the topics of these.'), btn('Sort them', act(() => api('topicSort', { subject: code }), redo), 'main'))),
    part('Notes', t.note.length > 0 && t.note.map(leaf), !!name && !words), part('Words', cardList, !!name && words),
    name && t.all > 0 && h('div.help', { style: 'margin-top:12px' }, lessonButton(t)),
    t.written.length > 0 && [h('h2', 'To write on paper'), h('div.lines', t.written.map(paperLine))],
    first.total > 0 && [h('h2', count(first.total, 'question')), cards(first, want)]];
}

// ---- lists to read through ----

let only = false, cover = false;
/** Text and answer below each other. A covered answer shows with a tap. */
const reading = (i, side) => h('div.readline', h('p', { onclick: () => location.hash = 'q/' + i.id }, i.missed && h('i.miss', { role: 'img', 'aria-label': 'Missed' }), i.text), i.answer && h('p.reply', { onclick: e => e.currentTarget.classList.add('open') }, i.answer), side && h('p.small.soft', side));

export async function week(go) {
  const w = await api('week'), all = w.days.flatMap(d => d.items), bad = all.filter(i => i.missed).length, redo = () => go(true);
  if (!all.length) return [back(), h('h1', 'Last seven days'), h('p', 'What you learn appears here for a week.')];
  if (!bad) only = false;
  const title = d => d === w.day ? 'Today' : d === w.day - 1 ? 'Yesterday' : dateOf(d).toLocaleDateString('en-GB', { weekday: 'long', day: 'numeric', month: 'long', timeZone: 'UTC' });
  const list = h('div' + (cover ? '.cover' : ''), w.days.map(d => [d.day, d.items.filter(i => !only || i.missed)]).filter(([, l]) => l.length).map(([d, l]) => [h('h2', title(d)), h('div.lines', l.map(i => reading(i)))]));
  const seg = h('div.seg', { style: 'margin-top:16px' }, [[false, `All ${all.length}`], [true, `Only missed ${bad}`]].map(([v, t]) => btn(t, () => { only = v; redo(); }, '', { 'aria-pressed': String(only === v), disabled: v && !bad })));
  return [back(), h('h1', 'Last seven days'), h('p.soft', 'Read through it once a week. That takes a few minutes and keeps a lot.'), h('div.pair', btn('Practise ten', () => location.hash = 'learn/week', 'main'), listenButton('week')), seg,
    h('label.tick', h('input', { type: 'checkbox', checked: cover, onchange: e => { cover = e.target.checked; list.classList.toggle('cover', cover); list.querySelectorAll('.open').forEach(x => x.classList.remove('open')); } }), h('span', 'Cover the answers', h('br'), h('span.small.soft', 'Say it to yourself first, then tap to see it.'))), list];
}

export async function mistakes(go) {
  const all = await api('mistakes'), open = all.filter(q => !q.hold), rest = all.filter(q => q.hold), hard = open.filter(q => q.lapses >= 3), other = open.filter(q => q.lapses < 3);
  const side = q => [q.lapses > 0 && `Missed ${q.lapses === 1 ? 'once' : q.lapses === 2 ? 'twice' : q.lapses + ' times'}`, !q.hold && `comes back ${inDays(q.due)}`].filter(Boolean).join(', ').replace(/^./, c => c.toUpperCase());
  const group = (title, text, l, extra) => l.length > 0 && [h('h2', title), text && h('p.small.soft', text), h('div.lines', l.map(q => h('div', reading(q, side(q)), extra?.(q))))];
  if (!all.length) return [back(), h('h1', 'Your mistakes'), h('p', 'None right now. What you miss comes here, and leaves again when you know it well.')];
  return [back(), h('h1', 'Your mistakes'), h('p.soft', 'A question leaves this list by itself when you remember it for three weeks.'), open.length > 0 && h('div.pair', btn('Practise ten', () => location.hash = 'learn/mistakes', 'main'), listenButton('mistakes')),
    group('Missed again and again', 'Tap one and write your own memory trick into it. That helps more than another repetition.', hard), group(hard.length ? 'Missed before' : 'Not learned well yet', null, other),
    group('Resting', 'These are not asked until you wake them up.', rest, q => btn('Wake it up', act(async () => { await api('hold', { id: q.id, on: false }); say('It comes back into learning'); }, () => go(true)), 'plain quiet'))];
}
