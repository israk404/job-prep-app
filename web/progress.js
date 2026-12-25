// How far the learning has come.
import { api } from './phone.js';
import { h, btn, act, count, dateOf, say, brief, LETTERS } from './ui.js';

const WORD = { KEPT: 'day kept', COMPLETE: 'goal reached', SPARE: 'spare day used', PAUSE: 'paused', MISSED: 'missed', TODAY: 'today' };
let back = 0;

export async function progress(go) {
  const p = await api('progress');
  if (!p.answers) return [h('h1', 'Progress'), h('div.empty', h('p', 'Your progress appears here after your first answers.'), btn('Back to today', () => location.hash = 'today', 'main'))];
  const pct = (a, b) => b ? Math.round(100 * a / b) : 0;
  return [h('h1', 'Progress'),
    p.all > 0 && h('p.lead', 'If an exam were held now, you would likely know ', h('b.num', Math.round(p.known).toLocaleString('en')), ` of the ${count(p.all, 'question')} in your bank.`),
    h('p.soft', p.all > 0 && `${p.met.toLocaleString('en')} learned so far. `, `${count(p.answers, 'answer')} on ${count(p.daysStudied, 'day')}.`), p.own.all > 0 && h('p', 'Of your notes and words you would likely remember ', h('b.num', Math.round(p.own.known).toLocaleString('en')), ` of ${p.own.all.toLocaleString('en')}.`),
    h('h2', 'Your days'), calendar(p, () => go(true)), h('p', `Longest streak: ${count(p.best, 'day')}. `, milestone(p)),
    h('h2', 'This week'), h('p', p.week.answers ? `${count(p.week.answers, 'answer')} on ${count(p.week.days, 'day')}, ${pct(p.week.right, p.week.answers)}% right.` : 'No answers yet this week.', p.before.answers > 0 && ` The week before: ${p.before.answers}, ${pct(p.before.right, p.before.answers)}% right.`),
    h('h2', 'Subjects'), h('p.small.soft', 'Dark: you would likely know it now. Light: learned, but fading or still new.'),
    h('div.bars', p.subjects.map(s => h('div.barrow', h('span', s.name), h('span.num', `${Math.round(s.known)} of ${s.all}`), h('div.track', { role: 'img', 'aria-label': `${Math.round(s.known)} known, ${s.met} learned, ${s.all} in the bank` }, h('i.met', { style: `width:${100 * s.met / s.all}%` }), h('i', { style: `width:${100 * s.known / s.all}%` })), s.asked >= 5 && h('span.small.soft.wide', `${pct(s.right, s.asked)}% right in the last 30 days`)))),
    p.weak.length > 0 && [h('h2', 'Topics to work on'), h('div.lines', p.weak.map(w => h('div.row.plainline', h('span', w.topic, h('br'), h('span.small.soft', w.subject)), h('span.num', `${w.right} of ${w.asked} right`))))],
    h('h2', 'Coming back in the next days'), ahead(p),
    p.stubborn > 0 && h('div.lines', btn([h('span', 'Stubborn and resting questions'), h('span.soft.num', String(p.stubborn))], () => location.hash = 'stubborn', 'folder'))];
}

const STEPS = [7, 30, 66, 100, 200, 365, 500, 730, 1000];
const milestone = p => { const n = STEPS.find(x => x > p.streak); return n ? `Next mark: ${n} days${n === 66 ? ', the average time a habit needs to become automatic' : ''}.` : ''; };

/** One month as answer circles; the darker the circle, the more was answered. */
function calendar(p, redo) {
  const now = dateOf(p.day), first = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth() - back, 1)), n = new Date(Date.UTC(first.getUTCFullYear(), first.getUTCMonth() + 1, 0)).getUTCDate(), at = first.getTime() / 86400000;
  const busy = Object.values(p.counts).sort((a, b) => a - b), most = Math.max(20, busy[Math.floor(busy.length * .9)] ?? 0), note = h('p.small.soft', { 'aria-live': 'polite' }, 'Tap a day to see it.');
  const cells = Array.from({ length: n }, (_, i) => {
    const d = at + i, c = p.counts[d] ?? 0, m = p.marks[d], step = c ? Math.min(4, 1 + Math.floor(3.99 * Math.min(1, c / most) )) : 0;
    const text = `${dateOf(d).toLocaleDateString('en-GB', { day: 'numeric', month: 'long', timeZone: 'UTC' })}: ${c ? count(c, 'answer') : 'no answers'}${m && WORD[m] ? ', ' + WORD[m] : ''}`;
    return btn(String(i + 1), () => { note.textContent = text; }, `day s${step}` + (m === 'COMPLETE' ? '.full' : m === 'SPARE' ? '.spare' : m === 'PAUSE' ? '.paused' : '') + (d === p.day ? '.now' : ''), { 'aria-label': text, disabled: d > p.day });
  });
  return h('div.calendar', h('div.row', btn('‹', () => { back++; redo(); }, 'plain', { 'aria-label': 'Earlier month' }), h('b', first.toLocaleDateString('en', { month: 'long', year: 'numeric', timeZone: 'UTC' })), btn('›', () => { back--; redo(); }, 'plain', { 'aria-label': 'Later month', disabled: back === 0 })),
    h('div.month', ['S', 'M', 'T', 'W', 'T', 'F', 'S'].map(x => h('span.small.soft', x)), Array.from({ length: first.getUTCDay() }, () => h('span')), cells), h('div.scale.small.soft', h('span', 'fewer'), [1, 2, 3, 4].map(s => h('i.s' + s)), h('span.grow', 'more answers. Ringed: goal reached.')), note);
}

function ahead(p) {
  const most = Math.max(1, ...p.ahead);
  return h('div.ahead', p.ahead.map((n, i) => h('div', { role: 'img', 'aria-label': `${i ? dateOf(p.day + i).toLocaleDateString('en', { weekday: 'long', timeZone: 'UTC' }) : 'Today'}: ${n}` }, h('span.num.small', String(n)), h('i', { style: `height:${Math.max(n ? 3 : 0, 70 * n / most)}px` }), h('span.small.soft', i ? dateOf(p.day + i).toLocaleDateString('en', { weekday: 'short', timeZone: 'UTC' }) : 'Today'))));
}

export async function stubborn(go) {
  const list = await api('stubborn'), full = await api('cards', { ids: list.map(q => q.id) });
  return [btn('‹ Back', () => history.back(), 'plain back'), h('h1', 'Stubborn questions'), h('p.soft', 'You missed these three times or more. A clearer wording or your own memory trick often helps more than another repetition.'),
    full.length ? full.map(q => h('article.ask-card', h('p.ask', q.text), h('p', q.kind !== 'mcq' ? brief(q) || q.explanation : q.answer != null && `${LETTERS[q.answer]}) ${q.options[q.answer]}`), h('p.small.soft', `Missed ${count(q.card?.lapses ?? 0, 'time')}` + (q.card?.hold ? ', resting' : '')), h('div.actions', btn('Edit or add a trick', () => location.hash = 'q/' + q.id), btn(q.card?.hold ? 'Wake it up' : 'Rest it', act(async () => { await api('hold', { id: q.id, on: !q.card?.hold }); say(q.card?.hold ? 'It comes back into learning' : 'It rests now'); }, () => go(true)))))) : h('p', 'None right now.')];
}
