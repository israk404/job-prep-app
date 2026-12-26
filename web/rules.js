// Rules that help to study: questions before an app opens, games after study, a closed night, milestones, the alarm, and the strong lock.
import { api, device, onPhone } from './phone.js';
import { h, btn, act, ask, say, count, when, dateOf, field, list } from './ui.js';

const back = to => btn('‹ Back', () => location.hash = to, 'plain back');
const row = (label, state, to) => btn([h('span.grow', label, h('br'), h('span.small.soft', state)), h('span.soft', { 'aria-hidden': 'true' }, '›')], () => location.hash = to, 'folder tall');
const clockOf = d => new Date(d).toLocaleTimeString('en', { hour: 'numeric', minute: '2-digit' });
const clock = t => { const [a, b] = t.split(':').map(Number); return clockOf(new Date(2020, 0, 1, a, b)); };
/** The Bangladeshi week, with the numbers Monday 1 to Sunday 7. */
const DAYS = [[6, 'Sat'], [7, 'Sun'], [1, 'Mon'], [2, 'Tue'], [3, 'Wed'], [4, 'Thu'], [5, 'Fri']];
const daysOf = d => d.length === 7 ? 'every day' : DAYS.filter(([n]) => d.includes(n)).map(([, t]) => t).join(', ');

/** Makes one change. While the strong lock is on, what makes a rule easier starts a day later. */
async function change(c) {
  const at = await api('rule', c);
  await device('ruled');
  if (at) say(`This makes it easier, so it starts ${when(at)}.`);
  return at;
}

const daysPicker = (now, use) => h('div.chips.wrap.days', DAYS.map(([n, t]) => btn(t, e => { const all = now.includes(n) ? now.filter(x => x !== n) : [...now, n]; use(all, e); }, 'chip', { 'aria-pressed': String(now.includes(n)) })));

/** The rules in one line, for Today and Settings. */
export function rulesLine(s) {
  const r = s.rules, on = [r.gate && r.apps.length && `${count(s.price, 'question')} for ${r.minutes} minutes`, r.games && r.apps.some(a => a.g) && 'games after the sheet', r.night && r.apps.length && 'closed at night', r.alarm && `alarm ${clock(r.wake)}`, r.strict && 'strict pop-ups', r.fact && 'a mistake on the lock screen'].filter(Boolean);
  return r.gate && s.until ? `Open until ${clockOf(s.until)}` : r.gate && s.gift ? count(s.gift, 'free minute') : on.length ? on[0][0].toUpperCase() + on[0].slice(1) + (on.length > 1 ? `, ${on.length - 1} more` : '') : 'Off';
}

export async function rules(go, page, id) {
  const again = () => go(true);
  if (page === 'apps') return apps(again);
  if (page === 'milestone') return milestone(id);
  if (page === 'lock') return lock(again);
  const [s, g] = await Promise.all([api('rules'), device('guard')]), r = s.rules, some = r.apps.length > 0, games = r.apps.filter(a => a.g).map(a => a.n);
  const save = (f, v) => act(() => change({ f, v }), again)();
  // It says what it did, so a tap by mistake is noticed.
  const tick = (f, label, text) => h('label.tick', h('input', { type: 'checkbox', checked: r[f], onchange: e => { const on = e.target.checked; act(async () => { if (!await change({ f, v: on })) say(`${label}: ${on ? 'on' : 'off'}`); }, again)(); } }), h('span', label, text && [h('br'), h('span.small.soft', text)]));
  const pick = (f, all, name) => h('select', { 'aria-label': name, onchange: e => save(f, +e.target.value) }, [...new Set([...all, r[f]])].sort((a, b) => a - b).map(n => h('option', { value: String(n), selected: n === r[f] }, String(n))));
  const time = (f, label) => field(label, h('input', { type: 'time', value: r[f], onchange: e => e.target.value && save(f, e.target.value) }));
  return [back('today'), h('h1', 'Rules'), s.locked ? h('p.soft', `The strong lock is on until ${when(g?.lock.until ?? 0)}. A harder rule starts at once, an easier one after 24 hours.`) : h('p.soft', !s.on ? 'Your phone helps you to study. Everything is off until you switch it on.' : !r.gate ? 'Your phone helps you to study.' : s.until ? `Your apps are open until ${clockOf(s.until)}. After that it costs ${count(s.price, 'question')}.` : s.gift ? `You have ${count(s.gift, 'free minute')}. They begin when you open an app.` : `The next opening costs ${count(s.price, 'question')}.`),
    g && needs(s, g, again),
    h('h2', 'Apps that take your time'), h('div.card', !some && h('p', 'For example Facebook, Instagram and games. You choose them, and they open only by your rules.'),
      some ? btn([h('span.grow', list(r.apps.map(a => a.n + (a.g ? ' (game)' : '')))), h('span.soft', 'Change')], () => location.hash = 'rules/apps', 'folder first') : btn('Choose apps', () => location.hash = 'rules/apps', 'main wide'),
      some && [tick('gate', 'Questions before they open', !r.gate && 'A few right answers open them for some minutes.'),
        r.gate && h('div.under', h('p.said', pick('ask', [1, 2, 3, 4, 5, 7, 10], 'How many questions'), ` right ${r.ask === 1 ? 'answer opens' : 'answers open'} them for `, pick('minutes', [5, 10, 15, 20, 30, 45, 60], 'How many minutes'), ' minutes.'), tick('rise', 'The price rises', `${r.ask} questions, then ${r.ask + 1}, then ${r.ask + 2}. When today’s sheet is full, only 1.`), h('p.small.soft', { style: 'margin-top:8px' }, 'The minutes run by the clock, also when you close the app. Wrong answers and very fast taps do not count. In an emergency you can open an app for 5 minutes, twice a day.'), tried(s, g)),
        tick('games', 'Games only after today’s sheet', !games.length ? 'You have not chosen a game yet.' : r.games && (s.rest ? `${list(games)} ${games.length === 1 ? 'is' : 'are'} closed now. ${s.rest}` : `${list(games)} may open now, because today’s sheet is full.`)),
        tick('night', 'Closed at night'), r.night && h('div.two.under', time('from', 'From'), time('to', 'To'))]),
    h('h2', 'Milestones'), h('p.small.soft', 'Your own goals. An app can stay closed until one is reached, and reaching it can earn you something.'), s.aims.length > 0 && h('div.lines', s.aims.map(m => aim(m))), h('div.actions', btn('New milestone', () => location.hash = 'rules/milestone/new')),
    h('h2', 'More that helps'), h('div.card', tick('alarm', 'Study alarm', 'It stops after three right answers.'), r.alarm && h('div.under', time('wake', 'Rings at'), daysPicker(r.days, d => d.length ? save('days', d) : say('Choose at least one day.')), onPhone && btn('Try it now', act(async () => { await device('tryAlarm'); say('It rings in a few seconds.'); }))),
      tick('fact', 'A mistake on the lock screen', 'One question you missed, with its answer. A new one each time the screen goes dark.'),
      h('label.tick', h('input', { type: 'checkbox', checked: r.strict, onchange: e => act(async () => { if (e.target.checked) await api('set', { name: 'pop.on', value: '1' }); await change({ f: 'strict', v: e.target.checked }); }, again)() }), h('span', 'Strict pop-ups', h('br'), h('span.small.soft', 'After a missed day a question pops up again a minute after you close it, until you answer.'))),
      tick('room', 'Exam room', g && !g.lock.owner ? 'During a model test the phone shows only the test. It needs the strong lock.' : 'During a model test the phone shows only the test. Calls still come through.')),
    h('div.lines', { style: 'margin-top:28px' }, row('Strong lock', !g ? 'Only on the phone' : g.lock.on ? `On until ${when(g.lock.until)}` : g.lock.owner ? 'Ready, but off' : 'Off. Test your rules for some days first', 'rules/lock'), row('Your week', 'Time in these apps next to time for study', 'report')),
    s.later.length > 0 && [h('h2', 'Starts later'), h('div.lines', s.later.map((l, i) => h('div.row.plainline', h('span', l.text, h('br'), h('span.small.soft', when(l.at))), btn('Cancel', act(async () => { await api('ruleForget', { i }); say('It stays as it is'); }, again), 'plain'))))],
    onPhone && s.on && h('details', h('summary', 'A rule works only sometimes?'), h('p.soft', BACKGROUND), h('p.soft', 'Then open the list of recent apps, hold Job Prep and choose Lock, so the phone does not close it.'), h('div.actions', btn('Open App info', act(() => device('askRun')))))];
}

const BACKGROUND = 'Tap “Open App info”, then “Battery usage”. Switch on “Allow background activity” and “Allow auto launch”.';

/** Opens a chosen app the way it is opened every day, and tells afterwards when the questions came the last time. */
const tried = (s, g) => onPhone && g && !s.empty && [!s.until && !s.gift && h('div.actions', btn('Try it now', act(() => device('tryGate')))), g.guard?.last && h('p.small.soft', { style: 'margin-top:8px' }, `The questions last came before ${g.guard.last.n}, ${when(g.guard.last.at)}.`)];

/** What the phone must allow first. Without it a rule would only look as if it worked. */
function needs(s, g, again) {
  const r = s.rules, run = g.guard ?? {}, strict = /realme|oppo|oneplus/i.test(run.maker ?? '');
  const watch = r.apps.length > 0 && (r.gate || r.games || r.night || r.milestones.some(m => m.closes !== 'none')), any = watch || r.alarm || r.fact || r.strict;
  const open = [watch && !g.usage && ['Usage access', 'So Job Prep sees which app is open. Find Job Prep in the list and switch it on.', 'askUsage'], (watch || r.strict || r.alarm) && !g.overlay && ['Display over other apps', 'So the questions can come before an app.', 'askOverlay'], any && !g.notices && ['Notifications', 'Android wants a notice while the rules are on.', 'askNotices'], any && !g.battery && ['No battery limit', 'Otherwise the phone stops the rules after a while.', 'askBattery']].filter(Boolean);
  return [g.excused && h('div.note.warn', h('b', 'All apps are open now. '), `Job Prep closed by itself several times, so it closes nothing until ${when(g.excused)}. Please copy the report in Settings and send it to Claude.`, h('div.actions', btn('Use the rules again now', act(async () => { await device('excuseEnds'); await device('ruled'); }, again)))),
    open.length > 0 && h('div.note.warn', h('b', open.length === 1 ? 'One permission is missing' : `${open.length} permissions are missing`), open.map(([t, why, how]) => h('div.row.check', h('span', t, h('br'), h('span.small', why)), btn('Allow', act(() => device(how))))), open.some(x => x[2] === 'askUsage') && g.sdk >= 35 && h('p.small', 'If the switch is grey: Settings, Apps, Job Prep, three dots at the top, “Allow restricted settings”.'), btn('Look again', again, 'plain quiet')),
    // No app can look this up, so the person has to say it. It is asked again when an app was opened unseen.
    any && !run.kept && (strict || run.late) && h('div.note.warn', run.late ? [h('b', 'Your phone had stopped Job Prep. '), `So ${run.late.n} opened without questions (${when(run.late.at)}).`] : [h('b', 'One more step on this phone. '), 'It stops apps that are not open, and then no rule works.'], h('p', { style: 'margin-top:8px' }, BACKGROUND), h('div.actions', btn('Open App info', act(() => device('askRun')), 'main'), btn('Both are on', act(() => device('settled', { run: true }), again)))),
    s.on && s.empty && h('div.note.warn', h('b', 'There is no question to ask yet. '), 'Before an app opens you get short MCQs that you have approved in Review. Until there is one, your apps stay open.', h('div.actions', btn('Go to Review', () => location.hash = 'review'))),
    run.stuck && h('div.note.warn', h('b', 'The questions did not come. '), `${run.stuck.n} was opened ${when(run.stuck.at)}, but the phone showed nothing. Please copy the report and send it to Claude.`, h('div.actions', btn('Copy the report', act(async () => { await device('report'); say('Copied. Paste it in your chat with Claude.'); }), 'main'), btn('OK', act(() => device('settled'), again))))];
}

const WHEN = m => m.turn === 'once' ? 'one time' : m.turn === 'daily' ? 'every day' : daysOf(m.days);
const CLOSES = { none: '', games: 'games stay closed until then', all: 'all chosen apps stay closed until then' }, GIVES = { none: '', cheap: 'then 1 question opens an app', free: 'then 30 free minutes' };
const aim = m => btn([h('span.grow', m.title, m.reached && m.counts && ' ✓', h('br'), h('span.small.soft', [WHEN(m), CLOSES[m.closes], GIVES[m.gives]].filter(Boolean).join(', ')), !m.reached && m.counts && m.need > 1 && h('div.track', { role: 'img', 'aria-label': `${m.have} of ${m.need}` }, h('i', { style: `width:${100 * m.have / m.need}%` }))), h('span.of.num.small', m.done ? 'done' : !m.counts ? 'not today' : m.reached ? 'done' : `${m.have} of ${m.need}`)], () => location.hash = 'rules/milestone/' + m.id, 'folder tall');

/** Milestones that count today, for the first screen. A tap goes to the work itself. */
export const todaysAims = s => { const l = s.aims.filter(m => m.counts && !m.done); return l.length > 0 && [h('h2', 'Milestones'), h('div.lines', { style: 'margin-bottom:18px' }, l.map(m => btn([h('span.grow', m.title, m.reached && ' ✓', !m.reached && m.need > 1 && h('div.track', { role: 'img', 'aria-label': `${m.have} of ${m.need}` }, h('i', { style: `width:${100 * m.have / m.need}%` }))), h('span.of.num.small.soft', m.reached ? 'done' : `${m.have} of ${m.need}`)], () => location.hash = m.to, 'folder')))]; };

// ---- choosing apps ----

const hours = m => m < 60 ? `${m} min` : `${Math.floor(m / 60)} h${m % 60 ? ` ${m % 60} min` : ''}`;
async function apps(again) {
  const s = await api('rules'), had = s.rules.apps, box = h('div.lines', h('p.soft.plainline', onPhone ? 'Looking at your apps…' : 'The list is only on the phone.')), find = h('input', { type: 'search', placeholder: 'Find an app', 'aria-label': 'Find an app', oninput: () => draw() });
  const now = new Map(had.map(a => [a.p, { ...a }]));
  let items = [];
  const put = async (a, on, g) => { const at = await change({ f: 'app', p: a.p, n: a.n, g, on }); if (!at) on ? now.set(a.p, { p: a.p, n: a.n, g }) : now.delete(a.p); draw(); };
  const draw = () => { const t = find.value.trim().toLowerCase(); box.replaceChildren(...items.filter(a => a.n.toLowerCase().includes(t)).sort((a, b) => had.some(x => x.p === b.p) - had.some(x => x.p === a.p)).map(a => { const mine = now.get(a.p); return h('div.approw', h('label', h('input', { type: 'checkbox', checked: !!mine, onchange: e => act(() => put(a, e.target.checked, a.g))().then(draw) }), a.i ? h('img', { src: a.i, alt: '', width: 36, height: 36 }) : h('span.noicon'), h('span.grow', a.n, h('br'), h('span.small.soft', a.gone ? 'no longer on this phone' : a.min > 0 ? hours(a.min) + ' a day' : a.g ? 'Game' : ' '))), mine && btn('Game', act(() => put(a, true, !mine.g)), 'chip', { 'aria-pressed': String(mine.g) })); })); };
  // Their pictures take a moment. Apps that were chosen and are gone now can still be taken out.
  device('apps').then(all => { if (!all) return; items = [...all, ...had.filter(a => !all.some(x => x.p === a.p)).map(a => ({ ...a, gone: true }))]; find.hidden = items.length < 9; draw(); }).catch(e => box.replaceChildren(h('p.plainline', e.message)));
  find.hidden = true;
  return [back('rules'), h('h1', 'Choose apps'), h('p.soft', 'Tick what takes your time. Calls, SMS, the camera, settings and money apps are never closed, so they are not in this list. If a game has no mark, tap “Game” beside it.'), h('div.note', h('b', 'Better leave WhatsApp and Messenger open. '), 'Otherwise people who need you have to wait. Facebook also opens in a browser: if you catch yourself doing that, tick the browser too.'), find, box, h('div.actions', btn('Done', () => location.hash = 'rules', 'main wide'))];
}

// ---- a milestone ----

const KIND = { right: 'Right answers', new: 'New questions', sheet: 'Today’s sheet full', topic: 'A whole topic', test: 'Model tests', written: 'Written answers' };
async function milestone(id) {
  const [s, bank] = await Promise.all([api('rules'), api('folders')]), old = s.aims.find(m => String(m.id) === id);
  const m = old ? { ...old } : { kind: 'right', n: 30, subject: null, topic: null, turn: 'daily', days: [], closes: 'games', gives: 'cheap' };
  const box = h('div');
  const seg = (name, all) => h('div.seg.stacked', all.map(([v, t]) => btn(t, () => { m[name] = v; draw(); }, '', { 'aria-pressed': String(m[name] === v) })));
  const draw = () => {
    const subjects = bank.subjects.filter(x => m.kind !== 'topic' || x.topics.some(t => t.name)), mine = bank.subjects.find(x => x.code === m.subject);
    if (m.kind === 'topic') m.turn = 'once'; if (m.kind === 'sheet' && m.turn === 'once') m.turn = 'daily';
    const kind = h('select', { 'aria-label': 'What to do', onchange: () => { m.kind = kind.value; m.n = { right: 30, new: 15, test: 1, written: 1 }[m.kind] ?? 1; m.topic = null; if (m.kind === 'topic') m.subject = null; draw(); } }, Object.entries(KIND).map(([k, t]) => h('option', { value: k, selected: k === m.kind }, t)));
    const n = h('input', { type: 'number', inputmode: 'numeric', min: 1, max: 1000, value: String(m.n), oninput: () => { m.n = +n.value; } });
    const subject = h('select', { onchange: () => { m.subject = subject.value || null; m.topic = null; draw(); } }, h('option', { value: '' }, m.kind === 'topic' ? 'Choose a subject' : 'Any subject'), subjects.map(x => h('option', { value: x.code, selected: x.code === m.subject }, x.name)));
    const topic = mine && h('select', { onchange: () => { m.topic = topic.value || null; } }, h('option', { value: '' }, 'Choose a topic'), mine.topics.filter(t => t.name).map(t => h('option', { value: t.name, selected: t.name === m.topic }, `${t.name} (${t.count})`)));
    box.replaceChildren(...[h('h2', 'What to do'), kind, !['sheet', 'topic'].includes(m.kind) && field('How many', n), ['right', 'topic'].includes(m.kind) && field('Subject', subject), m.kind === 'topic' && topic && field('Topic', topic),
      m.kind !== 'topic' && [h('h2', 'When'), seg('turn', [m.kind !== 'sheet' && ['once', 'One time'], ['daily', 'Every day'], ['days', 'My days']].filter(Boolean)), m.turn === 'days' && daysPicker(m.days, d => { m.days = d; draw(); })],
      h('h2', 'Until it is done'), seg('closes', [['none', 'Nothing is closed'], ['games', 'Games stay closed'], ['all', 'All chosen apps stay closed']]), m.closes !== 'none' && !s.rules.apps.some(a => m.closes === 'all' || a.g) && h('p.small.soft', m.closes === 'all' ? 'You have not chosen any apps yet. You do that on the page Rules.' : 'You have not chosen a game yet. You do that on the page Rules.'),
      h('h2', 'When it is done'), seg('gives', [['none', 'Nothing more'], ['cheap', '1 question opens an app that day'], ['free', '30 free minutes']])].flat(3).filter(Boolean));
  };
  draw();
  return [back('rules'), h('h1', old ? 'Milestone' : 'New milestone'), box, h('div.actions', btn('Save', act(async () => { if (m.kind === 'topic' && !m.topic) throw new Error('Choose a topic.'); const at = await change({ f: 'mile', v: { ...m, id: old?.id ?? 0 } }); if (!at) say('Saved'); location.hash = 'rules'; }), 'main'), old && btn('Remove', act(async () => { if (await ask('Remove this milestone?', old.title, [['Remove', 'yes', 'main'], ['Cancel', '']]) !== 'yes') return; await change({ f: 'mileDrop', v: old.id }); location.hash = 'rules'; }), 'danger'))];
}

// ---- the strong lock ----

async function lock(again) {
  const g = await device('guard'), l = g?.lock, top = [back('rules'), h('h1', 'Strong lock')];
  const what = h('div.lines', [['Delete, stop or clear Job Prep', 'Blocked'], ['Make a rule harder', 'At once'], ['Make a rule easier', 'After 24 hours'], ['Change the phone’s clock', 'Blocked'], ['Calls, SMS, camera, money apps', 'Always work']].map(([a, b]) => h('div.row.plainline', h('span', a), h('b.of', b))));
  const run = (say2, args) => act(async () => { await device('lock', args); say(say2); }, again);
  if (!l) return [...top, h('p.soft', 'This page works only on the phone.')];
  if (l.on) return [...top, h('p.lead', h('b', l.exit ? `It ends ${when(l.until)}.` : `On until ${when(l.until)}.`), !l.exit && ' It ends by itself.'), what, h('div.actions.stack', l.exit ? btn('Stay locked', run('It goes on as before', { do: 'stay' }), 'main') : [btn('Make it one week longer', act(async () => { if (await ask('One week longer?', 'You cannot take this back, but you can always switch off with 24 hours to wait.', [['Make it longer', 'yes', 'main'], ['Cancel', '']]) === 'yes') { await device('lock', { do: 'longer', days: 7 }); say('One week more'); } }, again)), btn('Switch off (24 hours to wait)', act(async () => { if (await ask('Switch the strong lock off?', 'It ends 24 hours from now. Until then you can change your mind.', [['Switch off', 'yes', 'main'], ['Cancel', '']]) === 'yes') { await device('lock', { do: 'exit' }); say('It ends in 24 hours'); } }, again), 'plain')]), h('p.small.soft', { style: 'margin-top:16px' }, 'At once: connect the phone to your PC and open “REMOVE strong lock”.')];
  if (l.owner) {
    const ready = g.usage && g.overlay, start = days => act(async () => { if (await ask(days === 1 ? 'Lock for one day?' : days === 7 ? 'Lock for one week?' : 'Lock for one month?', 'Until then Job Prep cannot be deleted or stopped, and a rule becomes easier only after 24 hours. You can switch it off with 24 hours to wait, or at once with your PC.', [['Start the lock', 'yes', 'main'], ['Cancel', '']]) === 'yes') { const r = await device('lock', { do: 'start', days }); say(r.lock.on ? 'The strong lock is on' : 'The phone did not accept it'); } }, again);
    return [...top, h('p.lead', 'It is ready, but off.'), h('p', 'With it your rules hold: you cannot switch them off in a weak moment. It always ends by itself.'), what,
      !ready && h('div.note.warn', { style: 'margin-top:16px' }, 'First give the two permissions on the page Rules. Otherwise the lock would close your apps.'),
      l.tried ? h('div.actions.stack', btn('Start for one week', start(7), 'main', { disabled: !ready }), btn('Start for one month', start(30), '', { disabled: !ready }), btn('Start for one day', start(1), '', { disabled: !ready })) : [h('div.actions.stack', btn('Start for one day', start(1), 'main', { disabled: !ready })), h('p.small.soft', { style: 'margin-top:10px' }, 'The first time it lasts one day, so you can see how it feels. After that you can choose a week or a month.')],
      h('div.actions', btn('Remove it from this phone', act(async () => { if (await ask('Remove the strong lock?', 'To use it again you need your PC once more.', [['Remove', 'yes', 'main'], ['Cancel', '']]) === 'yes') { await device('lock', { do: 'remove' }); say('Removed. You can uninstall Job Prep Lock now.'); } }, again), 'plain'))];
  }
  return [...top, h('p.lead', 'Not set up on this phone.'), h('p', 'Your rules work without it. The strong lock only makes sure that you cannot switch them off in a weak moment.'), what, h('h2', 'How to set it up'),
    h('ol.steps', h('li', h('b', 'Test your rules for some days'), h('p.soft', 'Start the lock only when everything works well on your phone.')), h('li', h('b', 'Take your PC and a USB cable'), h('p.soft', 'Claude sent you the file JobPrep-strong-lock.zip. Extract it and open “START strong lock”. It tells you each step.')), h('li', h('b', 'Sign out of your accounts for a few minutes'), h('p.soft', 'Android asks for this. Save your WhatsApp chats before. Afterwards you sign in again.')), h('li', h('b', 'Come back here'), h('p.soft', 'Then you can start it. The first time it lasts one day.'))),
    h('p.small.soft', 'It cannot protect against everything: a factory reset from the phone’s recovery menu still deletes the whole phone.')];
}

// ---- the week ----

const time = s => s <= 0 ? '0 min' : s < 60 ? 'under 1 min' : hours(Math.round(s / 60));
export async function report() {
  const [r, use, s] = await Promise.all([api('report'), device('usage'), api('rules')]), sum = k => r.days.reduce((a, d) => a + d[k], 0), apps = s.rules.apps;
  const each = apps.map(a => [a.n, use ? Object.values(use).reduce((x, d) => x + (d[a.p] ?? 0), 0) : 0]).sort((a, b) => b[1] - a[1]), study = sum('study'), away = each.reduce((a, x) => a + x[1], 0), most = Math.max(study, ...each.map(x => x[1]), 1);
  const bar = (name, value, mine) => h('div.barrow', h('span', mine ? h('b', name) : name), h('span.num', time(value)), h('div.track.tall', { role: 'img', 'aria-label': `${name}: ${time(value)}` }, h('i' + (mine ? '' : '.other'), { style: `width:${100 * value / most}%` })));
  const perDay = d => use ? apps.reduce((a, x) => a + (use[d.day]?.[x.p] ?? 0), 0) : 0, name = d => dateOf(d.day).toLocaleDateString('en', { weekday: 'long', timeZone: 'UTC' });
  return [back('rules'), h('h1', 'Your week'), h('p.lead', use && away ? [h('b.num', time(study)), ' for study, ', h('b.num', time(away)), ' in the apps you chose.'] : [h('b.num', time(study)), ' for study.']),
    away >= 60 && h('div.bars', bar('Study', study, true), each.filter(x => x[1] >= 60).map(x => bar(...x))), !use && onPhone && apps.length > 0 && h('div.note', { style: 'margin-top:16px' }, 'To see the time in your apps, allow Usage access on the page Rules.'), !apps.length && h('p.small.soft', { style: 'margin-top:14px' }, 'Choose apps on the page Rules to see their time here, too.'),
    h('h2', 'Before the apps opened'), sum('bought') + sum('no') + sum('sos') === 0 ? h('p.soft', 'Nothing yet this week.') : [h('p', `${count(sum('bought'), 'time')} you earned minutes. ${count(sum('no'), 'time')} you closed the app again, and that is the best result of all.` + (sum('sos') ? ` ${count(sum('sos'), 'emergency', 'emergencies')}.` : '')), sum('gate') > 0 && h('p.soft', `You answered ${count(sum('gate'), 'question')} there, ${sum('gateRight')} right at the first try. They all count for your daily sheet.`)],
    h('h2', 'Day by day'), h('table.days', h('thead', h('tr', h('th', 'Day'), h('th', 'Study'), use && apps.length > 0 && h('th', 'Apps'), h('th', 'Questions'))), h('tbody', [...r.days].reverse().map(d => h('tr', h('td', d.day === r.today ? 'Today' : name(d)), h('td.num', time(d.study)), use && apps.length > 0 && h('td.num', time(perDay(d))), h('td.num', String(d.answers)))))),
    h('p.small.soft', { style: 'margin-top:12px' }, 'Study is the time you spent on questions in this app. Reading and writing on paper are not in it.')];
}
