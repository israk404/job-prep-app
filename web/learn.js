// A learning round: ten questions, one at a time, with the answer explained at once.
import { api, device } from './phone.js';
import { h, btn, act, say, count, day, inDays, KIND, LETTERS, PARTS, leaveTo, longOptions, cutting, pieces, sheetRow } from './ui.js';
import { readyApp } from './askai.js';
import { helpRow, cardHelp } from './help.js';

const TITLE = { today: 'Today', more: 'Extra practice', mistakes: 'Your mistakes', week: 'Last seven days', note: 'Notes', word: 'Words', written: 'Written questions' };
/** Where a round was started, and where its cross leads back to. */
export const homeOf = (kind = 'today', a, b) => kind === 'topic' ? `topic/${a}/${encodeURIComponent(b ?? '')}` : ['mistakes', 'week', 'written'].includes(kind) ? kind : ['note', 'word'].includes(kind) ? 'folder/kind/' + kind : ['today', 'more'].includes(kind) ? 'today' : 'subject/' + kind;

/** #learn/today, #learn/bangla, or #learn/topic/bangla/সন্ধি */
export async function learn(go, kind = 'today', a, b) {
  document.body.classList.add('focus');
  const home = homeOf(kind, a, b), leave = () => leaveTo(home);
  const [items] = await Promise.all([api('session', { kind, size: 10, ...(kind === 'topic' ? { subject: a, topic: b ?? '' } : {}) }), readyApp()]);
  if (!items.length) return done(kind, home);
  const box = h('div.round'), first = items.length;
  let row = items.map(q => ({ q, state: '' })), i = 0, right = 0;
  const marks = h('div.marks', { role: 'img', 'aria-label': 'Progress of this round' });
  const drawMarks = () => marks.replaceChildren(...row.slice(0, first).map((r, k) => h('i' + (r.state ? '.' + r.state : '') + (k === i ? '.now' : ''))));
  const step = async () => {
    if (i >= row.length) { const t = await api('today'); box.replaceChildren(...[ending(kind, home, right, first, t)].flat(5).filter(Boolean)); scrollTo(0, 0); return; }
    drawMarks();
    const { q, again } = row[i];
    box.replaceChildren((q.kind === 'mcq' ? question : card)(q, {
      again, answer: async (c, feel, ms) => api('answer', { id: q.id, chosen: c, feel, ms, mode: again ? 'again' : 'session' }),
      left: (ok, lost) => { if (!again) { row[i].state = ok ? 'good' : 'bad'; if (ok) right++; } drawMarks(); if (lost) row.push({ q: { ...q, ...(q.kind === 'mcq' ? reshuffle(q) : {}) }, state: '', again: true }); },
      gone: () => { row = row.filter((x, k) => k <= i || x.q.id !== q.id); },
      renewed: () => row.forEach((x, k) => { if (k > i && x.q.id === q.id) x.q = { ...q, ...(q.kind === 'mcq' ? reshuffle(q) : {}) }; }),
      judged: ok => { if (!again && (row[i].state === 'good') !== ok) { row[i].state = ok ? 'good' : 'bad'; right += ok ? 1 : -1; } drawMarks(); },
      next: () => { i++; step(); scrollTo(0, 0); }
    }));
  };
  await step();
  return [h('div.row.roundtop', btn('✕', leave, 'plain', { 'aria-label': 'Stop for now' }), marks, h('span.small.soft.where', kind === 'topic' ? b || 'Topic' : TITLE[kind] ?? items[0].subject ?? '')), box];
}

/** Notes, words and written questions: the person tries to remember, looks, and says how it went. */
function card(q, r) {
  const began = Date.now(), info = [KIND[q.kind], q.topic ?? q.subject].filter(Boolean).join(', '), after = h('div'), foot = h('div.decide'), body = h('div.cardbody');
  let shown = false, saved = false;
  const rate = knew => act(async () => {
    if (saved) return;
    saved = true;
    device('tick', { good: knew });
    try { await r.answer(knew ? 1 : 0, null, Date.now() - began); } catch (e) { saved = false; throw e; }
    r.left(knew, !knew); r.next();
  });
  const reveal = () => {
    if (shown) return;
    shown = true;
    body.querySelectorAll('.blank').forEach(b => { b.classList.add('open'); b.disabled = true; });
    body.classList.add('open');
    after.replaceChildren(...[q.tip && h('p.trick', h('b', 'How to remember it: '), q.tip), q.changes && h('p.small.soft', `This can change with time.${q.confirmed ? ` You confirmed it on ${day(q.confirmed)}.` : ''}`),
      q.own && q.kind !== 'word' && h('details.source', h('summary', 'Your text'), h('p', q.own)), ...cardHelp(q, async () => { const n = await api('again', { id: q.id }).catch(() => null); if (!n?.approved) { r.gone(); say('This left your learning for now'); return r.next(); } Object.assign(q, n); r.renewed(); shown = false; draw(); reveal(); })].filter(Boolean));
    foot.replaceChildren(btn('Not yet', rate(false)), btn('I knew it', rate(true), 'main'));
  };
  const draw = () => {
    after.replaceChildren(); body.className = 'cardbody is-' + q.kind;
    let open = 0;
    const show = label => foot.replaceChildren(btn(label, reveal, 'main'));
    if (q.kind === 'note') {
      // Each hidden word is a place to fill in; the last tap shows the two buttons.
      const blanks = [];
      const lines = q.options.map(l => h('p.line', pieces(l).map(([t, hid]) => { if (!hid) return t; const b = btn(t, () => { b.classList.add('open'); b.disabled = true; if (++open === blanks.length) reveal(); }, 'blank', { 'aria-label': 'Show the hidden word' }); blanks.push(b); return b; })));
      body.replaceChildren(h('p.ask', q.text), blanks.length ? h('div', lines) : h('div.covered', lines));
      show(blanks.length > 1 ? 'Show all' : 'Show it');
    } else if (q.kind === 'word') {
      const [m, ...rest] = q.options;
      body.replaceChildren(h('p.word', q.text), h('div.covered', h('p.meaning', m), rest.map((x, i) => x && h('p', h('span.small.soft', PARTS[i + 1] + ': '), x))));
      show('Show the meaning');
    } else {
      body.replaceChildren(...[h('p.ask', q.text), h('div.covered', q.options.length > 0 && h('ul.points', q.options.map(x => h('li', x))), q.explanation && h('p', { style: 'white-space:pre-line' }, q.explanation))].filter(Boolean));
      show('Show the answer');
    }
  };
  draw();
  return h('article.ask-card', h('p.small.soft', r.again ? 'Once more' : q.fresh ? `New, ${info.replace(/^./, c => c.toLowerCase())}` : info), body, after, q.exams && h('p.small.soft.asked', 'Asked in ' + q.exams), foot);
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
  const list = h('div.choices'), after = h('div'), card = h('article.ask-card'), words = h('p.ask');
  const info = () => [q.subject, q.topic].filter(Boolean).join(' › ') + (q.made ? ', made by AI' : '');
  const write = () => {
    words.textContent = q.text; list.className = 'choices' + (longOptions(q.options) ? ' long' : '');
    list.replaceChildren(...q.options.map((o, k) => btn([h('span.dot', LETTERS[k] ?? '?'), h('span', o)], () => choose(k), 'choice' + (picked === null ? '' : k === q.right ? '.right' : k === picked ? '.wrong' : '.rest'), { disabled: picked !== null })));
  };
  const answered = () => {
    const ok = picked === q.right;
    const lead = h('p.verdict' + (ok ? '.good' : '.bad'), ok ? 'Right' : picked < 0 ? `The answer is ${LETTERS[q.right]}` : `Not this one. The answer is ${LETTERS[q.right]}`, h('span.small.soft', ok && saved && !r.again ? ` Comes back ${inDays(saved.days)}.` : !ok ? ' It returns at the end of this round.' : ''));
    const change = feel => act(async () => { if (saved && !r.again) { await api('undoAnswer', { answer: saved.answer }); saved = await r.answer(picked < 0 ? null : q.order[picked], feel, ms); } r.next(); });
    after.replaceChildren(...[lead, q.explanation && h('p', { style: 'white-space:pre-line' }, q.explanation),
      q.changes && h('p.small.soft', `This answer can change with time.${q.confirmed ? ` You confirmed it on ${day(q.confirmed)}.` : ''}`),
      saved?.stubborn && h('p.note', 'You missed this one several times. Read a longer explanation, or rest it for now. ', btn('Rest this question', act(async () => { await api('hold', { id: q.id, on: true }); say('It rests. You find it under Your mistakes.'); }), 'plain')),
      helpRow(q, edited),
      h('div.decide', ok && !r.again ? [btn('I guessed', change('guess')), btn('Too easy', change('easy')), btn('Next', () => r.next(), 'main')] : btn('Next', () => r.next(), 'main'))].flat(3).filter(Boolean));
  };
  /** After a correction the card shows the new words, and the answer is judged again if the right one changed. */
  const edited = async () => {
    const was = q.order[q.right], n = await api('again', { id: q.id, order: q.order }).catch(() => null);
    if (!n?.approved) { r.gone(); say('This question left your learning for now'); return r.next(); }
    const mine = picked < 0 ? null : q.order[picked];
    Object.assign(q, n); r.renewed();
    if (mine !== null) picked = q.order.indexOf(mine);
    if (saved && !r.again && q.order[q.right] !== was) { await api('undoAnswer', { answer: saved.answer }); saved = await r.answer(mine, null, ms); r.judged(picked === q.right); }
    write(); answered();
  };
  const choose = async k => {
    if (picked !== null) return;
    picked = k; ms = Date.now() - began;
    const ok = k === q.right;
    write();
    device('tick', { good: ok });
    try { saved = await r.answer(k < 0 ? null : q.order[k], null, ms); } catch (e) { say(e.message); }
    r.left(ok, !ok);
    answered();
    after.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  };
  write();
  after.append(btn('I don’t know', () => choose(-1), 'plain'));
  card.append(...[h('p.small.soft', r.again ? 'Once more' : q.fresh ? `New, ${info()}` : info()), words, q.page && cutting(q), list, after, q.exams && h('p.small.soft.asked', 'Asked in ' + q.exams)].filter(Boolean));
  return card;
}

function ending(kind, home, right, total, t) {
  document.body.classList.remove('focus');
  const more = (t.fresh.target - t.fresh.done) + (t.old.target - t.old.done) > 0, test = t.test.needed && !t.test.done;
  const kept = t.work >= t.least;
  const lead = t.complete ? 'Today’s sheet is full' : right === total ? 'All right on the first try' : right >= total * .7 ? 'A good round' : 'Hard ones. They come back soon, and that is how they stick';
  return h('div.ending', t.complete && h('div.stamp', { 'aria-hidden': 'true' }, 'পূর্ণ'), h('h1', lead), h('p', `${right} of ${total} right on the first try. `, kept ? `Day ${t.streak} of your streak is safe.` : `${count(t.least - t.work, 'more answer')} to keep today.`),
    h('div.sheet', rowsOf(t)),
    h('div.actions.stack', home !== 'today' ? btn('Ten more', again, 'main') : kind === 'today' && more ? btn('Ten more', again, 'main') : test ? btn(`Take the daily test, ${t.test.size} questions`, () => location.hash = 'daily', 'main') : btn('Back to today', () => leaveTo('today'), 'main'),
      home !== 'today' ? btn('Back', () => leaveTo(home)) : kind === 'today' && more ? btn('Stop for now', () => leaveTo('today')) : kind !== 'today' ? btn('Ten more', again) : null));
}
const again = () => dispatchEvent(new Event('hashchange'));

/** The day's plan as rows of an answer sheet. */
export function rowsOf(t) {
  const row = (label, x, cls = '') => x.target > 0 && h('div.sheetrow' + (x.done >= x.target ? '.full' : '') + cls, h('span', label), sheetRow(x.done, x.target), h('span.num', `${Math.min(x.done, x.target)}/${x.target}`));
  return [row('Review desk', { done: t.desk.done, target: t.desk.target }), row('Repeat', t.old), row('New', t.fresh), t.test.needed && row('Daily test', { done: t.test.done ? t.test.size : 0, target: t.test.size })];
}

function done(kind, home) {
  document.body.classList.remove('focus');
  return h('div.ending', h('h1', kind === 'mistakes' ? 'No mistakes left to practise today' : 'Nothing left here for today'), h('p', kind === 'today' ? 'Your learning for today is done. You can still practise beyond it.' : home !== 'today' ? 'You had everything here today. Tomorrow it can be asked again.' : 'Come back tomorrow, or approve more questions in Review.'), h('div.actions', home !== 'today' && btn('Back', () => leaveTo(home), 'main'), btn('Back to today', () => leaveTo('today'), home === 'today' ? 'main' : ''), kind === 'today' && btn('Extra practice', () => location.hash = 'learn/more')));
}
