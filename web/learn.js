// A learning round: ten questions, one at a time, with the answer explained at once.
import { api, device } from './phone.js';
import { h, btn, act, say, count, inDays, LETTERS, longOptions, cutting, sheetRow } from './ui.js';

const TITLE = { today: 'Today', more: 'Extra practice', mistakes: 'Your mistakes' };

export async function learn(go, kind = 'today', name) {
  document.body.classList.add('focus');
  const items = await api('session', { kind, size: 10 });
  if (!items.length) return done(kind, null);
  const box = h('div.round'), row = items.map(q => ({ q, state: '' })), first = items.length;
  let i = 0, right = 0;
  const marks = h('div.marks', { role: 'img', 'aria-label': 'Progress of this round' });
  const drawMarks = () => marks.replaceChildren(...row.slice(0, first).map((r, k) => h('i' + (r.state ? '.' + r.state : '') + (k === i ? '.now' : ''))));
  const step = async () => {
    if (i >= row.length) { const t = await api('today'); box.replaceChildren(...[ending(kind, right, first, t)].flat(5).filter(Boolean)); scrollTo(0, 0); return; }
    drawMarks();
    const { q, again } = row[i];
    box.replaceChildren(question(q, {
      again, answer: async (c, feel, ms) => api('answer', { id: q.id, chosen: c, feel, ms, mode: again ? 'again' : 'session' }),
      left: (ok, lost) => { if (!again) { row[i].state = ok ? 'good' : 'bad'; if (ok) right++; } drawMarks(); if (lost) row.push({ q: { ...q, ...reshuffle(q) }, state: '', again: true }); },
      next: () => { i++; step(); scrollTo(0, 0); }
    }));
  };
  await step();
  return [h('div.row.roundtop', btn('✕', () => location.hash = 'today', 'plain', { 'aria-label': 'Stop for now' }), marks, h('span.small.soft', name ?? TITLE[kind] ?? '')), box];
}

/** For the second try in the same round the options stand in a new order, unless they speak about each other. */
function reshuffle(q) {
  const fixed = q.order.every((x, k) => x === k);
  if (fixed || q.options.length < 3) return {};
  const at = q.options.map((_, k) => k), pinned = k => q.order[k] === k && /কোনো?টি|উপরের|সব|none|all/i.test(q.options[k]), free = at.filter(k => !pinned(k)), mixed = [...free];
  for (let k = mixed.length - 1; k > 0; k--) { const j = Math.floor(Math.random() * (k + 1)); [mixed[k], mixed[j]] = [mixed[j], mixed[k]]; }
  let n = 0;
  const from = at.map(k => pinned(k) ? k : mixed[n++]);
  return { options: from.map(k => q.options[k]), order: from.map(k => q.order[k]), right: from.indexOf(q.right) };
}

function question(q, r) {
  const began = Date.now();
  let picked = null, saved = null, ms = 0;
  const list = h('div.choices' + (longOptions(q.options) ? '.long' : '')), after = h('div'), card = h('article.ask-card');
  const info = [q.subject, q.topic].filter(Boolean).join(' › ');
  const choose = async k => {
    if (picked !== null) return;
    picked = k; ms = Date.now() - began;
    const ok = k === q.right;
    [...list.children].forEach((b, n) => { b.disabled = true; if (n === q.right) b.classList.add('right'); else if (n === k) b.classList.add('wrong'); else b.classList.add('rest'); });
    device('tick', { good: ok });
    try { saved = await r.answer(k < 0 ? null : q.order[k], null, ms); } catch (e) { say(e.message); }
    r.left(ok, !ok);
    const lead = h('p.verdict' + (ok ? '.good' : '.bad'), ok ? 'Right' : k < 0 ? `The answer is ${LETTERS[q.right]}` : `Not this one. The answer is ${LETTERS[q.right]}`, h('span.small.soft', ok && saved && !r.again ? ` Comes back ${inDays(saved.days)}.` : !ok ? ' It returns at the end of this round.' : ''));
    const change = feel => act(async () => { if (saved && !r.again) { await api('undoAnswer', { answer: saved.answer }); saved = await r.answer(k < 0 ? null : q.order[k], feel, ms); } r.next(); });
    const more = h('div');
    const explain = btn('Explain it more simply', act(async () => { explain.textContent = 'Asking the AI…'; try { const t = await api('more', { id: q.id }); q.more = t; more.replaceChildren(h('p.morebox', t)); explain.remove(); } catch (e) { explain.textContent = 'Explain it more simply'; throw e; } }), 'plain');
    if (q.more) more.append(h('p.morebox', q.more));
    after.replaceChildren(...[lead, q.explanation && h('p', { style: 'white-space:pre-line' }, q.explanation), more, !q.more && explain, saved?.stubborn && h('p.note', 'You missed this one several times. Read the longer explanation, or rest it for now. ', btn('Rest this question', act(async () => { await api('hold', { id: q.id, on: true }); say('It rests. You find it under Progress.'); }), 'plain')),
      h('div.decide', ok && !r.again ? [btn('I guessed', change('guess')), btn('Too easy', change('easy')), btn('Next', () => r.next(), 'main')] : btn('Next', () => r.next(), 'main'))].filter(Boolean));
    after.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  };
  list.append(...q.options.map((o, k) => btn([h('span.dot', LETTERS[k] ?? '?'), h('span', o)], () => choose(k), 'choice')));
  after.append(btn('I don’t know', () => choose(-1), 'plain'));
  card.append(...[h('p.small.soft', r.again ? 'Once more' : q.fresh ? `New, ${info}` : info), h('p.ask', q.text), q.page && cutting(q), list, after, q.exams && h('p.small.soft.asked', 'Asked in ' + q.exams)].filter(Boolean));
  return card;
}

function ending(kind, right, total, t) {
  document.body.classList.remove('focus');
  const more = (t.fresh.target - t.fresh.done) + (t.old.target - t.old.done) > 0, test = t.test.needed && !t.test.done;
  const kept = t.work >= t.least;
  const lead = t.complete ? 'Today’s sheet is full' : right === total ? 'All right on the first try' : right >= total * .7 ? 'A good round' : 'Hard ones. They come back soon, and that is how they stick';
  return h('div.ending', t.complete && h('div.stamp', { 'aria-hidden': 'true' }, 'পূর্ণ'), h('h1', lead), h('p', `${right} of ${total} right on the first try. `, kept ? `Day ${t.streak} of your streak is safe.` : `${count(t.least - t.work, 'more answer')} to keep today.`),
    h('div.sheet', rowsOf(t)),
    h('div.actions.stack', kind === 'today' && more ? btn('Ten more', () => again('today'), 'main') : test ? btn(`Take the daily test, ${t.test.size} questions`, () => location.hash = 'daily', 'main') : btn('Back to today', () => location.hash = 'today', 'main'),
      kind === 'today' && more ? btn('Stop for now', () => location.hash = 'today') : kind !== 'today' ? btn('Ten more', () => again(kind)) : null));
}
const again = kind => { const to = `#learn/${kind}`; if (location.hash === to) dispatchEvent(new Event('hashchange')); else location.hash = to; };

/** The day's plan as rows of an answer sheet. */
export function rowsOf(t) {
  const row = (label, x, cls = '') => x.target > 0 && h('div.sheetrow' + (x.done >= x.target ? '.full' : '') + cls, h('span', label), sheetRow(x.done, x.target), h('span.num', `${Math.min(x.done, x.target)}/${x.target}`));
  return [row('Review desk', { done: t.desk.done, target: t.desk.target }), row('Old questions', t.old), row('New questions', t.fresh), t.test.needed && row('Daily test', { done: t.test.done ? t.test.size : 0, target: t.test.size })];
}

function done(kind) {
  document.body.classList.remove('focus');
  return h('div.ending', h('h1', kind === 'mistakes' ? 'No mistakes left to practise today' : 'Nothing left here for today'), h('p', kind === 'today' ? 'Your learning for today is done. You can still practise beyond it.' : 'Come back tomorrow, or approve more questions in Review.'), h('div.actions', btn('Back to today', () => location.hash = 'today', 'main'), kind === 'today' && btn('Extra practice', () => location.hash = 'learn/more')));
}
