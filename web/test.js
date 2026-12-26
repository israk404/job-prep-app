// The short daily test and full model tests.
import { api, device } from './phone.js';
import { h, btn, act, ask, say, count, day, LETTERS, longOptions, cutting, field } from './ui.js';
import { readyApp } from './askai.js';
import { helpRow } from './help.js';

export const daily = () => run(api('testDaily'));
export const test = (go, id) => run(api('testOpen', id ? { id: +id } : {}));

async function run(wait) {
  const [t] = await Promise.all([wait, readyApp()]);
  if (t.finished) return result(t);
  document.body.classList.add('focus');
  if (t.kind === 'model') examRoom();
  const items = t.items, off = Date.now() - t.now, end = t.minutes ? t.created + t.minutes * 60000 : null;
  const clock = h('b.num'), left = h('span.small.soft.num'), box = h('div'), foot = h('div.decide');
  const open = () => items.filter(i => i.chosen == null).length;
  const count2 = () => { left.textContent = `${items.length - open()} of ${items.length} answered`; };
  const finish = act(async () => {
    const n = open();
    if (n && end !== 0 && !finish.forced && await ask(`${count(n, 'question')} without an answer`, 'Unanswered questions give no marks and lose none.', [['Finish anyway', 'yes', 'main'], ['Go on', '']]) !== 'yes') return;
    const r = await api('testFinish', { id: t.id }); document.body.classList.remove('focus'); device('room', { on: false });
    if (location.hash === '#daily') location.replace('#test/' + r.id); else dispatchEvent(new Event('hashchange'));
  });
  if (end) {
    const tick = async () => {
      if (!clock.isConnected && clock.dataset.on) return clearInterval(timer);
      const s = Math.max(0, Math.round((end - (Date.now() - off)) / 1000)); clock.dataset.on = clock.isConnected ? 1 : '';
      clock.textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; clock.classList.toggle('late', s < 120);
      if (!s) { clearInterval(timer); finish.forced = true; say('Time is up'); finish(); }
    };
    const timer = setInterval(tick, 500); tick();
  }
  const send = i => api('testMark', { id: t.id, position: i.position, chosen: i.chosen == null ? null : i.order[i.chosen], flag: i.flag }).catch(e => say(e.message));
  const cards = items.map((i, n) => {
    const list = h('div.choices' + (longOptions(i.options) ? '.long' : '')), flag = btn('Not sure', () => { i.flag = !i.flag; flag.setAttribute('aria-pressed', i.flag); send(i); }, 'plain.mark', { 'aria-pressed': String(i.flag) });
    const draw = () => list.replaceChildren(...i.options.map((o, k) => btn([h('span.dot', LETTERS[k] ?? '?'), h('span', o)], () => { i.chosen = i.chosen === k ? null : k; draw(); count2(); send(i); }, 'choice' + (i.chosen === k ? '.picked' : ''), { 'aria-pressed': String(i.chosen === k) })));
    draw();
    return h('article.ask-card', { id: 'n' + n }, h('div.row', h('b.num', `${n + 1}.`), flag), h('p.ask', i.text), i.page && cutting(i), list);
  });
  count2();
  const map = () => {
    const d = h('dialog', { onclose: () => d.remove() }, h('h3', 'All questions'), h('div.map', items.map((i, n) => btn(String(n + 1), () => { d.close(); document.getElementById('n' + n).scrollIntoView({ block: 'start' }); }, (i.chosen != null ? 'on' : '') + (i.flag ? '.flag' : '')))), h('p.small.soft', 'Filled: answered. Ringed: you are not sure.'), h('div.actions', btn('Close', () => d.close())));
    document.body.append(d); d.showModal();
  };
  box.append(...cards);
  foot.append(btn('All questions', map), btn('Finish', finish, 'main'));
  const stop = async () => { if (t.kind === 'daily' || await ask('Leave the test?', end ? 'The clock keeps running. You can come back until the time is up.' : 'Your answers are kept.', [['Leave', 'yes'], ['Stay', '', 'main']]) === 'yes') location.hash = t.kind === 'daily' ? 'today' : 'tests'; };
  return [h('div.row.testtop', btn('✕', stop, 'plain', { 'aria-label': 'Leave the test' }), h('div', h('b', t.title), h('br'), left), clock), box, foot];
}

/** With the strong lock the phone can show only the test, until it is finished or left. */
async function examRoom() {
  const { rules } = await api('rules'), here = location.hash;
  if (!rules.room || !await device('room', { on: true })) return;
  say('Exam room: the phone shows only this test. Calls still come through.');
  const left = () => { if (location.hash !== here) { removeEventListener('hashchange', left); device('room', { on: false }); } };
  addEventListener('hashchange', left);
}

function result(t) {
  document.body.classList.remove('focus');
  const s = t.score, total = s.right + s.wrong + s.skipped, miss = t.items.filter(i => i.chosen !== i.right);
  return [h('h1', t.kind === 'daily' ? 'Daily test' : t.title), h('p.big.num', `${s.right} of ${total}`), h('p', [s.wrong && `${s.wrong} wrong`, s.skipped && `${s.skipped} not answered`, t.negative > 0 && `${+s.marks.toFixed(2)} ${s.marks === 1 ? 'mark' : 'marks'} with ${t.negative} taken off for each wrong answer`].filter(Boolean).join(', ') || 'Everything right.'),
    s.subjects.length > 1 && [h('h2', 'By subject'), h('div.bars', s.subjects.map(x => h('div.barrow', h('span', x.name), h('span.num', `${x.right}/${x.total}`), h('div.track', { role: 'img', 'aria-label': `${x.right} of ${x.total} right` }, h('i', { style: `width:${100 * x.right / x.total}%` })))))],
    luck(t), miss.length > 0 && [h('h2', 'Look at these again'), h('p.soft', 'Wrong answers are already back in your daily learning.'), miss.map(i => h('article.ask-card', h('p.ask', i.text), h('div.choices' + (longOptions(i.options) ? '.long' : ''), i.options.map((o, k) => h('div.choice' + (k === i.right ? '.right' : k === i.chosen ? '.wrong' : '.rest'), h('span.dot', LETTERS[k]), h('span', o)))), i.chosen == null && h('p.small.soft', 'Not answered'), i.explanation && h('p', { style: 'white-space:pre-line' }, i.explanation), helpRow(i, () => dispatchEvent(new Event('hashchange')))))],
    h('div.actions', btn('Back to today', () => location.hash = 'today', 'main'), t.kind === 'model' && btn('All tests', () => location.hash = 'tests'))];
}

/** Whether the answers the person was not sure of won or lost marks. */
function luck(t) {
  const [right, wrong] = t.score.luck, [allRight, allWrong] = t.score.allLuck, n = right + wrong, off = t.negative, all = allRight + allWrong;
  if (!n) return t.kind === 'model' && off > 0 && t.score.wrong > 0 && h('p.small.soft', 'Next time tap “Not sure” beside answers you only guess. Then you see here whether guessing wins or loses marks.');
  const won = right - wrong * off, marks = x => `${+Math.abs(x).toFixed(2)} ${Math.abs(x) === 1 ? 'mark' : 'marks'}`;
  return [h('h2', 'Where you were not sure'), h('p', `${count(n, 'answer')}: ${right} right, ${wrong} wrong. `, off > 0 && h('b', won > 0 ? `Guessing won ${marks(won)}.` : won < 0 ? `Guessing lost ${marks(won)}.` : 'Guessing won nothing and lost nothing.')),
    off > 0 && h('p.small.soft', off >= .5 ? 'With 0.5 taken off, guess only when you can rule out two of the four options.' : 'With 0.25 taken off, a guess pays as soon as you can rule out one option.', all >= 20 && ` In all your tests ${Math.round(100 * allRight / all)}% of your unsure answers were right. Above ${Math.round(100 * off / (1 + off))}% guessing wins marks.`),
    right > 0 && h('p.small.soft', 'Right answers you were not sure of come back soon in your learning.')];
}

// ---- making a model test ----

const plan = { count: 50, time: '', negative: '0.5', from: 'all', pattern: 'mine', made: false, subjects: new Set() };
/** Opens the page for a new test with one past paper chosen. */
export const takePaper = id => { plan.from = String(id); location.hash = 'tests'; };
export async function tests(go) {
  const c = await api('testChoices', { made: plan.made });
  if (!c.all && !c.made) return [h('h1', 'Model test'), h('div.empty', h('p', 'A test needs approved questions. Approve some in Review first.'), btn('Open Review', () => location.hash = 'review', 'main'))];
  const exam = () => c.exams.find(e => String(e.id) === plan.from), have = () => exam()?.count ?? (plan.subjects.size ? c.subjects.filter(s => plan.subjects.has(s.code)).reduce((a, s) => a + s.count, 0) : c[plan.from] ?? c.all);
  const seg = (name, list) => { const d = h('div.seg'); const draw = () => d.replaceChildren(...list.map(([v, t]) => btn(t, () => { plan[name] = v; draw(); update(); }, '', { 'aria-pressed': String(plan[name] === v) }))); draw(); return d; };
  const time = h('input', { type: 'number', inputmode: 'numeric', min: 1, max: 300, value: plan.time, oninput: () => { plan.time = time.value; update(); } }), num = h('input', { type: 'number', inputmode: 'numeric', min: 5, max: 200, value: String(plan.count), oninput: () => { plan.count = +num.value || 0; sizes.redraw(); update(); } });
  const sizes = h('div.seg'); sizes.redraw = () => sizes.replaceChildren(...[25, 50, 100, 200].map(n => btn(String(n), () => { plan.count = n; num.value = n; sizes.redraw(); update(); }, '', { 'aria-pressed': String(plan.count === n) }))); sizes.redraw();
  const from = h('select', { onchange: () => { plan.from = from.value; update(); } }, [['all', `All approved questions (${c.all})`], ['unseen', `Only questions I have not met (${c.unseen})`], ['weak', `Only my weak ones (${c.weak})`]].map(([v, t]) => h('option', { value: v, selected: plan.from === v }, t)), c.exams.length > 0 && h('optgroup', { label: 'One past paper' }, c.exams.map(e => h('option', { value: String(e.id), selected: plan.from === String(e.id) }, `${e.title} (${e.count})`))));
  const pick = h('div.chips.wrap', c.subjects.map(s => { const b = btn(`${s.name} ${s.count}`, () => { plan.subjects.has(s.code) ? plan.subjects.delete(s.code) : plan.subjects.add(s.code); b.setAttribute('aria-pressed', plan.subjects.has(s.code)); update(); }, 'chip', { 'aria-pressed': String(plan.subjects.has(s.code)) }); return b; }));
  const TELL = { mine: c.papers ? `The usual balance of the ${count(c.papers, 'paper')} you have added.` : 'A general mix. It follows your own papers as soon as you add some.', bcs: 'As in a BCS preliminary test.', bank: 'As in most bank exams.', primary: 'As in the primary teacher exam.' };
  const tell = h('p.small.soft'), balance = h('div', seg('pattern', [['mine', 'My papers'], ['bcs', 'BCS'], ['bank', 'Bank'], ['primary', 'Primary']]), tell);
  const made = c.made > 0 && h('label.tick', { style: 'margin-top:14px' }, h('input', { type: 'checkbox', checked: plan.made, onchange: e => { plan.made = e.target.checked; go(true); } }), h('span', 'Also questions made by AI', h('br'), h('span.small.soft', `You have ${c.made}, all approved by you.`)));
  const custom = h('div', h('h2', 'How many'), sizes, field('Or your own number', num), h('h2', 'Subjects'), balance, h('details', { open: plan.subjects.size > 0 }, h('summary', 'Only some subjects'), pick), made), sum = h('p'), start = btn('Start', null, 'main.wide');
  const size = () => exam() ? exam().count : Math.min(plan.count, have()), minutes = () => +plan.time || Math.max(3, Math.round(size() * .6));
  const update = () => { custom.hidden = !!exam(); balance.hidden = plan.subjects.size > 0; tell.textContent = TELL[plan.pattern]; time.placeholder = String(Math.max(3, Math.round(size() * .6))); const n = size(); start.disabled = n < 5; sum.textContent = n < 5 ? 'At least 5 questions are needed. Choose more subjects or another source.' : `${n} questions in ${minutes()} minutes` + (plan.count > have() && !exam() ? `. Only ${have()} fit your choice.` : '.'); };
  start.addEventListener('click', act(async () => { const t = await api('testModel', { count: plan.count, minutes: minutes(), negative: plan.negative, from: plan.from, pattern: plan.pattern, made: plan.made, subjects: [...plan.subjects] }); location.hash = 'test/' + t.id; }));
  update();
  return [btn('‹ Back', () => location.hash = 'today', 'plain back'), h('h1', 'Model test'),
    c.open && h('div.note', h('b', 'A test is still open. '), btn('Go on', () => location.hash = 'test/' + c.open, 'plain'), btn('Throw it away', act(() => api('testDrop', { id: c.open }), () => go(true)), 'plain')),
    h('h2', 'Questions from'), from, custom, h('h2', 'Minutes'), time, h('h2', 'Taken off for a wrong answer'), seg('negative', [['0', 'Nothing'], ['0.25', '0.25'], ['0.5', '0.50']]), h('div', { style: 'height:20px' }), sum, start,
    c.past.length > 0 && [h('h2', 'Earlier tests'), h('div.lines', c.past.map(p => btn([h('span', p.title, h('br'), h('span.small.soft', day(p.time))), h('b.num', `${p.right}/${p.total}`)], () => location.hash = 'test/' + p.id, 'folder')))]];
}
